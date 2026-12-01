import Foundation

// MARK: - Host & Extension Protocol

struct HostHello: Codable, Sendable, Equatable {
    var protocolVersion: Int
    var hostVersion: String
    var libVersionMin: Double
    var libVersionMax: Double
    var jvm: String
    var capabilities: [String]
    var engines: [String: String]

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        protocolVersion = try c.decode(Int.self, forKey: .protocolVersion)
        hostVersion = try c.decode(String.self, forKey: .hostVersion)
        libVersionMin = try c.decode(Double.self, forKey: .libVersionMin)
        libVersionMax = try c.decode(Double.self, forKey: .libVersionMax)
        jvm = try c.decode(String.self, forKey: .jvm)
        capabilities = try c.decodeIfPresent([String].self, forKey: .capabilities) ?? []
        engines = try c.decodeIfPresent([String: String].self, forKey: .engines) ?? [:]
    }
}

struct HostInitParams: Codable, Sendable, Equatable {
    var userAgent: String?
    var nativeNet: Bool?
    var webView: Bool?

    init(userAgent: String? = nil, nativeNet: Bool? = nil, webView: Bool? = nil) {
        self.userAgent = userAgent
        self.nativeNet = nativeNet
        self.webView = webView
    }
}

struct HostError: Codable, Sendable, Equatable, Error, CustomStringConvertible {
    var code: String
    var message: String
    var retryable: Bool
    var httpStatus: Int?
    var url: String?
    var sourceId: String?
    var stack: String?

    init(code: String, message: String, retryable: Bool = false, httpStatus: Int? = nil, url: String? = nil,
         sourceId: String? = nil, stack: String? = nil) {
        self.code = code
        self.message = message
        self.retryable = retryable
        self.httpStatus = httpStatus
        self.url = url
        self.sourceId = sourceId
        self.stack = stack
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        code = try c.decode(String.self, forKey: .code)
        message = try c.decodeIfPresent(String.self, forKey: .message) ?? ""
        retryable = try c.decodeIfPresent(Bool.self, forKey: .retryable) ?? false
        httpStatus = try c.decodeIfPresent(Int.self, forKey: .httpStatus)
        url = try c.decodeIfPresent(String.self, forKey: .url)
        sourceId = try c.decodeIfPresent(String.self, forKey: .sourceId)
        stack = try c.decodeIfPresent(String.self, forKey: .stack)
    }

    var description: String { message.isEmpty ? code : message }
}

struct ExtensionRepo: Codable, Sendable, Equatable, Identifiable, Hashable {
    var indexUrl: String
    var name: String
    var badgeLabel: String
    var signingKeyFingerprint: String
    var website: String
    var discord: String?
    var isLegacy: Bool
    var enabled: Bool

    var id: String { indexUrl }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        indexUrl = try c.decode(String.self, forKey: .indexUrl)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? indexUrl
        badgeLabel = try c.decodeIfPresent(String.self, forKey: .badgeLabel) ?? ""
        signingKeyFingerprint = try c.decodeIfPresent(String.self, forKey: .signingKeyFingerprint) ?? ""
        website = try c.decodeIfPresent(String.self, forKey: .website) ?? ""
        discord = try c.decodeIfPresent(String.self, forKey: .discord)
        isLegacy = try c.decodeIfPresent(Bool.self, forKey: .isLegacy) ?? false
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
    }
}

struct RepoRefreshResult: Codable, Sendable, Equatable {
    var repos: [ExtensionRepo]
    var extensionCount: Int
    var failedRepos: [String]
}

enum ContentWarning: String, Codable, Sendable, Equatable {
    case safe = "SAFE", mixed = "MIXED", nsfw = "NSFW", unknown

    init(from decoder: Decoder) throws {
        self = ContentWarning(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .unknown
    }
}

struct AvailableSource: Codable, Sendable, Equatable, Hashable {
    var id: String
    var name: String
    var lang: String
    var homeUrl: String?
}

struct AvailableExtension: Codable, Sendable, Equatable, Identifiable, Hashable {
    var pkgName: String
    var name: String
    var versionName: String
    var versionCode: Int64
    var libVersion: String
    var lang: String
    var contentWarning: ContentWarning
    var repoIndexUrl: String
    var apkUrl: String
    var jarUrl: String?
    var iconUrl: String
    var sources: [AvailableSource]

    var id: String { "\(repoIndexUrl) \(pkgName)" }
}

struct ExtensionSource: Codable, Sendable, Equatable, Identifiable, Hashable {
    var id: String
    var name: String
    var lang: String
    var pkgName: String
    var baseUrl: String?
    var supportsLatest: Bool
    var isConfigurable: Bool
    var contentWarning: ContentWarning
    var versionId: Int?
}

struct InstalledExtension: Codable, Sendable, Equatable, Identifiable, Hashable {
    var pkgName: String
    var name: String
    var versionName: String
    var versionCode: Int64
    var libVersion: String
    var lang: String
    var contentWarning: ContentWarning
    var repoIndexUrl: String?
    var signatureHash: String?
    var isTrusted: Bool
    var hasUpdate: Bool
    var isObsolete: Bool
    var iconPath: String?
    var sources: [ExtensionSource]

    var id: String { pkgName }
}

enum InstallPhase: String, Codable, Sendable, Equatable {
    case queued = "QUEUED", download = "DOWNLOAD", verify = "VERIFY", convert = "CONVERT", load = "LOAD"
    case done = "DONE", failed = "FAILED", unknown

    init(from decoder: Decoder) throws {
        self = InstallPhase(rawValue: try decoder.singleValueContainer().decode(String.self)) ?? .unknown
    }

    var isFinished: Bool { self == .done || self == .failed }
}

struct ExtensionProgress: Codable, Sendable, Equatable {
    var jobId: String
    var pkgName: String?
    var phase: InstallPhase
    var fraction: Double?
    var error: HostError?
    var `extension`: InstalledExtension?

    init(jobId: String, pkgName: String?, phase: InstallPhase, fraction: Double? = nil, error: HostError? = nil,
         `extension`: InstalledExtension? = nil) {
        self.jobId = jobId
        self.pkgName = pkgName
        self.phase = phase
        self.fraction = fraction
        self.error = error
        self.extension = `extension`
    }
}

struct HostToast: Codable, Sendable, Equatable {
    var text: String
    var long: Bool

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        text = try c.decodeIfPresent(String.self, forKey: .text) ?? ""
        long = try c.decodeIfPresent(Bool.self, forKey: .long) ?? false
    }
}

enum HostEvent: Sendable, Equatable {
    case progress(ExtensionProgress)
    case toast(HostToast)
    case other(String)

    static func decode(_ data: Data) throws -> HostEvent {
        struct Name: Decodable { var event: String }
        struct Envelope<T: Decodable>: Decodable { var data: T }
        let decoder = JSONDecoder()
        switch try decoder.decode(Name.self, from: data).event {
        case "ext.progress": return .progress(try decoder.decode(Envelope<ExtensionProgress>.self, from: data).data)
        case "host.toast": return .toast(try decoder.decode(Envelope<HostToast>.self, from: data).data)
        case let name: return .other(name)
        }
    }
}

// MARK: - JSONValue, SourceManga, SourceChapter, SourcePage & SourceFilter

enum JSONValue: Codable, Sendable, Hashable {
    case null
    case bool(Bool)
    case number(Double)
    case string(String)
    case array([JSONValue])
    case object([String: JSONValue])

    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let value = try? c.decode(Bool.self) { self = .bool(value) }
        else if let value = try? c.decode(Double.self) { self = .number(value) }
        else if let value = try? c.decode(String.self) { self = .string(value) }
        else if let value = try? c.decode([JSONValue].self) { self = .array(value) }
        else { self = .object(try c.decode([String: JSONValue].self)) }
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .null: try c.encodeNil()
        case let .bool(value): try c.encode(value)
        case let .number(value):
            if value.rounded() == value, abs(value) < 9.0e15 { try c.encode(Int64(value)) } else { try c.encode(value) }
        case let .string(value): try c.encode(value)
        case let .array(value): try c.encode(value)
        case let .object(value): try c.encode(value)
        }
    }
}

struct SourceManga: Codable, Sendable, Hashable, Identifiable {
    var url: String
    var title: String
    var artist: String?
    var author: String?
    var description: String?
    var genre: String?
    var status: Int
    var thumbnailUrl: String?
    var updateStrategy: String
    var initialized: Bool
    var memo: [String: JSONValue]

    var id: String { url }

    init(url: String, title: String, artist: String? = nil, author: String? = nil, description: String? = nil,
         genre: String? = nil, status: Int = 0, thumbnailUrl: String? = nil, updateStrategy: String = "ALWAYS_UPDATE",
         initialized: Bool = false, memo: [String: JSONValue] = [:]) {
        self.url = url
        self.title = title
        self.artist = artist
        self.author = author
        self.description = description
        self.genre = genre
        self.status = status
        self.thumbnailUrl = thumbnailUrl
        self.updateStrategy = updateStrategy
        self.initialized = initialized
        self.memo = memo
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        url = try c.decode(String.self, forKey: .url)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        artist = try c.decodeIfPresent(String.self, forKey: .artist)
        author = try c.decodeIfPresent(String.self, forKey: .author)
        description = try c.decodeIfPresent(String.self, forKey: .description)
        genre = try c.decodeIfPresent(String.self, forKey: .genre)
        status = try c.decodeIfPresent(Int.self, forKey: .status) ?? 0
        thumbnailUrl = try c.decodeIfPresent(String.self, forKey: .thumbnailUrl)
        updateStrategy = try c.decodeIfPresent(String.self, forKey: .updateStrategy) ?? "ALWAYS_UPDATE"
        initialized = try c.decodeIfPresent(Bool.self, forKey: .initialized) ?? false
        memo = try c.decodeIfPresent([String: JSONValue].self, forKey: .memo) ?? [:]
    }

    func updated(with details: SourceManga) -> SourceManga {
        var merged = self
        merged.title = details.title.isEmpty ? title : details.title
        merged.artist = details.artist ?? artist
        merged.author = details.author ?? author
        merged.description = details.description ?? description
        merged.genre = details.genre ?? genre
        merged.status = details.status
        merged.thumbnailUrl = details.thumbnailUrl ?? thumbnailUrl
        merged.updateStrategy = details.updateStrategy
        merged.initialized = true
        merged.memo = memo.merging(details.memo) { _, new in new }
        return merged
    }
}

struct SourceChapter: Codable, Sendable, Hashable, Identifiable {
    var url: String
    var name: String
    var dateUpload: Int64
    var chapterNumber: Double
    var scanlator: String?
    var memo: [String: JSONValue]

    var id: String { url }

    init(url: String, name: String, dateUpload: Int64 = 0, chapterNumber: Double = -1, scanlator: String? = nil,
         memo: [String: JSONValue] = [:]) {
        self.url = url
        self.name = name
        self.dateUpload = dateUpload
        self.chapterNumber = chapterNumber
        self.scanlator = scanlator
        self.memo = memo
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        url = try c.decode(String.self, forKey: .url)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        dateUpload = try c.decodeIfPresent(Int64.self, forKey: .dateUpload) ?? 0
        chapterNumber = try c.decodeIfPresent(Double.self, forKey: .chapterNumber) ?? -1
        scanlator = try c.decodeIfPresent(String.self, forKey: .scanlator)
        memo = try c.decodeIfPresent([String: JSONValue].self, forKey: .memo) ?? [:]
    }
}

struct SourcePage: Codable, Sendable, Hashable, Identifiable {
    var index: Int
    var url: String
    var imageUrl: String?

    var id: Int { index }

    init(index: Int, url: String = "", imageUrl: String? = nil) {
        self.index = index
        self.url = url
        self.imageUrl = imageUrl
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        index = try c.decode(Int.self, forKey: .index)
        url = try c.decodeIfPresent(String.self, forKey: .url) ?? ""
        imageUrl = try c.decodeIfPresent(String.self, forKey: .imageUrl)
    }
}

struct MangasPage: Codable, Sendable, Equatable {
    var mangas: [SourceManga]
    var hasNextPage: Bool
}

struct MangaUpdate: Codable, Sendable, Equatable {
    var manga: SourceManga
    var chapters: [SourceChapter]
}

struct ImageFile: Codable, Sendable, Equatable {
    var path: String
    var mimeType: String?
    var size: Int64
}

indirect enum SourceFilter: Codable, Sendable, Hashable {
    case header(name: String)
    case separator(name: String)
    case select(name: String, values: [String], state: Int)
    case text(name: String, state: String)
    case checkbox(name: String, state: Bool)
    case tristate(name: String, state: Int)
    case group(name: String, state: [SourceFilter])
    case sort(name: String, values: [String], state: SortSelection?)
    case unknown(JSONValue)

    struct SortSelection: Codable, Sendable, Hashable {
        var index: Int
        var ascending: Bool

        init(index: Int, ascending: Bool) {
            self.index = index
            self.ascending = ascending
        }
    }

    private enum Keys: String, CodingKey { case type, name, values, state }

    var name: String {
        switch self {
        case let .header(name), let .separator(name), let .select(name, _, _), let .text(name, _), let .checkbox(name, _),
             let .tristate(name, _), let .group(name, _), let .sort(name, _, _):
            return name
        case .unknown:
            return ""
        }
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        let name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        switch try c.decodeIfPresent(String.self, forKey: .type) {
        case "header": self = .header(name: name)
        case "separator": self = .separator(name: name)
        case "select":
            self = .select(name: name, values: try c.decodeIfPresent([String].self, forKey: .values) ?? [],
                           state: try c.decodeIfPresent(Int.self, forKey: .state) ?? 0)
        case "text": self = .text(name: name, state: try c.decodeIfPresent(String.self, forKey: .state) ?? "")
        case "checkbox": self = .checkbox(name: name, state: try c.decodeIfPresent(Bool.self, forKey: .state) ?? false)
        case "tristate": self = .tristate(name: name, state: try c.decodeIfPresent(Int.self, forKey: .state) ?? 0)
        case "group": self = .group(name: name, state: try c.decodeIfPresent([SourceFilter].self, forKey: .state) ?? [])
        case "sort":
            self = .sort(name: name, values: try c.decodeIfPresent([String].self, forKey: .values) ?? [],
                         state: try c.decodeIfPresent(SortSelection.self, forKey: .state))
        default: self = .unknown(try JSONValue(from: decoder))
        }
    }

    func encode(to encoder: Encoder) throws {
        if case let .unknown(value) = self {
            try value.encode(to: encoder)
            return
        }
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(name, forKey: .name)
        switch self {
        case .header: try c.encode("header", forKey: .type)
        case .separator: try c.encode("separator", forKey: .type)
        case let .select(_, values, state):
            try c.encode("select", forKey: .type)
            try c.encode(values, forKey: .values)
            try c.encode(state, forKey: .state)
        case let .text(_, state):
            try c.encode("text", forKey: .type)
            try c.encode(state, forKey: .state)
        case let .checkbox(_, state):
            try c.encode("checkbox", forKey: .type)
            try c.encode(state, forKey: .state)
        case let .tristate(_, state):
            try c.encode("tristate", forKey: .type)
            try c.encode(state, forKey: .state)
        case let .group(_, state):
            try c.encode("group", forKey: .type)
            try c.encode(state, forKey: .state)
        case let .sort(_, values, state):
            try c.encode("sort", forKey: .type)
            try c.encode(values, forKey: .values)
            try c.encodeIfPresent(state, forKey: .state)
        case .unknown:
            break
        }
    }
}

// MARK: - Source Preferences

struct SourcePreference: Codable, Sendable, Hashable {
    var type: String
    var key: String?
    var title: String?
    var summary: String?
    var visible: Bool
    var enabled: Bool
    var dialogTitle: String?
    var dialogMessage: String?
    var entries: [String]?
    var entryValues: [String]?
    var value: JSONValue?
    var `default`: JSONValue?

    private enum Keys: String, CodingKey {
        case type, key, title, summary, visible, enabled, dialogTitle, dialogMessage, entries, entryValues, value, `default`
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        type = try c.decodeIfPresent(String.self, forKey: .type) ?? ""
        key = try c.decodeIfPresent(String.self, forKey: .key)
        title = try c.decodeIfPresent(String.self, forKey: .title)
        summary = try c.decodeIfPresent(String.self, forKey: .summary)
        visible = try c.decodeIfPresent(Bool.self, forKey: .visible) ?? true
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        dialogTitle = try c.decodeIfPresent(String.self, forKey: .dialogTitle)
        dialogMessage = try c.decodeIfPresent(String.self, forKey: .dialogMessage)
        entries = try c.decodeIfPresent([String].self, forKey: .entries)
        entryValues = try c.decodeIfPresent([String].self, forKey: .entryValues)
        value = try c.decodeIfPresent(JSONValue.self, forKey: .value)
        self.default = try c.decodeIfPresent(JSONValue.self, forKey: .default)
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(type, forKey: .type)
        try c.encodeIfPresent(key, forKey: .key)
        try c.encodeIfPresent(title, forKey: .title)
        try c.encodeIfPresent(summary, forKey: .summary)
        try c.encode(visible, forKey: .visible)
        try c.encode(enabled, forKey: .enabled)
        try c.encodeIfPresent(dialogTitle, forKey: .dialogTitle)
        try c.encodeIfPresent(dialogMessage, forKey: .dialogMessage)
        try c.encodeIfPresent(entries, forKey: .entries)
        try c.encodeIfPresent(entryValues, forKey: .entryValues)
        try c.encodeIfPresent(value, forKey: .value)
        try c.encodeIfPresent(self.default, forKey: .default)
    }

    var stringValue: String? {
        if case let .string(text) = value { return text }
        if case let .string(text) = self.default { return text }
        return nil
    }

    var stringsValue: [String] {
        for candidate in [value, self.default] {
            if case let .array(items) = candidate {
                return items.compactMap { if case let .string(text) = $0 { return text } else { return nil } }
            }
        }
        return []
    }

    var boolValue: Bool {
        if case let .bool(on) = value { return on }
        if case let .bool(on) = self.default { return on }
        return false
    }

    func entry(for value: String) -> String {
        guard let values = entryValues, let index = values.firstIndex(of: value), let entries, index < entries.count else {
            return value
        }
        return entries[index]
    }

    var shownSummary: String? {
        guard let summary else { return nil }
        guard type == "list", summary.contains("%s") else { return summary }
        return summary.replacingOccurrences(of: "%s", with: stringValue.map(entry(for:)) ?? "")
    }

    var isEditable: Bool {
        enabled && ["editText", "list", "multiSelectList", "switch", "checkBox"].contains(type)
    }
}

struct SourcePreferenceResult: Codable, Sendable, Equatable {
    var accepted: Bool
    var preferences: [SourcePreference]
}

// MARK: - HTTP Fetch & Cookies

struct FetchRequest: Codable, Sendable, Equatable {
    var id: String
    var url: String
    var method: String
    var headers: [[String]]
    var timeoutMillis: Int64
}

struct FetchResult: Codable, Sendable, Equatable {
    var id: String
    var code: Int
    var message: String
    var headers: [[String]]
    var `protocol`: String?
    var error: HostError?

    init(id: String, code: Int = 0, message: String = "", headers: [[String]] = [], `protocol`: String? = nil,
         error: HostError? = nil) {
        self.id = id
        self.code = code
        self.message = message
        self.headers = headers
        self.protocol = `protocol`
        self.error = error
    }

    static func failure(_ id: String, _ error: HostError) -> FetchResult {
        FetchResult(id: id, error: error)
    }
}

enum ExtensionFetch {
    static let managedRequestHeaders: Set<String> = ["accept-encoding", "content-length", "host", "connection"]
    static let decodedEncodings: Set<String> = ["gzip", "x-gzip", "deflate", "br", "identity"]

    static func urlRequest(_ request: FetchRequest, body: Data?) throws -> URLRequest {
        guard let url = URL(string: request.url), let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https", url.host != nil else {
            throw HostError(code: "NETWORK", message: "不支援的網址：\(request.url)", url: request.url)
        }
        var urlRequest = URLRequest(url: url)
        urlRequest.httpMethod = request.method.isEmpty ? "GET" : request.method.uppercased()
        urlRequest.timeoutInterval = max(1, Double(request.timeoutMillis) / 1000)
        urlRequest.httpShouldHandleCookies = false
        urlRequest.cachePolicy = .reloadIgnoringLocalCacheData
        for (name, value) in joinedHeaders(request.headers) {
            urlRequest.setValue(value, forHTTPHeaderField: name)
        }
        if let body, !body.isEmpty || request.method.uppercased() != "GET" {
            urlRequest.httpBody = body
        }
        return urlRequest
    }

    static func joinedHeaders(_ pairs: [[String]]) -> [(String, String)] {
        var order: [String] = []
        var values: [String: (name: String, values: [String])] = [:]
        for pair in pairs where pair.count == 2 {
            let key = pair[0].lowercased()
            if managedRequestHeaders.contains(key) || pair[0].isEmpty { continue }
            if values[key] == nil {
                order.append(key)
                values[key] = (pair[0], [])
            }
            values[key]!.values.append(pair[1])
        }
        return order.map { key in
            let entry = values[key]!
            return (entry.name, entry.values.joined(separator: key == "cookie" ? "; " : ", "))
        }
    }

    static func result(id: String, response: HTTPURLResponse, `protocol`: String? = nil) -> FetchResult {
        var headers: [[String]] = []
        var encoding: String?
        for (key, value) in response.allHeaderFields {
            guard let name = key as? String else { continue }
            let text = "\(value)"
            if name.lowercased() == "content-encoding" { encoding = text.lowercased() }
        }
        let decoded = encoding.map { decodedEncodings.contains($0.trimmingCharacters(in: .whitespaces)) } ?? false
        for (key, value) in response.allHeaderFields {
            guard let name = key as? String else { continue }
            let text = "\(value)"
            switch name.lowercased() {
            case "set-cookie":
                headers += splitSetCookie(text).map { [name, $0] }
            case "content-encoding", "content-length":
                if !decoded { headers.append([name, text]) }
            default:
                headers.append([name, text])
            }
        }
        headers.sort { $0[0].lowercased() < $1[0].lowercased() }
        return FetchResult(id: id, code: response.statusCode, message: "", headers: headers, protocol: `protocol`)
    }

    static func splitSetCookie(_ joined: String) -> [String] {
        var cookies: [String] = []
        var current = ""
        let characters = Array(joined)
        var index = 0
        while index < characters.count {
            let character = characters[index]
            if character == ",", startsCookie(characters, after: index) {
                cookies.append(current.trimmingCharacters(in: .whitespaces))
                current = ""
            } else {
                current.append(character)
            }
            index += 1
        }
        let last = current.trimmingCharacters(in: .whitespaces)
        if !last.isEmpty { cookies.append(last) }
        return cookies.filter { !$0.isEmpty }
    }

    private static func startsCookie(_ characters: [Character], after index: Int) -> Bool {
        var i = index + 1
        while i < characters.count, characters[i] == " " || characters[i] == "\t" { i += 1 }
        let start = i
        while i < characters.count, !" \t;,=".contains(characters[i]) { i += 1 }
        return i > start && i < characters.count && characters[i] == "="
    }

    static func error(_ error: Error, url: String) -> HostError {
        guard let urlError = error as? URLError else {
            return HostError(code: "NETWORK", message: "\(error)", url: url)
        }
        switch urlError.code {
        case .timedOut:
            return HostError(code: "TIMEOUT", message: "連線逾時：\(url)", retryable: true, url: url)
        case .cancelled:
            return HostError(code: "CANCELLED", message: "已取消", url: url)
        case .notConnectedToInternet, .networkConnectionLost, .cannotFindHost, .cannotConnectToHost, .dnsLookupFailed,
             .internationalRoamingOff, .dataNotAllowed:
            return HostError(code: "NETWORK", message: urlError.localizedDescription, retryable: true, url: url)
        default:
            return HostError(code: "NETWORK", message: urlError.localizedDescription, url: url)
        }
    }
}

struct HostCookie: Codable, Sendable, Equatable {
    var name: String
    var value: String
    var domain: String
    var path: String
    var expiresAt: Int64?
    var secure: Bool
    var httpOnly: Bool
    var hostOnly: Bool

    init(name: String, value: String, domain: String, path: String = "/", expiresAt: Int64? = nil,
         secure: Bool = false, httpOnly: Bool = false, hostOnly: Bool = false) {
        self.name = name
        self.value = value
        self.domain = domain
        self.path = path
        self.expiresAt = expiresAt
        self.secure = secure
        self.httpOnly = httpOnly
        self.hostOnly = hostOnly
    }

    init(_ cookie: HTTPCookie) {
        self.init(
            name: cookie.name,
            value: cookie.value,
            domain: cookie.domain,
            path: cookie.path,
            expiresAt: cookie.expiresDate.map { Int64(($0.timeIntervalSince1970 * 1000).rounded()) },
            secure: cookie.isSecure,
            httpOnly: cookie.isHTTPOnly,
            hostOnly: !cookie.domain.hasPrefix(".")
        )
    }

    func applies(to host: String) -> Bool {
        let host = host.lowercased()
        let domain = self.domain.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        if hostOnly { return host == domain }
        return host == domain || host.hasSuffix("." + domain)
    }
}

enum CloudflareChallenge {
    static func isChallenge(status: Int, headers: [String: String], body: Data?) -> Bool {
        guard status == 403 || status == 503 else { return false }
        var lower: [String: String] = [:]
        for (name, value) in headers { lower[name.lowercased()] = value }
        if lower["cf-mitigated"]?.lowercased() == "challenge" { return true }
        guard let server = lower["server"]?.lowercased(), server.contains("cloudflare") else { return false }
        guard let body, let text = String(data: body.prefix(512 * 1024), encoding: .utf8) else { return false }
        return ["/cdn-cgi/challenge-platform/", "challenge-form", "cf-chl-", "cf_chl_"].contains { text.contains($0) }
    }

    static func error(url: String, reason: String) -> HostError {
        HostError(code: "CLOUDFLARE", message: "網站受保護：\(reason)", retryable: true, url: url)
    }
}

// MARK: - ExtensionHostClient

protocol ExtensionTransport: Sendable {
    func send(method: String, params: Data) async throws -> Data
}

struct ExtensionHostClient: Sendable {
    let transport: ExtensionTransport

    init(transport: ExtensionTransport) {
        self.transport = transport
    }

    func hello() async throws -> HostHello {
        try await call("host.hello", Empty())
    }

    func initialize(_ params: HostInitParams) async throws {
        let _: Empty = try await call("host.init", params)
    }

    func repos() async throws -> [ExtensionRepo] {
        try await call("repo.list", Empty())
    }

    func addRepo(_ url: String) async throws -> ExtensionRepo {
        try await call("repo.add", URLParams(url: url))
    }

    func removeRepo(_ indexUrl: String) async throws {
        let _: Empty = try await call("repo.remove", URLParams(url: indexUrl))
    }

    func setRepoEnabled(_ indexUrl: String, _ enabled: Bool) async throws -> ExtensionRepo {
        try await call("repo.setEnabled", RepoEnabledParams(url: indexUrl, enabled: enabled))
    }

    func refreshRepos() async throws -> RepoRefreshResult {
        try await call("repo.refresh", Empty())
    }

    func availableExtensions(lang: String? = nil, includeNsfw: Bool = true) async throws -> [AvailableExtension] {
        try await call("ext.listAvailable", ListAvailableParams(lang: lang, includeNsfw: includeNsfw))
    }

    func installedExtensions() async throws -> [InstalledExtension] {
        try await call("ext.listInstalled", Empty())
    }

    func install(_ pkgName: String, repoIndexUrl: String?) async throws -> String {
        let job: Job = try await call("ext.install", InstallParams(pkgName: pkgName, repoIndexUrl: repoIndexUrl))
        return job.jobId
    }

    func installFile(_ path: String) async throws -> String {
        let job: Job = try await call("ext.installFile", PathParams(path: path))
        return job.jobId
    }

    func update(_ pkgName: String) async throws -> String {
        let job: Job = try await call("ext.update", PkgParams(pkgName: pkgName))
        return job.jobId
    }

    func uninstall(_ pkgName: String) async throws {
        let _: Empty = try await call("ext.uninstall", PkgParams(pkgName: pkgName))
    }

    func trust(_ pkgName: String, versionCode: Int64, signatureHash: String) async throws -> InstalledExtension {
        try await call("ext.trust", TrustParams(pkgName: pkgName, versionCode: versionCode, signatureHash: signatureHash))
    }

    func sources() async throws -> [ExtensionSource] {
        try await call("source.list", Empty())
    }

    func popular(_ sourceId: String, page: Int) async throws -> MangasPage {
        try await call("source.popular", BrowseParams(sourceId: sourceId, page: page))
    }

    func latest(_ sourceId: String, page: Int) async throws -> MangasPage {
        try await call("source.latest", BrowseParams(sourceId: sourceId, page: page))
    }

    func search(_ sourceId: String, page: Int, query: String, filters: [SourceFilter]? = nil) async throws -> MangasPage {
        try await call("source.search", SearchParams(sourceId: sourceId, page: page, query: query, filters: filters))
    }

    func filters(_ sourceId: String) async throws -> [SourceFilter] {
        try await call("source.filters", SourceParams(sourceId: sourceId))
    }

    func mangaUpdate(_ sourceId: String, manga: SourceManga, chapters: [SourceChapter] = [],
                     details: Bool = true, chapterList: Bool = true) async throws -> MangaUpdate {
        try await call("source.mangaUpdate", MangaUpdateParams(sourceId: sourceId, manga: manga, chapters: chapters,
                                                               fetchDetails: details, fetchChapters: chapterList))
    }

    func pages(_ sourceId: String, chapter: SourceChapter) async throws -> [SourcePage] {
        try await call("source.pages", ChapterParams(sourceId: sourceId, chapter: chapter))
    }

    func fetchImage(_ sourceId: String, page: SourcePage) async throws -> ImageFile {
        try await call("source.fetchImage", PageParams(sourceId: sourceId, page: page))
    }

    func fetchCover(_ sourceId: String, url: String) async throws -> ImageFile {
        try await call("source.fetchCover", CoverParams(sourceId: sourceId, url: url))
    }

    func mangaWebURL(_ sourceId: String, manga: SourceManga) async throws -> String {
        let url: URLResult = try await call("source.mangaUrl", MangaParams(sourceId: sourceId, manga: manga))
        return url.url
    }

    func preferences(_ sourceId: String) async throws -> [SourcePreference] {
        try await call("source.preferences", SourceParams(sourceId: sourceId))
    }

    func setPreference(_ sourceId: String, index: Int, key: String?, value: JSONValue) async throws -> SourcePreferenceResult {
        try await call("source.setPreference", SetPreferenceParams(sourceId: sourceId, index: index, key: key, value: value))
    }

    @discardableResult
    func importPreferences(_ sources: [SourcePreferencesImportItem]) async throws -> Int {
        let res: ImportedPreferencesResult = try await call("prefs.importAll", PreferencesImportParams(sources: sources))
        return res.imported
    }

    func setCookies(_ cookies: [HostCookie], for url: String) async throws {
        let _: Empty = try await call("net.cookies.set", CookiesParams(url: url, cookies: cookies))
    }

    func call<Params: Encodable, Result: Decodable>(_ method: String, _ params: Params) async throws -> Result {
        let response = try await transport.send(method: method, params: try JSONEncoder().encode(params))
        return try Self.decodeResponse(response)
    }

    static func decodeResponse<Result: Decodable>(_ data: Data) throws -> Result {
        if let failure = try? JSONDecoder().decode(Failure.self, from: data), let error = failure.error {
            throw error
        }
        if Result.self == Empty.self, let empty = Empty() as? Result {
            return empty
        }
        do {
            return try JSONDecoder().decode(Success<Result>.self, from: data).result
        } catch {
            throw HostError(code: "INTERNAL", message: "無法解析擴充執行環境回應：\(error)")
        }
    }

    struct SourcePreferencesImportItem: Codable, Sendable {
        var sourceKey: String
        var values: [PreferenceValueImportItem]
    }

    struct PreferenceValueImportItem: Codable, Sendable {
        var key: String
        var type: String
        var value: JSONValue
    }

    struct PreferencesImportParams: Codable, Sendable {
        var sources: [SourcePreferencesImportItem]
    }

    struct ImportedPreferencesResult: Codable, Sendable {
        var imported: Int
    }

    struct Failure: Decodable { var error: HostError? }
    struct Success<Result: Decodable>: Decodable { var result: Result }
    struct Empty: Codable {}
    struct URLParams: Codable { var url: String }
    struct PathParams: Codable { var path: String }
    struct RepoEnabledParams: Codable { var url: String; var enabled: Bool }
    struct ListAvailableParams: Codable { var lang: String?; var includeNsfw: Bool }
    struct InstallParams: Codable { var pkgName: String; var repoIndexUrl: String? }
    struct PkgParams: Codable { var pkgName: String }
    struct TrustParams: Codable { var pkgName: String; var versionCode: Int64; var signatureHash: String }
    struct Job: Codable { var jobId: String }
    struct BrowseParams: Codable { var sourceId: String; var page: Int }
    struct SearchParams: Codable { var sourceId: String; var page: Int; var query: String; var filters: [SourceFilter]? }
    struct SourceParams: Codable { var sourceId: String }
    struct MangaUpdateParams: Codable {
        var sourceId: String
        var manga: SourceManga
        var chapters: [SourceChapter]
        var fetchDetails: Bool
        var fetchChapters: Bool
    }
    struct ChapterParams: Codable { var sourceId: String; var chapter: SourceChapter }
    struct PageParams: Codable { var sourceId: String; var page: SourcePage }
    struct CoverParams: Codable { var sourceId: String; var url: String }
    struct MangaParams: Codable { var sourceId: String; var manga: SourceManga }
    struct URLResult: Codable { var url: String }
    struct SetPreferenceParams: Codable { var sourceId: String; var index: Int; var key: String?; var value: JSONValue }
    struct CookiesParams: Codable { var url: String; var cookies: [HostCookie] }
}
