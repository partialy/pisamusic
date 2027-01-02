import Foundation

/// 配置和签名由同一份启动快照提供，音源请求不携带系统账号 Token。
final class MusicGatewayClient {
    private let system: SystemAPIClient
    private let transport: APITransport
    private var snapshot: GatewayBootstrap?
    private var inFlight: Task<GatewayBootstrap, Error>?

    var currentConfiguration: GatewayBootstrap? { snapshot }
    var startupLoader: (() async throws -> GatewayBootstrap)?
    var onConfigurationUpdated: ((GatewayBootstrap) -> Void)?

    init(system: SystemAPIClient, transport: APITransport = APITransport()) {
        self.system = system
        self.transport = transport
    }

    func clearSnapshot() { snapshot = nil }

    /// 刷新期间的普通请求也加入同一请求，避免使用正在失效的音源开关及签名。
    func configuration(refresh: Bool = false) async throws -> GatewayBootstrap {
        if let inFlight { return try await inFlight.value }
        if !refresh, let snapshot { return snapshot }
        let task = Task<GatewayBootstrap, Error> {
            let config: GatewayBootstrap
            if let startupLoader { config = try await startupLoader() }
            else { config = try await system.request(.get, path: "/api/config/v2/bootstrap") }
            try Task.checkCancellation()
            snapshot = config
            onConfigurationUpdated?(config)
            return config
        }
        inFlight = task
        defer { inFlight = nil }
        return try await task.value
    }

    func requireCurrentRouting(_ config: GatewayBootstrap) throws {
        try Task.checkCancellation()
        guard snapshot?.catalogRoutingKey == config.catalogRoutingKey else { throw CancellationError() }
    }

    func sourceBaseURL(_ source: MusicSource, snapshot: GatewayBootstrap) -> URL? {
        switch source {
        case .kg: snapshot.endpoint("kgBaseUrl")
        case .wy: snapshot.endpoint("wyBaseUrl")
        case .kgLite: snapshot.sourceBaseURL(source.rawValue)
        default: snapshot.sourceBaseURL(source.rawValue) ?? snapshot.endpoint("msBaseUrl")
        }
    }

    func get<Value: Decodable & Sendable>(source: MusicSource, path: String, query: [URLQueryItem], snapshot: GatewayBootstrap) async throws -> Value {
        guard let base = sourceBaseURL(source, snapshot: snapshot) else { throw APIError.invalidRequest }
        return try await get(base: base, path: path, query: query, snapshot: snapshot)
    }

    func get<Value: Decodable & Sendable>(base: URL, path: String, query: [URLQueryItem], snapshot: GatewayBootstrap) async throws -> Value {
        let url = try target(base: base, path: path, query: query)
        return try await request(.get, url: url, snapshot: snapshot)
    }

    func buildURL(base: URL, path: String, query: [URLQueryItem]) throws -> URL {
        try target(base: base, path: path, query: query)
    }

    /// 供三方账号登录与校验复用网关签名，保留原始 HTTP 状态与 Set-Cookie 响应头。
    func sendSigned(
        _ method: HTTPMethod,
        url: URL,
        body: Data? = nil,
        extraHeaders: [String: String] = [:],
        snapshot: GatewayBootstrap
    ) async throws -> (Data, HTTPURLResponse) {
        guard snapshot.permits(url, environment: system.environment),
              let signing = snapshot.gatewaySign else { throw APIError.invalidRequest }
        var request = try GatewaySigner.signedRequest(url: url, method: method, body: body, config: signing)
        if method == .post && body == nil {
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        request.setValue("no-store, no-cache, max-age=0", forHTTPHeaderField: "Cache-Control")
        request.setValue("no-cache", forHTTPHeaderField: "Pragma")
        request.setValue("1", forHTTPHeaderField: "X-ApiCache-Bypass")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        for (key, value) in extraHeaders {
            request.setValue(value, forHTTPHeaderField: key)
        }
        return try await transport.send(request)
    }

    private func target(base: URL, path: String, query: [URLQueryItem]) throws -> URL {
        guard var components = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else { throw APIError.invalidRequest }
        components.queryItems = query.isEmpty ? nil : query
        // 网关按表单规则解析查询，字面 '+' 需明确编码，避免改变关键词和 ID。
        components.percentEncodedQuery = components.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let url = components.url else { throw APIError.invalidRequest }
        return url
    }

    func request<Value: Decodable & Sendable>(
        _ method: HTTPMethod, url: URL, body: Data? = nil,
        snapshot: GatewayBootstrap, as type: Value.Type = Value.self
    ) async throws -> Value {
        let data = try await responseData(method, url: url, body: body, snapshot: snapshot)
        let worker = Task.detached(priority: .utility) {
            guard let result = try? JSONDecoder().decode(Value.self, from: data) else { throw APIError.invalidResponse }
            try Task.checkCancellation()
            return result
        }
        return try await withTaskCancellationHandler {
            try await worker.value
        } onCancel: { worker.cancel() }
    }

    private func responseData(_ method: HTTPMethod, url: URL, body: Data?, snapshot: GatewayBootstrap) async throws -> Data {
        guard snapshot.permits(url, environment: system.environment),
              let signing = snapshot.gatewaySign else { throw APIError.invalidRequest }
        let request = try GatewaySigner.signedRequest(url: url, method: method, body: body, config: signing)
        let (data, response) = try await transport.send(request)
        guard (200...299).contains(response.statusCode) else {
            throw APIError.server(status: response.statusCode, code: response.statusCode, key: nil, message: "", retryAfter: nil)
        }
        return data
    }
}
