import Foundation

/// 配置和签名由同一份启动快照提供，音源请求不携带系统账号 Token。
final class MusicGatewayClient {
    private let system: SystemAPIClient
    private let transport: APITransport
    private var snapshot: GatewayBootstrap?
    private var inFlight: Task<GatewayBootstrap, Error>?
    private var inFlightGeneration = 0
    private var nextGeneration = 0

    var currentConfiguration: GatewayBootstrap? { snapshot }
    var onConfigurationUpdated: ((GatewayBootstrap) -> Void)?

    init(system: SystemAPIClient, transport: APITransport = APITransport()) {
        self.system = system
        self.transport = transport
    }

    func configuration(refresh: Bool = false) async throws -> GatewayBootstrap {
        if !refresh, let snapshot { return snapshot }
        if !refresh, let inFlight { return try await inFlight.value }
        nextGeneration += 1
        let generation = nextGeneration
        if refresh {
            inFlight?.cancel()
        }
        let task = Task<GatewayBootstrap, Error> {
            try await system.request(.get, path: "/api/config/v2/bootstrap")
        }
        inFlight = task
        inFlightGeneration = generation
        defer {
            if inFlightGeneration == generation {
                inFlight = nil
            }
        }
        let config = try await task.value
        if generation >= inFlightGeneration {
            snapshot = config
            onConfigurationUpdated?(config)
        }
        return config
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
