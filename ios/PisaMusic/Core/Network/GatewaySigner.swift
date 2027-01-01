import Foundation
import CryptoKit

struct GatewaySigningConfiguration: Decodable {
    let secret: String
    let asValue: String

    enum CodingKeys: String, CodingKey {
        case secret
        case asValue = "as"
    }
}

/// 与 Android GatewaySigner v2 的编码、排序和请求体摘要规则一致。
enum GatewaySigner {
    private static let reservedQueryKeys: Set<String> = ["s", "t", "n", "enc"]

    static func signedRequest(
        url: URL, method: HTTPMethod, body: Data?,
        config: GatewaySigningConfiguration,
        timestamp: String = String(Int64(Date().timeIntervalSince1970 * 1000)),
        nonce: String = UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
    ) throws -> URLRequest {
        guard !config.secret.isEmpty, !config.asValue.isEmpty,
              var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
            throw APIError.invalidRequest
        }

        if let query = components.percentEncodedQuery {
            let items = try query.split(separator: "&", omittingEmptySubsequences: false).filter {
                let key = try decodeForm(String($0.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false).first ?? ""))
                return key != "res-dec"
            }
            components.percentEncodedQuery = items.isEmpty ? nil : items.joined(separator: "&")
        }
        guard let signedURL = components.url else { throw APIError.invalidRequest }
        let canonical = try canonicalString(method: method, url: signedURL, body: body ?? Data(),
                                            timestamp: timestamp, nonce: nonce, asValue: config.asValue)
        let signature = Data(HMAC<SHA256>.authenticationCode(for: Data(canonical.utf8),
                                                           using: SymmetricKey(data: Data(config.secret.utf8))))
        var request = URLRequest(url: signedURL)
        request.httpMethod = method.rawValue
        request.httpBody = body
        if body != nil { request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type") }
        request.setValue("1", forHTTPHeaderField: "res-dec")
        request.setValue(timestamp, forHTTPHeaderField: "t")
        request.setValue(nonce, forHTTPHeaderField: "n")
        request.setValue(signature.base64EncodedString(), forHTTPHeaderField: "s")
        return request
    }

    static func canonicalString(method: HTTPMethod, url: URL, body: Data,
                                timestamp: String, nonce: String, asValue: String) throws -> String {
        guard let components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { throw APIError.invalidRequest }
        let query = try canonicalQuery(components.percentEncodedQuery)
        return [
            "v2", method.rawValue, components.percentEncodedPath.isEmpty ? "/" : components.percentEncodedPath,
            query, body.isEmpty ? "" : Data(SHA256.hash(data: body)).base64EncodedString(),
            timestamp, nonce, asValue
        ].joined(separator: "\n")
    }

    private static func canonicalQuery(_ query: String?) throws -> String {
        guard let query, !query.isEmpty else { return "" }
        var groups: [String: [String]] = [:]
        for item in query.split(separator: "&", omittingEmptySubsequences: false) {
            let pair = item.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            let key = try decodeForm(String(pair.first ?? ""))
            if reservedQueryKeys.contains(key) { continue }
            let value = try decodeForm(pair.count > 1 ? String(pair[1]) : "")
            groups[key, default: []].append(value)
        }
        return groups.keys.sorted(by: lexicalOrder).flatMap { key in
            groups[key, default: []].sorted(by: lexicalOrder).map { "\(encodeForm(key))=\(encodeForm($0))" }
        }.joined(separator: "&")
    }

    nonisolated private static func lexicalOrder(_ lhs: String, _ rhs: String) -> Bool {
        lhs.utf16.lexicographicallyPrecedes(rhs.utf16)
    }

    private static func decodeForm(_ value: String) throws -> String {
        guard let decoded = value.replacingOccurrences(of: "+", with: " ").removingPercentEncoding else {
            throw APIError.invalidRequest
        }
        return decoded
    }

    private static func encodeForm(_ value: String) -> String {
        value.utf8.map { byte in
            switch byte {
            case 65...90, 97...122, 48...57, 45, 95, 46, 42: String(UnicodeScalar(byte))
            case 32: "+"
            default: String(format: "%%%02X", byte)
            }
        }.joined()
    }
}
