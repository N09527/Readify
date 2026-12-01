import Foundation
import WebKit

extension Notification.Name {
    static let extensionHostEvent = Notification.Name("ReadifyExtensionHostEvent")
}

final class ExtensionRuntime: ExtensionTransport, @unchecked Sendable {
    static let shared = ExtensionRuntime()

    var client: ExtensionHostClient { ExtensionHostClient(transport: self) }

    enum RuntimeError: LocalizedError {
        case notIncluded
        case startFailed(String)
        case notRunning
        case badReply

        var errorDescription: String? {
            switch self {
            case .notIncluded:
                return "此 iOS 建置版本未包含內嵌 Java 擴充執行環境（需透過 iOS JVM 工作流程封裝 OpenJ9 執行期）。"
            case let .startFailed(message):
                return message
            case .notRunning:
                return "擴充執行環境尚未啟動。"
            case .badReply:
                return "擴充執行環境回應格式異常。"
            }
        }
    }

    struct Paths {
        let javaHome: URL
        let hostJar: URL
        let options: URL
        let data: URL
        let cache: URL
        let temporary: URL

        static var app: Paths {
            let bundle = Bundle.main.bundleURL.appendingPathComponent("ExtensionRuntime", isDirectory: true)
            let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            return Paths(
                javaHome: bundle.appendingPathComponent("jre", isDirectory: true),
                hostJar: bundle.appendingPathComponent("host/oneechan-host.jar"),
                options: bundle.appendingPathComponent("jre/lib/oneechan-jvm.options"),
                data: support.appendingPathComponent("Readify/extensions", isDirectory: true),
                cache: caches.appendingPathComponent("extensions", isDirectory: true),
                temporary: FileManager.default.temporaryDirectory.appendingPathComponent("extensions", isDirectory: true)
            )
        }
    }

    private static let customUserAgentDefaultsKey = "readify_extension_custom_ua"
    private static let customUserAgentUpdatedAtKey = "readify_extension_custom_ua_updated_at"
    static let fallbackUserAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    private let lock = NSLock()
    private var started = false
    private var nextRequest: Int64 = 1
    private var waiting: [Int64: CheckedContinuation<Data, Error>] = [:]
    private var starting: Task<Void, Error>?
    private var detectedSystemWebViewUA: String?
    private var observedHostUserAgents: [String: String] = [:]

    var customUserAgentOverride: String {
        UserDefaults.standard.string(forKey: Self.customUserAgentDefaultsKey)?
            .replacingOccurrences(of: "\n", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    var customUserAgentUpdatedAtMs: Int64 {
        (UserDefaults.standard.object(forKey: Self.customUserAgentUpdatedAtKey) as? NSNumber)?.int64Value ?? 0
    }

    var effectiveUserAgent: String {
        let saved = customUserAgentOverride
        if !saved.isEmpty { return saved }
        if let detected = lock.withLock({ detectedSystemWebViewUA }), !detected.isEmpty {
            return detected
        }
        return Self.fallbackUserAgent
    }

    func recordHostUserAgent(host: String?, userAgent: String?) {
        guard let rawHost = host?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !rawHost.isEmpty,
              let rawUA = userAgent?.trimmingCharacters(in: .whitespacesAndNewlines),
              !rawUA.isEmpty else {
            return
        }
        lock.withLock {
            observedHostUserAgents[rawHost] = rawUA
        }
    }

    func userAgent(for url: URL?) -> String {
        if let rawHost = url?.host?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
           !rawHost.isEmpty {
            let stripped = rawHost
                .replacingOccurrences(of: "^www\\.", with: "", options: .regularExpression)
                .replacingOccurrences(of: "^m\\.", with: "", options: .regularExpression)
            if let matched = lock.withLock({ () -> String? in
                if let exact = observedHostUserAgents[rawHost] { return exact }
                return observedHostUserAgents.first(where: { key, _ in
                    key == stripped || key.hasSuffix(".\(stripped)") || stripped.hasSuffix(".\(key)")
                })?.value
            }) {
                return matched
            }
        }
        return effectiveUserAgent
    }

    @MainActor
    private static func detectWebKitDefaultUserAgent() async -> String? {
        let wv = WKWebView(frame: .zero)
        let result = try? await wv.evaluateJavaScript("navigator.userAgent")
        if let ua = (result as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !ua.isEmpty {
            return ua
        }
        return nil
    }

    func updateCustomUserAgent(_ ua: String) async {
        await applySyncedCustomUserAgent(ua, updatedAtMs: BookItem.nowMs())
    }

    func applySyncedCustomUserAgent(_ ua: String, updatedAtMs: Int64) async {
        let cleaned = ua.replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.isEmpty {
            UserDefaults.standard.removeObject(forKey: Self.customUserAgentDefaultsKey)
        } else {
            UserDefaults.standard.set(cleaned, forKey: Self.customUserAgentDefaultsKey)
        }
        UserDefaults.standard.set(updatedAtMs, forKey: Self.customUserAgentUpdatedAtKey)
        lock.withLock {
            observedHostUserAgents.removeAll()
        }
        if isRunning {
            try? await client.initialize(HostInitParams(userAgent: effectiveUserAgent, nativeNet: true, webView: false))
        }
    }

    private let network = ExtensionNetwork { id, meta, body in
        meta.withUnsafeBytes { metaBytes in
            let metaPointer = metaBytes.bindMemory(to: UInt8.self).baseAddress
            if let body {
                _ = body.withUnsafeBytes { bodyBytes in
                    bm_jvm_fetch_result(
                        id,
                        metaPointer,
                        metaBytes.count,
                        bodyBytes.bindMemory(to: UInt8.self).baseAddress,
                        bodyBytes.count,
                        1
                    )
                }
            } else {
                _ = bm_jvm_fetch_result(id, metaPointer, metaBytes.count, nil, 0, 0)
            }
        }
    }

    var isIncluded: Bool {
        let paths = Paths.app
        return bm_jvm_included() != 0
            && FileManager.default.fileExists(atPath: paths.hostJar.path)
            && FileManager.default.fileExists(atPath: paths.options.path)
    }

    var isRunning: Bool { lock.withLock { started } }

    static func options(_ paths: Paths, maxHeapMB: Int = 512) throws -> [String] {
        var options = [
            "-Djava.class.path=\(paths.hostJar.path)",
            "-Djava.io.tmpdir=\(paths.temporary.path)",
            "-Duser.home=\(paths.data.path)",
            "-Xmx\(maxHeapMB)m",
            "-Djava.awt.headless=true",
            "-Dfile.encoding=UTF-8",
            "-Djava.home=\(paths.javaHome.path)",
        ]
        let text = try String(contentsOf: paths.options, encoding: .utf8)
        for raw in text.components(separatedBy: .newlines) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty || line.hasPrefix("#") { continue }
            options.append(
                line
                    .replacingOccurrences(of: "${dataDir}", with: paths.data.path)
                    .replacingOccurrences(of: "${cacheDir}", with: paths.cache.path)
                    .replacingOccurrences(of: "${tmpDir}", with: paths.temporary.path)
                    .replacingOccurrences(of: "${javaHome}", with: paths.javaHome.path)
            )
        }
        return options
    }

    func start() async throws {
        let task: Task<Void, Error> = lock.withLock {
            if let starting { return starting }
            let created = Task { try await self.boot() }
            starting = created
            return created
        }
        do {
            try await task.value
        } catch {
            lock.withLock { starting = nil }
            throw error
        }
    }

    private func boot() async throws {
        guard isIncluded else { throw RuntimeError.notIncluded }
        if lock.withLock({ detectedSystemWebViewUA == nil }) {
            if let detected = await Self.detectWebKitDefaultUserAgent() {
                lock.withLock { detectedSystemWebViewUA = detected }
            }
        }
        if !isRunning {
            try await startVM()
        }
        try await client.initialize(HostInitParams(userAgent: effectiveUserAgent, nativeNet: true, webView: false))
    }

    static var logs: [URL] {
        let cache = Paths.app.cache
        return [cache.appendingPathComponent("vm.log"), cache.appendingPathComponent("vm.previous.log")]
    }

    private func startVM() async throws {
        let paths = Paths.app
        for folder in [paths.data, paths.cache, paths.temporary] {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        }
        let logs = Self.logs
        try? FileManager.default.removeItem(at: logs[1])
        try? FileManager.default.moveItem(at: logs[0], to: logs[1])
        bm_jvm_set_log(logs[0].path)

        let options = try Self.options(paths)
        let config = try JSONSerialization.data(withJSONObject: [
            "dataDir": paths.data.path,
            "cacheDir": paths.cache.path,
            "tmpDir": paths.temporary.path,
        ])
        let context = Unmanaged.passUnretained(self).toOpaque()
        let callbacks = bm_jvm_callbacks(
            context: context,
            complete: { context, requestId, bytes, length in
                guard let context, let bytes else { return }
                Unmanaged<ExtensionRuntime>.fromOpaque(context).takeUnretainedValue()
                    .completed(requestId, Data(bytes: bytes, count: length))
            },
            emit: { context, bytes, length in
                guard let context, let bytes else { return }
                Unmanaged<ExtensionRuntime>.fromOpaque(context).takeUnretainedValue()
                    .emitted(Data(bytes: bytes, count: length))
            },
            fetch: { context, id, meta, metaLength, body, bodyLength, hasBody in
                guard let context, let meta else { return }
                let requestBody = hasBody != 0 ? (body.map { Data(bytes: $0, count: bodyLength) } ?? Data()) : nil
                Unmanaged<ExtensionRuntime>.fromOpaque(context).takeUnretainedValue().network
                    .perform(id: id, meta: Data(bytes: meta, count: metaLength), body: requestBody)
            },
            fetch_cancel: { context, id in
                guard let context else { return }
                Unmanaged<ExtensionRuntime>.fromOpaque(context).takeUnretainedValue().network.cancel(id: id)
            }
        )

        try await Task.detached(priority: .userInitiated) {
            var cOptions = options.map { strdup($0) }
            defer { cOptions.forEach { free($0) } }
            let errorCapacity = 1024
            var error = [CChar](repeating: 0, count: errorCapacity)
            let result: Int32 = cOptions.withUnsafeMutableBufferPointer { buffer in
                buffer.baseAddress!.withMemoryRebound(to: UnsafePointer<CChar>?.self, capacity: buffer.count) { pointer in
                    config.withUnsafeBytes { raw in
                        bm_jvm_start(
                            pointer,
                            Int32(buffer.count),
                            raw.bindMemory(to: UInt8.self).baseAddress,
                            raw.count,
                            callbacks,
                            &error,
                            errorCapacity
                        )
                    }
                }
            }
            if result != 0 {
                throw RuntimeError.startFailed(error.withUnsafeBufferPointer { String(cString: $0.baseAddress!) })
            }
        }.value
        lock.withLock { started = true }
    }

    func call(_ method: String, params: [String: Any] = [:]) async throws -> Data {
        try await send(method: method, params: try JSONSerialization.data(withJSONObject: params))
    }

    func send(method: String, params: Data) async throws -> Data {
        guard isRunning else { throw RuntimeError.notRunning }
        let id: Int64 = lock.withLock {
            let current = nextRequest
            nextRequest += 1
            return current
        }
        var request = try JSONSerialization.data(withJSONObject: ["id": String(id), "method": method])
        request.removeLast()
        request.append(contentsOf: Array(#","params":"#.utf8))
        request.append(params.isEmpty ? Data("{}".utf8) : params)
        request.append(UInt8(ascii: "}"))
        return try await withCheckedThrowingContinuation { continuation in
            lock.withLock { waiting[id] = continuation }
            let queued = request.withUnsafeBytes { raw in
                bm_jvm_call(id, raw.bindMemory(to: UInt8.self).baseAddress, raw.count)
            }
            if queued != 0 {
                let pending = lock.withLock { waiting.removeValue(forKey: id) }
                pending?.resume(throwing: RuntimeError.notRunning)
            }
        }
    }

    private func completed(_ requestId: Int64, _ reply: Data) {
        let continuation = lock.withLock { waiting.removeValue(forKey: requestId) }
        continuation?.resume(returning: reply)
    }

    private func emitted(_ event: Data) {
        struct Challenge: Decodable {
            struct Info: Decodable { var challengeId: String }
            var event: String
            var data: Info?
        }
        if let challenge = try? JSONDecoder().decode(Challenge.self, from: event),
           challenge.event == "net.challengeRequired",
           let id = challenge.data?.challengeId {
            Task {
                _ = try? await call(
                    "net.challengeResolved",
                    params: ["challengeId": id, "solved": false, "reason": "請在內建瀏覽器開啟網站"]
                )
            }
        }
        DispatchQueue.main.async {
            NotificationCenter.default.post(name: .extensionHostEvent, object: nil, userInfo: ["event": event])
        }
    }
}
