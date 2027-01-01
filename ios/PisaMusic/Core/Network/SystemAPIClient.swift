import Foundation

nonisolated struct APIRequestCredentials {
    var userToken: String? = nil
    var deviceToken: String? = nil
    var deviceID: String? = nil
}

struct EmptyAPIRequest: Encodable {}
struct EmptyAPIResponse: Decodable {}

enum SystemResponseMode: Equatable { case encrypted, plaintext }

private struct APIResponseStatus: Decodable {
    let code: Int
    let msg: String
    let success: Bool?
    let errorKey: String?
    let retryAfterSeconds: Int?
}

private struct APIResponseEnvelope<Value: Decodable>: Decodable {
    let data: Value?
}

/// 自有服务 API。业务层只提供相对路径和类型化数据，不直接组装加密请求。
final class SystemAPIClient {
    let environment: APIEnvironment
    private let transport: APITransport
    private let deviceModel: String
    private let signingMaterial: SystemSigningMaterial?
    private var serverClockOffset: Int64 = 0

    init(environment: APIEnvironment = .current, deviceModel: String, transport: APITransport = APITransport(), signingMaterial: SystemSigningMaterial? = nil) {
        self.environment = environment
        self.deviceModel = deviceModel
        self.transport = transport
        self.signingMaterial = signingMaterial
    }

    func request<Value: Decodable>(
        _ method: HTTPMethod,
        path: String,
        query: [URLQueryItem] = [],
        body: (any Encodable)? = nil,
        credentials: APIRequestCredentials = .init(),
        responseMode: SystemResponseMode = .encrypted,
        as type: Value.Type = Value.self
    ) async throws -> Value {
        let url = try environment.systemURL(path: path, query: query)
        var request = URLRequest(url: url)
        request.httpMethod = method.rawValue
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        request.setValue(Data(deviceModel.utf8).base64EncodedString(), forHTTPHeaderField: "Device-Model")
        request.setValue(Data("Model: \(deviceModel),Brand: Apple,Manufacturer: Apple".utf8).base64EncodedString(), forHTTPHeaderField: "Device-Info")
        if let token = credentials.userToken { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let token = credentials.deviceToken { request.setValue(token, forHTTPHeaderField: "x-pm-device-token") }
        if let id = credentials.deviceID { request.setValue(id, forHTTPHeaderField: "x-pm-device-id") }

        let material: SystemSigningMaterial?
        if responseMode == .encrypted {
            let resolved = try signingMaterial ?? SystemSigningMaterial.fromBuild()
            material = resolved
            let payload = method == .get ? nil : (try body.map { try JSONEncoder().encode($0) } ?? Data("{}".utf8))
            try SystemRequestCrypto.sign(&request, payload: payload, material: resolved,
                                         timestamp: Int64(Date().timeIntervalSince1970 * 1000) + serverClockOffset)
        } else {
            material = nil
            if let body { request.httpBody = try JSONEncoder().encode(body) }
        }

        let (raw, response) = try await transport.send(request)
        let decoder = JSONDecoder()
        let encrypted = try? decoder.decode(EncryptedEnvelope.self, from: raw)
        let data: Data
        if encrypted?.isEnc == true {
            guard let ciphertext = encrypted?.encData, let material else { throw APIError.encryption }
            do { data = try SystemRequestCrypto.decrypt(ciphertext, response: response, material: material) }
            catch { throw APIError.encryption }
            if let time = response.value(forHTTPHeaderField: SystemRequestCrypto.serverTimeHeader).flatMap(Int64.init) {
                serverClockOffset = time - Int64(Date().timeIntervalSince1970 * 1000)
            }
        } else {
            data = raw
        }

        guard let status = try? decoder.decode(APIResponseStatus.self, from: data) else {
            if !(200...299).contains(response.statusCode) {
                throw APIError.server(status: response.statusCode, code: response.statusCode, key: nil, message: "", retryAfter: nil)
            }
            throw APIError.invalidResponse
        }
        guard (200...299).contains(response.statusCode), status.code == 0, status.success != false else {
            throw APIError.server(
                status: response.statusCode, code: status.code, key: status.errorKey,
                message: status.msg, retryAfter: status.retryAfterSeconds ?? response.value(forHTTPHeaderField: "Retry-After").flatMap(Int.init)
            )
        }
        // 服务端在解密前拒绝的请求可能返回明文错误；受保护接口的成功响应必须通过信封校验。
        guard responseMode == .plaintext || encrypted?.isEnc == true else { throw APIError.encryption }
        if Value.self == EmptyAPIResponse.self, let empty = EmptyAPIResponse() as? Value { return empty }
        guard let value = try? decoder.decode(APIResponseEnvelope<Value>.self, from: data).data else {
            throw APIError.invalidResponse
        }
        return value
    }
}
