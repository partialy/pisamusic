import Foundation

struct GatewayBootstrap: Decodable {
    struct MusicSources: Decodable {
        struct Source: Decodable {
            let serviceBaseUrl: String?
            let enabled: Bool?
            let capabilities: [String]?
        }
        struct Quality: Decodable {
            let key: String
            let value: String
            let label: String
            let rank: Int
        }
        struct Kuwo: Decodable {
            let legacySearch: Bool?
            let musicServiceSearch: Bool?
        }
        let kuwo: Kuwo?
        let sources: [String: Source]?
        let qualities: [String: [Quality]]?
    }

    let endpoints: [String: String]
    let gatewaySign: GatewaySigningConfiguration?
    let musicSources: MusicSources?

    func endpoint(_ key: String) -> URL? { endpoints[key].flatMap(URL.init(string:)) }
    func sourceBaseURL(_ source: String) -> URL? {
        musicSources?.sources?[source]?.serviceBaseUrl.flatMap(URL.init(string:))
    }

    private var origins: [URL] {
        let configured = Array(endpoints.values) + (musicSources?.sources?.values.compactMap(\.serviceBaseUrl) ?? [])
        return configured.compactMap(URL.init(string:))
    }

    /// 精确约束 origin 和路径段前缀，避免把签名提供给任意相似域名。
    func permits(_ target: URL, environment: APIEnvironment) -> Bool {
        guard target.user == nil, target.password == nil, target.fragment == nil,
              target.host != nil, target.scheme == "https" || (environment == .debug && target.scheme == "http") else {
            return false
        }
        return origins.contains { base in
            guard base.scheme == target.scheme, base.host == target.host, base.port == target.port,
                  base.user == nil, base.password == nil else { return false }
            let prefix = base.path.hasSuffix("/") ? base.path : base.path + "/"
            return target.path == base.path || target.path.hasPrefix(prefix)
        }
    }
}

/// 配置和签名由同一份启动快照提供，音源请求不携带系统账号 Token。
final class MusicGatewayClient {
    private let system: SystemAPIClient
    private let transport: APITransport
    private var snapshot: GatewayBootstrap?
    private var inFlight: Task<GatewayBootstrap, Error>?

    init(system: SystemAPIClient, transport: APITransport = APITransport()) {
        self.system = system
        self.transport = transport
    }

    func configuration(refresh: Bool = false) async throws -> GatewayBootstrap {
        if !refresh, let snapshot { return snapshot }
        if let inFlight { return try await inFlight.value }
        let task = Task<GatewayBootstrap, Error> {
            let config: GatewayBootstrap = try await system.request(.get, path: "/api/config/v2/bootstrap")
            snapshot = config
            return config
        }
        inFlight = task
        defer { inFlight = nil }
        return try await task.value
    }

    func request<Value: Decodable>(
        _ method: HTTPMethod, url: URL, body: Data? = nil,
        snapshot: GatewayBootstrap, as type: Value.Type = Value.self
    ) async throws -> Value {
        guard snapshot.permits(url, environment: system.environment),
              let signing = snapshot.gatewaySign else {
            throw APIError.invalidRequest
        }
        let request = try GatewaySigner.signedRequest(url: url, method: method, body: body, config: signing)
        let (data, response) = try await transport.send(request)
        guard (200...299).contains(response.statusCode) else {
            throw APIError.server(status: response.statusCode, code: response.statusCode, key: nil, message: "", retryAfter: nil)
        }
        guard let result = try? JSONDecoder().decode(Value.self, from: data) else { throw APIError.invalidResponse }
        return result
    }
}
