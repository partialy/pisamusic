import Foundation
import CryptoKit
#if canImport(UIKit)
import UIKit
#endif

struct DeviceMetadata {
    let model: String
    let systemVersion: String
    let sdkVersion: Int
    let appVersion: String
    let appVersionCode: Int
    let vendorIdentifier: String?
    let deviceName: String
    let bundleIdentifier: String

    #if canImport(UIKit)
    static func current() -> Self {
        var info = utsname()
        uname(&info)
        let hardware = withUnsafeBytes(of: &info.machine) { bytes in
            String(decoding: bytes.prefix { $0 != 0 }, as: UTF8.self)
        }
        let device = UIDevice.current
        let bundle = Bundle.main
        return Self(
            model: hardware.isEmpty ? device.model : hardware,
            systemVersion: device.systemVersion,
            sdkVersion: ProcessInfo.processInfo.operatingSystemVersion.majorVersion,
            appVersion: bundle.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0",
            appVersionCode: Int(bundle.infoDictionary?["CFBundleVersion"] as? String ?? "") ?? 1,
            vendorIdentifier: device.identifierForVendor?.uuidString.lowercased(),
            deviceName: device.model,
            bundleIdentifier: bundle.bundleIdentifier ?? "cn.partialy.PisaMusic"
        )
    }
    #endif
}

/// 安装身份与 P-256 私钥在同一条受系统保护的 Keychain 记录中保存。
struct DeviceInstallation: Codable {
    let installationID: String
    let fingerprintIdentifier: String
    let privateKey: Data

    init(vendorIdentifier: String?) {
        installationID = UUID().uuidString.lowercased()
        fingerprintIdentifier = "ios-" + (vendorIdentifier ?? installationID)
        privateKey = P256.Signing.PrivateKey().rawRepresentation
    }

    func publicKey() throws -> String {
        try P256.Signing.PrivateKey(rawRepresentation: privateKey).publicKey.derRepresentation.base64EncodedString()
    }

    func sign(challenge: String) throws -> String {
        let key = try P256.Signing.PrivateKey(rawRepresentation: privateKey)
        return try key.signature(for: Data(("pisa-device-proof-v1\n" + challenge).utf8))
            .derRepresentation.base64EncodedString()
    }
}

struct DeviceCredentials: Codable {
    let id: String
    let token: String
    let instanceID: String?
    let obtainedAt: Date

    var isFresh: Bool {
        Date().timeIntervalSince(obtainedAt) >= 0 &&
            Date().timeIntervalSince(obtainedAt) < 25 * 24 * 60 * 60 &&
            !id.isEmpty && !token.isEmpty
    }

    var requestCredentials: APIRequestCredentials {
        .init(deviceToken: token, deviceID: id)
    }
}

private struct DeviceReportRequest: Encodable {
    let deviceName: String
    let brand = "Apple"
    let model: String
    let osVersion: String
    let sdkVersion: Int
    let appVersion: String
    let appVersionCode: Int
    // 现有设备 API 的兼容字段使用稳定的 iOS 安装/供应商标识。
    let androidId: String
    let installationId: String
    let identityPublicKey: String
    var identityChallenge: String?
    var identitySignature: String?
    let timezone = TimeZone.current.identifier
    let locale = Locale.current.identifier
    let extras: [String: String]
}

private struct DeviceReportResponse: Decodable {
    let id: String
    let messageToken: String?
    let locked: Bool
    let lockEndTime: Int64?
    let identityChallenge: String?
    let instanceId: String?

    var isLocked: Bool {
        locked && (lockEndTime.map { $0 > Int64(Date().timeIntervalSince1970 * 1000) } ?? true)
    }
}

/// 单飞刷新设备凭据。服务端挑战必须完成验签后才接受返回的实例凭据。
final class DeviceIdentityService {
    private let api: SystemAPIClient
    private let metadata: DeviceMetadata
    private let vault: CredentialVault
    private var cached: DeviceCredentials?
    private var inFlight: Task<DeviceCredentials, Error>?

    init(api: SystemAPIClient, metadata: DeviceMetadata, vault: CredentialVault) {
        self.api = api
        self.metadata = metadata
        self.vault = vault
    }

    func credentials(replacing invalidToken: String? = nil) async throws -> DeviceCredentials {
        if cached == nil { cached = try vault.load(DeviceCredentials.self, for: "device-credentials-v1") }
        if let cached, cached.isFresh, invalidToken != cached.token { return cached }
        if let inFlight { return try await inFlight.value }
        let task = Task { try await refresh() }
        inFlight = task
        defer { inFlight = nil }
        return try await task.value
    }

    private func refresh() async throws -> DeviceCredentials {
        let installation: DeviceInstallation
        if let stored = try vault.load(DeviceInstallation.self, for: "device-installation-v1") {
            installation = stored
        } else {
            installation = DeviceInstallation(vendorIdentifier: metadata.vendorIdentifier)
            try vault.save(installation, for: "device-installation-v1")
        }
        let credentials = try await report(installation: installation)
        try vault.save(credentials, for: "device-credentials-v1")
        cached = credentials
        return credentials
    }

    /// 单独封装两阶段协议，便于启动配置和后续设备身份刷新复用。
    func report(installation: DeviceInstallation, userToken: String? = nil) async throws -> DeviceCredentials {
        var body = DeviceReportRequest(
            deviceName: metadata.deviceName, model: metadata.model,
            osVersion: metadata.systemVersion, sdkVersion: metadata.sdkVersion,
            appVersion: metadata.appVersion, appVersionCode: metadata.appVersionCode,
            androidId: installation.fingerprintIdentifier, installationId: installation.installationID,
            identityPublicKey: try installation.publicKey(),
            extras: ["platform": "ios", "bundleIdentifier": metadata.bundleIdentifier, "environment": api.environment.rawValue]
        )
        let auth = APIRequestCredentials(userToken: userToken)
        var result: DeviceReportResponse = try await api.request(.post, path: "/api/device/report", body: body, credentials: auth)
        if result.isLocked {
            throw APIError.server(status: 403, code: 403, key: "DEVICE_LOCKED", message: "当前设备不可用", retryAfter: nil)
        }
        if let challenge = result.identityChallenge, !challenge.isEmpty {
            body.identityChallenge = challenge
            body.identitySignature = try installation.sign(challenge: challenge)
            result = try await api.request(.post, path: "/api/device/report", body: body, credentials: auth)
            guard result.identityChallenge == nil, let instance = result.instanceId, !instance.isEmpty else {
                throw APIError.invalidResponse
            }
        }
        if result.isLocked {
            throw APIError.server(status: 403, code: 403, key: "DEVICE_LOCKED", message: "当前设备不可用", retryAfter: nil)
        }
        guard let token = result.messageToken, !token.isEmpty, !result.id.isEmpty,
              let instance = result.instanceId, !instance.isEmpty else {
            throw APIError.invalidResponse
        }
        return DeviceCredentials(id: result.id, token: token, instanceID: instance, obtainedAt: .now)
    }
}
