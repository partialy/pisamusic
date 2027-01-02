import Foundation
import CommonCrypto
import CryptoKit
import Security

/// KG（标准版 1005/20489）与 KL（概念版 3116/11440）官方直连协议配置隔离。
nonisolated enum KGProtocolProfile: Sendable {
    case kg
    case kl

    var appID: String {
        switch self {
        case .kg: "1005"
        case .kl: "3116"
        }
    }

    var clientVer: String {
        switch self {
        case .kg: "20489"
        case .kl: "11440"
        }
    }

    var androidSalt: String {
        switch self {
        case .kg: "OIlwieks28dk2k092lksi2UIkp"
        case .kl: "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        }
    }

    var srcAppID: String { "2919" }
    var sourceKey: String { isLite ? "kg-lite" : "kg" }
    var isLite: Bool { self == .kl }

    var rsaPublicKeySPKIBase64: String {
        switch self {
        case .kg:
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB"
        case .kl:
            "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
        }
    }

    static let liteT1Key = "5e4ef500e9597fe004bd09a46d8add98"
    static let liteT1IV = "04bd09a46d8add98"
    static let liteT2Key = "fd14b35e3f81af3817a20ae7adae7020"
    static let liteT2IV = "17a20ae7adae7020"
}

/// 酷狗 / 网易云 / QQ 官方直连协议共享加密、编码与零正则校验原语。
/// 与 Android `NativeMusicCrypto` / `KgProtocolSigner` / `QqNativeCrypto` 字节级对齐，不内置任何账号凭据。
nonisolated enum NativeMusicCrypto {
    static let kgAppID = KGProtocolProfile.kg.appID
    static let kgClientVer = KGProtocolProfile.kg.clientVer
    static let kgAndroidSalt = KGProtocolProfile.kg.androidSalt
    static let kgWebSalt = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"

    private static let wyRSAPublicKeySPKIBase64 = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB"
    private static let wyWeapiAESKey = Data("0CoJUm6Qyw8W8jud".utf8)
    private static let wyWeapiIV = Data("0102030405060708".utf8)
    private static let wyEapiAESKey = Data("e82ckenh8dichen8".utf8)
    private static let defaultAlphabet = Array("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".utf8)
    private static let hexLowerTable = Array("0123456789abcdef".utf8)
    private static let hexUpperTable = Array("0123456789ABCDEF".utf8)

    private nonisolated(unsafe) static let wyRSAPublicKey: SecKey? = makeRSAPublicKey(spkiBase64: wyRSAPublicKeySPKIBase64)

    static func makeRSAPublicKey(spkiBase64: String) -> SecKey? {
        guard let spki = Data(base64Encoded: spkiBase64), spki.count > 22 else { return nil }
        // 去掉 22 字节 SubjectPublicKeyInfo 头，提取 140 字节 PKCS#1 RSAPublicKey DER。
        let pkcs1 = Data(spki.dropFirst(22))
        let attributes: [CFString: Any] = [
            kSecAttrKeyType: kSecAttrKeyTypeRSA,
            kSecAttrKeyClass: kSecAttrKeyClassPublic,
            kSecAttrKeySizeInBits: 1024,
        ]
        var error: Unmanaged<CFError>?
        let key = SecKeyCreateWithData(pkcs1 as CFData, attributes as CFDictionary, &error)
        if key == nil {
            _ = error?.takeRetainedValue()
        }
        return key
    }

    static func rsaEncryptPKCS1(_ data: Data, key: SecKey) throws -> Data {
        var error: Unmanaged<CFError>?
        guard let encrypted = SecKeyCreateEncryptedData(key, .rsaEncryptionPKCS1, data as CFData, &error) as Data? else {
            _ = error?.takeRetainedValue()
            throw APIError.encryption
        }
        return encrypted
    }

    static func aes128CBC(_ data: Data, key: Data, iv: Data) throws -> Data {
        try aes128(data, key: key, iv: iv)
    }

    /// 通用 AES-128/256-CBC（PKCS7），供酷狗短信 params/secu_params/t1/t2 与 V3 设备注册加解密复用。
    static func aesCBC(_ data: Data, key: Data, iv: Data, decrypt: Bool = false) throws -> Data {
        guard key.count == kCCKeySizeAES128 || key.count == kCCKeySizeAES256,
              iv.count == kCCBlockSizeAES128 else { throw APIError.encryption }
        let operation = CCOperation(decrypt ? kCCDecrypt : kCCEncrypt)
        let options = CCOptions(kCCOptionPKCS7Padding)
        let bufferSize = data.count + kCCBlockSizeAES128
        var buffer = Data(count: bufferSize)
        var outLength = 0
        let status = buffer.withUnsafeMutableBytes { outBytes in
            data.withUnsafeBytes { inBytes in
                key.withUnsafeBytes { keyBytes in
                    iv.withUnsafeBytes { ivBytes in
                        CCCrypt(
                            operation,
                            CCAlgorithm(kCCAlgorithmAES),
                            options,
                            keyBytes.baseAddress, key.count,
                            ivBytes.baseAddress,
                            inBytes.baseAddress, data.count,
                            outBytes.baseAddress, bufferSize,
                            &outLength
                        )
                    }
                }
            }
        }
        guard status == kCCSuccess else { throw APIError.encryption }
        buffer.removeSubrange(outLength..<buffer.count)
        return buffer
    }

    /// 128 字节右补 0x00 的 RSA NoPadding 加密（与 Android `KgProtocolCrypto.rsaEncryptNoPadding` 一致）。
    static func rsaEncryptNoPaddingRightZero(_ data: Data, key: SecKey) throws -> Data {
        guard data.count <= 128 else { throw APIError.encryption }
        var block = [UInt8](repeating: 0, count: 128)
        block.replaceSubrange(0..<data.count, with: data)
        var error: Unmanaged<CFError>?
        guard let encrypted = SecKeyCreateEncryptedData(
            key,
            .rsaEncryptionRaw,
            Data(block) as CFData,
            &error
        ) as Data? else {
            _ = error?.takeRetainedValue()
            throw APIError.encryption
        }
        return encrypted
    }

    static func hexDecode(_ hex: String) -> Data? {
        let trimmed = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.count.isMultiple(of: 2) else { return nil }
        var bytes: [UInt8] = []
        bytes.reserveCapacity(trimmed.count / 2)
        let utf8 = Array(trimmed.utf8)
        func nibble(_ byte: UInt8) -> UInt8? {
            switch byte {
            case 48...57: byte - 48
            case 65...70: byte - 55
            case 97...102: byte - 87
            default: nil
            }
        }
        for i in stride(from: 0, to: utf8.count, by: 2) {
            guard let hi = nibble(utf8[i]), let lo = nibble(utf8[i + 1]) else { return nil }
            bytes.append((hi << 4) | lo)
        }
        return Data(bytes)
    }

    static func md5Hex(_ string: String) -> String {
        md5Hex(Data(string.utf8))
    }

    static func md5Hex(_ data: Data) -> String {
        hexLower(Insecure.MD5.hash(data: data))
    }

    /// 精确等价于 Java `BigInteger(md5(guid), 16).toString()`。
    static func kgMid(guid: String) -> String {
        let digest = Insecure.MD5.hash(data: Data(guid.utf8))
        var decimalDigits: [UInt8] = [0]
        decimalDigits.reserveCapacity(40)
        for byte in digest {
            var carry = Int(byte)
            for index in decimalDigits.indices {
                let value = Int(decimalDigits[index]) * 256 + carry
                decimalDigits[index] = UInt8(value % 10)
                carry = value / 10
            }
            while carry > 0 {
                decimalDigits.append(UInt8(carry % 10))
                carry /= 10
            }
        }
        var ascii = [UInt8]()
        ascii.reserveCapacity(decimalDigits.count)
        for digit in decimalDigits.reversed() {
            ascii.append(digit &+ 48)
        }
        return String(decoding: ascii, as: UTF8.self)
    }

    static func kgSignAndroid(params: [String: String], body: Data = Data(), profile: KGProtocolProfile = .kg) -> String {
        kgSign(params: params, body: body, salt: profile.androidSalt)
    }

    static func kgSignWeb(params: [String: String], body: Data = Data()) -> String {
        kgSign(params: params, body: body, salt: kgWebSalt)
    }

    private static func kgSign(params: [String: String], body: Data, salt: String) -> String {
        let sortedKeys = params.keys
            .filter { $0 != "signature" }
            .sorted { $0.utf16.lexicographicallyPrecedes($1.utf16) }
        var canonical = String()
        canonical.reserveCapacity(sortedKeys.count * 24)
        for key in sortedKeys {
            canonical.append(key)
            canonical.append("=")
            canonical.append(params[key] ?? "")
        }
        let saltData = Data(salt.utf8)
        var hasher = Insecure.MD5()
        hasher.update(data: saltData)
        hasher.update(data: Data(canonical.utf8))
        hasher.update(data: body)
        hasher.update(data: saltData)
        return hexLower(hasher.finalize())
    }

    static func kgParamsKey(_ value: String, profile: KGProtocolProfile = .kg) -> String {
        md5Hex("\(profile.appID)\(profile.androidSalt)\(profile.clientVer)\(value)")
    }

    static func randomString(length: Int, alphabet: String? = nil) throws -> String {
        guard length > 0 else { return "" }
        let pool = alphabet.map { Array($0.utf8) } ?? defaultAlphabet
        guard !pool.isEmpty else { throw APIError.encryption }
        var bytes = [UInt8](repeating: 0, count: length)
        guard SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes) == errSecSuccess else {
            throw APIError.encryption
        }
        return String(decoding: bytes.map { pool[Int($0) % pool.count] }, as: UTF8.self)
    }

    static func wyWeapi(json: String) throws -> [String: String] {
        let secretKey = try randomString(length: 16)
        return try wyWeapi(json: json, secretKey: secretKey)
    }

    static func wyWeapi(json: String, secretKey: String) throws -> [String: String] {
        let keyBytes = Array(secretKey.utf8)
        guard keyBytes.count == 16 else { throw APIError.encryption }
        let first = try aes128(Data(json.utf8), key: wyWeapiAESKey, iv: wyWeapiIV).base64EncodedString()
        let params = try aes128(Data(first.utf8), key: Data(keyBytes), iv: wyWeapiIV).base64EncodedString()

        var block = [UInt8](repeating: 0, count: 128)
        let reversedKey = Array(keyBytes.reversed())
        block.replaceSubrange(112..<128, with: reversedKey)

        guard let rsaKey = wyRSAPublicKey else { throw APIError.encryption }
        var error: Unmanaged<CFError>?
        guard let encrypted = SecKeyCreateEncryptedData(
            rsaKey,
            .rsaEncryptionRaw,
            Data(block) as CFData,
            &error
        ) as Data? else {
            _ = error?.takeRetainedValue()
            throw APIError.encryption
        }
        return [
            "params": params,
            "encSecKey": hexLower(encrypted),
        ]
    }

    static func wyEapi(uri: String, json: String) throws -> [String: String] {
        let digest = md5Hex("nobody\(uri)use\(json)md5forencrypt")
        let plain = "\(uri)-36cd479b6b5-\(json)-36cd479b6b5-\(digest)"
        let encrypted = try aes128(Data(plain.utf8), key: wyEapiAESKey, iv: nil)
        return ["params": hexUpper(encrypted)]
    }

    static func compactJSONData(_ object: Any) throws -> Data {
        try JSONSerialization.data(withJSONObject: object, options: [.withoutEscapingSlashes])
    }

    static func compactJSONString(_ object: Any) throws -> String {
        let data = try compactJSONData(object)
        guard let text = String(data: data, encoding: .utf8) else { throw APIError.encryption }
        return text
    }

    /// 严格按 RFC 3986 unreserved 查表百分号编码，单次字节分配，兼容 form 表单与 Cookie。
    static func percentEncodeRFC3986(_ value: String) -> String {
        var bytes: [UInt8] = []
        bytes.reserveCapacity(value.utf8.count)
        for byte in value.utf8 {
            switch byte {
            case 48...57, 65...90, 97...122, 45, 46, 95, 126:
                bytes.append(byte)
            default:
                bytes.append(37) // '%'
                bytes.append(hexUpperTable[Int(byte >> 4)])
                bytes.append(hexUpperTable[Int(byte & 0x0F)])
            }
        }
        return String(decoding: bytes, as: UTF8.self)
    }

    static func formEncoded(_ fields: [String: String]) -> Data {
        let encoded = fields
            .sorted { $0.key < $1.key }
            .map { "\(percentEncodeRFC3986($0.key))=\(percentEncodeRFC3986($0.value))" }
            .joined(separator: "&")
        return Data(encoded.utf8)
    }

    // MARK: - 零正则 ASCII 校验

    static func isHex32(_ value: String, lowercaseOnly: Bool = false) -> Bool {
        isHex(value, length: 32, lowercaseOnly: lowercaseOnly)
    }

    static func isHex(_ value: String, length: Int, lowercaseOnly: Bool = false) -> Bool {
        let utf8 = value.utf8
        guard utf8.count == length else { return false }
        for byte in utf8 {
            let isDigit = (48...57).contains(byte)
            let isLower = (97...102).contains(byte)
            let isUpper = !lowercaseOnly && (65...70).contains(byte)
            if !(isDigit || isLower || isUpper) { return false }
        }
        return true
    }

    static func isASCIIUnsignedInt(_ value: String) -> Bool {
        let utf8 = value.utf8
        guard !utf8.isEmpty else { return false }
        return utf8.allSatisfy { (48...57).contains($0) }
    }

    static func isValidKGCollectionID(_ value: String) -> Bool {
        let utf8 = value.utf8
        guard !utf8.isEmpty, utf8.count <= 191 else { return false }
        for byte in utf8 {
            switch byte {
            case 48...57, 65...90, 97...122, 95, 58, 46, 124, 45:
                continue
            default:
                return false
            }
        }
        return true
    }

    // MARK: - 内部加密与 Hex 查表

    private static func aes128(_ data: Data, key: Data, iv: Data?) throws -> Data {
        guard key.count == kCCKeySizeAES128 else { throw APIError.encryption }
        if let iv, iv.count != kCCBlockSizeAES128 { throw APIError.encryption }
        let options = CCOptions(kCCOptionPKCS7Padding | (iv == nil ? kCCOptionECBMode : 0))
        let bufferSize = data.count + kCCBlockSizeAES128
        var buffer = Data(count: bufferSize)
        var outLength = 0
        let status = buffer.withUnsafeMutableBytes { outBytes in
            data.withUnsafeBytes { inBytes in
                key.withUnsafeBytes { keyBytes in
                    if let iv {
                        return iv.withUnsafeBytes { ivBytes in
                            CCCrypt(
                                CCOperation(kCCEncrypt),
                                CCAlgorithm(kCCAlgorithmAES),
                                options,
                                keyBytes.baseAddress, key.count,
                                ivBytes.baseAddress,
                                inBytes.baseAddress, data.count,
                                outBytes.baseAddress, bufferSize,
                                &outLength
                            )
                        }
                    }
                    return CCCrypt(
                        CCOperation(kCCEncrypt),
                        CCAlgorithm(kCCAlgorithmAES),
                        options,
                        keyBytes.baseAddress, key.count,
                        nil,
                        inBytes.baseAddress, data.count,
                        outBytes.baseAddress, bufferSize,
                        &outLength
                    )
                }
            }
        }
        guard status == kCCSuccess else { throw APIError.encryption }
        buffer.removeSubrange(outLength..<buffer.count)
        return buffer
    }

    static func hexLower<Bytes: Sequence>(_ bytes: Bytes, capacityHint: Int = 32) -> String where Bytes.Element == UInt8 {
        encodeHex(bytes, table: hexLowerTable, capacityHint: capacityHint)
    }

    static func hexUpper<Bytes: Sequence>(_ bytes: Bytes, capacityHint: Int = 64) -> String where Bytes.Element == UInt8 {
        encodeHex(bytes, table: hexUpperTable, capacityHint: capacityHint)
    }

    private static func encodeHex<Bytes: Sequence>(_ bytes: Bytes, table: [UInt8], capacityHint: Int) -> String where Bytes.Element == UInt8 {
        var out: [UInt8] = []
        out.reserveCapacity(capacityHint)
        for byte in bytes {
            out.append(table[Int(byte >> 4)])
            out.append(table[Int(byte & 0x0F)])
        }
        return String(decoding: out, as: UTF8.self)
    }
}
