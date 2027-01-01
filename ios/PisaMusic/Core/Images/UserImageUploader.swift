import Foundation

/// 七牛 POST 和 R2 PUT 共用已压缩的文件，命名、MIME 和字节数保持一致。
final class UserImageUploader {
    private let environment: APIEnvironment
    private let transport = APITransport()

    init(environment: APIEnvironment) { self.environment = environment }

    func upload(_ image: CompressedUserImage, ticket: ImageUploadTicket) async throws {
        guard ticket.expiresAt > Int64(Date().timeIntervalSince1970 * 1000),
              UUID(uuidString: ticket.sessionId) != nil, !ticket.key.isEmpty,
              let url = URL(string: ticket.uploadUrl), url.host != nil, url.user == nil, url.password == nil, url.fragment == nil,
              url.scheme == "https" || (environment == .debug && url.scheme == "http") else { throw APIError.invalidResponse }
        var request = URLRequest(url: url)
        if ticket.method == "PUT", ticket.provider == "r2" {
            request.httpMethod = "PUT"
            for (key, value) in ticket.headers ?? [:] { request.setValue(value, forHTTPHeaderField: key) }
            request.httpBody = image.data
        } else if ticket.method == "POST", ticket.provider == "qiniu", let token = ticket.uploadToken, !token.isEmpty {
            let boundary = "Pisa-\(UUID().uuidString)"
            var data = Data()
            for (key, value) in [("token", token), ("key", ticket.key), ("x:name", image.fileName)] {
                data.append(Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"\(key)\"\r\n\r\n\(value)\r\n".utf8))
            }
            data.append(Data("--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"\(image.fileName)\"\r\nContent-Type: \(image.mimeType)\r\n\r\n".utf8))
            data.append(image.data)
            data.append(Data("\r\n--\(boundary)--\r\n".utf8))
            request.httpMethod = "POST"
            request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
            request.httpBody = data
        } else { throw APIError.invalidResponse }
        let (_, response) = try await transport.send(request)
        guard (200...299).contains(response.statusCode) || (ticket.method == "PUT" && response.statusCode == 412) else { throw APIError.imageUpload }
    }
}
