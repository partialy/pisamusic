import Foundation

struct StorageUploadTicket: Decodable {
    let method: String
    let provider: String
    let sessionId: String
    let key: String
    let uploadUrl: String
    let uploadToken: String?
    let expiresAt: Int64
    let headers: [String: String]?
    let partSize: Int?
    let partCount: Int?
}

struct StorageUploadPart: Decodable {
    let partNumber: Int
    let uploadUrl: String
    let expiresAt: Int64
}

enum StorageUploadError: LocalizedError {
    case failed
    var errorDescription: String? { "文件上传失败，请重试" }
}

struct StorageAsset {
    enum Body { case data(Data), file(URL) }
    let fileName: String
    let mimeType: String
    let size: Int
    let body: Body
}

/// 存储请求独立于系统 API，不向对象存储发送账号凭证。大文件表单以临时文件流式传输。
final class StorageObjectUploader {
    private let environment: APIEnvironment
    private let transport = APITransport(resourceTimeout: 1800)

    init(environment: APIEnvironment) { self.environment = environment }

    func upload(_ asset: StorageAsset, ticket: StorageUploadTicket,
                signParts: (([Int]) async throws -> [StorageUploadPart])? = nil) async throws {
        guard UUID(uuidString: ticket.sessionId) != nil, !ticket.key.isEmpty,
              Self.isFresh(ticket.expiresAt) else { throw APIError.invalidResponse }
        switch (ticket.provider, ticket.method) {
        case ("r2", "PUT"):
            var request = try uploadRequest(ticket.uploadUrl, method: "PUT")
            for (key, value) in ticket.headers ?? [:] { request.setValue(value, forHTTPHeaderField: key) }
            let status = try await send(asset.body, request: request)
            guard (200...299).contains(status) || status == 412 else { throw StorageUploadError.failed }
        case ("qiniu", "POST"):
            guard let token = ticket.uploadToken, !token.isEmpty else { throw APIError.invalidResponse }
            var request = try uploadRequest(ticket.uploadUrl, method: "POST")
            let boundary = "Pisa-" + UUID().uuidString
            request.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
            let name = asset.fileName.replacingOccurrences(of: "\"", with: "_")
                .replacingOccurrences(of: "\r", with: "_").replacingOccurrences(of: "\n", with: "_")
            let fields = [("token", token), ("key", ticket.key), ("x:name", name)].map {
                "--\(boundary)\r\nContent-Disposition: form-data; name=\"\($0.0)\"\r\n\r\n\($0.1)\r\n"
            }.joined()
            let prefix = Data((fields + "--\(boundary)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"\(name)\"\r\nContent-Type: \(asset.mimeType)\r\n\r\n").utf8)
            let suffix = Data("\r\n--\(boundary)--\r\n".utf8)
            let status: Int
            switch asset.body {
            case .data(let data):
                status = try await send(.data(prefix + data + suffix), request: request)
            case .file(let file):
                let form = try await StorageMultipartFile.create(source: file, prefix: prefix, suffix: suffix, size: asset.size)
                defer { try? FileManager.default.removeItem(at: form) }
                status = try await send(.file(form), request: request)
            }
            guard (200...299).contains(status) else { throw StorageUploadError.failed }
        case ("r2", "MULTIPART"):
            guard let signParts else { throw APIError.invalidResponse }
            try await uploadParts(asset, ticket: ticket, signParts: signParts)
        default: throw APIError.invalidResponse
        }
    }

    private func uploadParts(_ asset: StorageAsset, ticket: StorageUploadTicket,
                             signParts: ([Int]) async throws -> [StorageUploadPart]) async throws {
        guard case .file(let file) = asset.body, let size = ticket.partSize, (1...32 * 1024 * 1024).contains(size),
              let count = ticket.partCount, count > 0, asset.size > 0,
              count == (asset.size - 1) / size + 1 else { throw APIError.invalidResponse }
        let reader = try StoragePartReader(file)
        for start in stride(from: 1, through: count, by: 8) {
            try Task.checkCancellation()
            let numbers = Array(start...min(count, start + 7))
            let parts = try await signParts(numbers)
            guard parts.count == numbers.count, Set(parts.map(\.partNumber)) == Set(numbers) else { throw APIError.invalidResponse }
            for part in parts.sorted(by: { $0.partNumber < $1.partNumber }) {
                try Task.checkCancellation()
                guard Self.isFresh(part.expiresAt) else { throw StorageUploadError.failed }
                let expected = min(size, asset.size - (part.partNumber - 1) * size)
                let data = try await reader.read(count: expected)
                let request = try uploadRequest(part.uploadUrl, method: "PUT")
                guard (200...299).contains(try await send(.data(data), request: request)) else { throw StorageUploadError.failed }
            }
        }
    }

    private func send(_ body: StorageAsset.Body, request input: URLRequest) async throws -> Int {
        var request = input
        switch body {
        case .file(let file):
            return try await transport.upload(request, file: file).1.statusCode
        case .data(let data):
            request.httpBody = data
            return try await transport.send(request).1.statusCode
        }
    }

    private func uploadRequest(_ value: String, method: String) throws -> URLRequest {
        guard let url = URL(string: value), url.host != nil, url.user == nil, url.password == nil, url.fragment == nil,
              url.scheme == "https" || (environment == .debug && url.scheme == "http") else { throw APIError.invalidResponse }
        var request = URLRequest(url: url)
        request.httpMethod = method
        return request
    }

    private static func isFresh(_ expiresAt: Int64) -> Bool {
        expiresAt > Int64(Date().timeIntervalSince1970 * 1000)
    }
}

private actor StoragePartReader {
    private let file: FileHandle

    init(_ url: URL) throws { file = try FileHandle(forReadingFrom: url) }

    deinit { try? file.close() }

    func read(count: Int) throws -> Data {
        guard let data = try file.read(upToCount: count), data.count == count else { throw StorageUploadError.failed }
        return data
    }
}

nonisolated private enum StorageMultipartFile {
    static func create(source: URL, prefix: Data, suffix: Data, size: Int) async throws -> URL {
        let task = Task.detached(priority: .utility) {
            let target = FileManager.default.temporaryDirectory.appending(path: "pisa-upload-" + UUID().uuidString)
            guard FileManager.default.createFile(atPath: target.path, contents: nil) else { throw StorageUploadError.failed }
            do {
                let input = try FileHandle(forReadingFrom: source)
                defer { try? input.close() }
                let output = try FileHandle(forWritingTo: target)
                defer { try? output.close() }
                try output.write(contentsOf: prefix)
                var remaining = size
                while remaining > 0 {
                    try Task.checkCancellation()
                    guard let data = try input.read(upToCount: min(1024 * 1024, remaining)), !data.isEmpty else {
                        throw StorageUploadError.failed
                    }
                    try output.write(contentsOf: data)
                    remaining -= data.count
                }
                try output.write(contentsOf: suffix)
                return target
            } catch {
                try? FileManager.default.removeItem(at: target)
                throw error
            }
        }
        return try await withTaskCancellationHandler { try await task.value } onCancel: { task.cancel() }
    }
}
