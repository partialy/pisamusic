import Foundation
import CryptoKit
import Security

/// 独立构建密钥，仅注入派生主密钥，服务端 Pepper 保留在服务端。
struct SystemSigningMaterial {
    fileprivate let masterKey: SymmetricKey

    init(encoded: String) throws {
        let characters = Array(encoded.utf8)
        guard characters.count == 128 else { throw APIError.signingConfiguration }
        var bytes = [UInt8]()
        for index in stride(from: 0, to: characters.count, by: 2) {
            guard let byte = UInt8(String(decoding: characters[index..<index + 2], as: UTF8.self), radix: 16) else {
                throw APIError.signingConfiguration
            }
            bytes.append(byte)
        }
        masterKey = SymmetricKey(data: Data(zip(bytes.prefix(32), bytes.suffix(32)).map { $0 ^ $1 }))
    }

    static func fromBuild() throws -> Self {
        guard let value = Bundle.main.object(forInfoDictionaryKey: "PisaV2SigningMaterial") as? String else {
            throw APIError.signingConfiguration
        }
        return try Self(encoded: value)
    }
}

/// 与 server/src/crypto/encryptionV2.ts 对齐，签名覆盖方法、路径、查询及加密正文。
enum SystemRequestCrypto {
    static let randomHeader = "x-pm-random"
    static let versionHeader = "x-pm-enc-ver"
    static let platformHeader = "x-pm-enc-platform"
    static let serverTimeHeader = "x-pm-server-time"
    static let version = "2"
    static let platform = "ios"

    static func sign(_ request: inout URLRequest, payload: Data?, material: SystemSigningMaterial, timestamp: Int64) throws {
        guard let url = request.url, let method = request.httpMethod,
              let components = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
            throw APIError.invalidRequest
        }
        let path = components.percentEncodedPath.isEmpty ? "/" : components.percentEncodedPath
        let query = (components.percentEncodedQuery ?? "").split(separator: "&").sorted().joined(separator: "&")
        let random = try randomHex(count: 64)
        let nonce = try randomHex(count: 16)
        let ts = String(timestamp)
        var encrypted = ""
        if let payload {
            let value = try JSONSerialization.jsonObject(with: payload, options: [.fragmentsAllowed])
            let plain = try JSONSerialization.data(withJSONObject: ["ts": timestamp, "nonce": nonce, "p": value])
            let aad = Data("req|\(method)|\(path)|\(ts)|\(nonce)|\(platform)".utf8)
            let box = try AES.GCM.seal(plain, using: aesKey(material, random), authenticating: aad)
            guard let combined = box.combined else { throw APIError.encryption }
            encrypted = combined.base64EncodedString().replacingOccurrences(of: "+", with: "-")
                .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
            request.httpBody = try JSONEncoder().encode(EncryptedEnvelope(isEnc: true, encData: encrypted))
        }
        let bodyHash = hex(SHA256.hash(data: Data(encrypted.utf8)))
        let canonical = [method, path, query, bodyHash, ts, nonce, platform].joined(separator: "\n")
        let signatureKey = SymmetricKey(data: mac("sign|\(random)", key: material.masterKey))
        request.setValue(version, forHTTPHeaderField: versionHeader)
        request.setValue(platform, forHTTPHeaderField: platformHeader)
        request.setValue(random, forHTTPHeaderField: randomHeader)
        request.setValue(ts, forHTTPHeaderField: "x-pm-ts")
        request.setValue(nonce, forHTTPHeaderField: "x-pm-nonce")
        request.setValue(hex(mac(canonical, key: signatureKey)), forHTTPHeaderField: "x-pm-sign")
    }

    static func decrypt(_ ciphertext: String, response: HTTPURLResponse, material: SystemSigningMaterial) throws -> Data {
        guard response.value(forHTTPHeaderField: versionHeader) == version,
              response.value(forHTTPHeaderField: platformHeader) == platform,
              let random = response.value(forHTTPHeaderField: randomHeader), random.utf8.count == 128,
              random.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else {
            throw APIError.encryption
        }
        var base64 = ciphertext.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        base64 += String(repeating: "=", count: (4 - base64.count % 4) % 4)
        guard let combined = Data(base64Encoded: base64), combined.count >= 28 else { throw APIError.encryption }
        return try AES.GCM.open(AES.GCM.SealedBox(combined: combined), using: aesKey(material, random),
                                authenticating: Data("resp|\(random)|\(platform)".utf8))
    }

    private static func aesKey(_ material: SystemSigningMaterial, _ random: String) -> SymmetricKey {
        SymmetricKey(data: mac("enc|\(random)", key: material.masterKey).prefix(16))
    }

    private static func mac(_ text: String, key: SymmetricKey) -> Data {
        Data(HMAC<SHA256>.authenticationCode(for: Data(text.utf8), using: key))
    }

    private static func randomHex(count: Int) throws -> String {
        var bytes = [UInt8](repeating: 0, count: count)
        guard SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) == errSecSuccess else { throw APIError.encryption }
        return hex(bytes)
    }

    private static func hex(_ bytes: some Sequence<UInt8>) -> String {
        bytes.map { String(format: "%02x", $0) }.joined()
    }
}

struct EncryptedEnvelope: Codable {
    let isEnc: Bool
    let encData: String?
}
