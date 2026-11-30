import Foundation

final class ExtensionNetwork: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    typealias Reply = (_ id: Int64, _ meta: Data, _ body: Data?) -> Void

    private let reply: Reply
    private let lock = NSLock()
    private var tasks: [Int64: URLSessionTask] = [:]
    private var session: URLSession!

    init(reply: @escaping Reply) {
        self.reply = reply
        super.init()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.httpCookieAcceptPolicy = .never
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 1
        session = URLSession(configuration: configuration, delegate: self, delegateQueue: queue)
    }

    func perform(id: Int64, meta: Data, body: Data?) {
        let request: FetchRequest
        do {
            request = try JSONDecoder().decode(FetchRequest.self, from: meta)
        } catch {
            answer(id, .failure(String(id), HostError(code: "NETWORK", message: "無法讀取網路請求：\(error)")), nil)
            return
        }
        let urlRequest: URLRequest
        do {
            urlRequest = try ExtensionFetch.urlRequest(request, body: body)
        } catch {
            answer(id, .failure(request.id, (error as? HostError) ?? ExtensionFetch.error(error, url: request.url)), nil)
            return
        }
        ExtensionRuntime.shared.recordHostUserAgent(
            host: urlRequest.url?.host,
            userAgent: urlRequest.value(forHTTPHeaderField: "User-Agent")
        )
        send(id, request, urlRequest)
    }

    private func send(_ id: Int64, _ request: FetchRequest, _ urlRequest: URLRequest) {
        let task = session.dataTask(with: urlRequest) { [weak self] data, response, error in
            guard let self else { return }
            self.lock.withLock { _ = self.tasks.removeValue(forKey: id) }
            if let error {
                self.answer(id, .failure(request.id, ExtensionFetch.error(error, url: request.url)), nil)
            } else if let response = response as? HTTPURLResponse {
                let body = data ?? Data()
                var headers: [String: String] = [:]
                for (name, value) in response.allHeaderFields {
                    if let name = name as? String, let value = value as? String {
                        headers[name] = value
                    }
                }
                if CloudflareChallenge.isChallenge(status: response.statusCode, headers: headers, body: body) {
                    self.answer(
                        id,
                        .failure(request.id, CloudflareChallenge.error(url: request.url, reason: "請點擊開啟網站瀏覽器")),
                        nil
                    )
                } else {
                    self.answer(id, ExtensionFetch.result(id: request.id, response: response), body)
                }
            } else {
                self.answer(
                    id,
                    .failure(request.id, HostError(code: "NETWORK", message: "無有效 HTTP 回應", url: request.url)),
                    nil
                )
            }
        }
        lock.withLock { tasks[id] = task }
        task.resume()
    }

    func cancel(id: Int64) {
        let task = lock.withLock { tasks.removeValue(forKey: id) }
        task?.cancel()
    }

    private func answer(_ id: Int64, _ result: FetchResult, _ body: Data?) {
        guard let meta = try? JSONEncoder().encode(result) else { return }
        reply(id, meta, body)
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}
