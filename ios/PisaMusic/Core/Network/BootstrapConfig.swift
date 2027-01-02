import Foundation

/// 无损保存启动配置中的扩展或未来新增字段，避免新增字段在客户端丢失。
indirect enum BootstrapJSONValue: Codable, Hashable {
    case object([String: BootstrapJSONValue])
    case array([BootstrapJSONValue])
    case string(String)
    case int(Int64)
    case double(Double)
    case bool(Bool)
    case null

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if container.decodeNil() {
            self = .null
        } else if let bool = try? container.decode(Bool.self) {
            self = .bool(bool)
        } else if let int = try? container.decode(Int64.self) {
            self = .int(int)
        } else if let double = try? container.decode(Double.self) {
            self = .double(double)
        } else if let string = try? container.decode(String.self) {
            self = .string(string)
        } else if let array = try? container.decode([BootstrapJSONValue].self) {
            self = .array(array)
        } else if let object = try? container.decode([String: BootstrapJSONValue].self) {
            self = .object(object)
        } else {
            throw DecodingError.dataCorruptedError(in: container, debugDescription: "无法解析启动配置 JSON 值")
        }
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        switch self {
        case .object(let value): try container.encode(value)
        case .array(let value): try container.encode(value)
        case .string(let value): try container.encode(value)
        case .int(let value): try container.encode(value)
        case .double(let value): try container.encode(value)
        case .bool(let value): try container.encode(value)
        case .null: try container.encodeNil()
        }
    }

    var stringValue: String? {
        if case .string(let value) = self { return value }
        return nil
    }

    var intValue: Int64? {
        switch self {
        case .int(let value): return value
        case .double(let value) where value.isFinite: return Int64(value)
        default: return nil
        }
    }

    var doubleValue: Double? {
        switch self {
        case .double(let value): return value
        case .int(let value): return Double(value)
        default: return nil
        }
    }

    var boolValue: Bool? {
        if case .bool(let value) = self { return value }
        return nil
    }

    var objectValue: [String: BootstrapJSONValue]? {
        if case .object(let value) = self { return value }
        return nil
    }

    var arrayValue: [BootstrapJSONValue]? {
        if case .array(let value) = self { return value }
        return nil
    }

    subscript(key: String) -> BootstrapJSONValue? {
        guard case .object(let object) = self else { return nil }
        return object[key]
    }
}

/// 音源请求路由模式，与服务端 `musicSources.apiRouteMode` 对应。
enum MusicApiRouteMode: String, Codable, Hashable {
    case direct
    case proxy
}

private struct BootstrapDynamicCodingKey: CodingKey {
    let stringValue: String
    let intValue: Int?

    init?(stringValue: String) {
        self.stringValue = stringValue
        self.intValue = nil
    }

    init?(intValue: Int) {
        self.stringValue = String(intValue)
        self.intValue = intValue
    }
}

/// `/api/config/v2/bootstrap` 完整启动配置模型。
/// 保留强类型字段以便业务直接读取，同时将顶层所有原始键值对存入 `rawFields`。
struct GatewayBootstrap: Decodable {
    struct MusicService: Decodable, Hashable {
        let enabledSources: [String]?
    }

    struct MusicSources: Decodable, Hashable {
        struct Source: Decodable, Hashable {
            let serviceBaseUrl: String?
            let enabled: Bool?
            let trial: Bool?
            let trialLabel: String?
            let capabilities: [String]?
        }

        struct Quality: Decodable, Hashable {
            let key: String
            let value: String
            let label: String
            let rank: Int
            let downloadable: Bool?
        }

        struct Kuwo: Decodable, Hashable {
            let legacySearch: Bool?
            let musicServiceSearch: Bool?
            let playbackRoute: String?
        }

        let kuwo: Kuwo?
        let sources: [String: Source]?
        let qualities: [String: [Quality]]?
        let apiRouteMode: String?
        let apiRouteRevision: Int64?
    }

    struct BatchDownload: Decodable, Hashable {
        let standardMax: Int?
        let vipLevelMax: [String: Int]?
    }

    struct VipPrivileges: Decodable, Hashable {
        let unrestrictedPlaybackQuality: Bool?
        let bypassPlaybackFallback: Bool?
        let bypassDownloadFallback: Bool?
        let bypassDailyHardLimit: Bool?
        let bypassDeviceQuota: Bool?
    }

    struct UserPermissions: Decodable, Hashable {
        let policyRevision: Int?
        let playEnabled: Bool?
        let downloadEnabled: Bool?
        let modules: [String: Bool]?
        let vipPrivileges: VipPrivileges?
    }

    struct PlaybackQuality: Decodable, Hashable {
        let nonVipQualityCount: Int?
        let lowestQualityRouteEnabled: Bool?
        let wyRealIp: String?
    }

    struct PlaybackSourceFallback: Decodable, Hashable {
        struct Rule: Decodable, Hashable {
            let enabled: Bool?
            let mode: String?
            let sources: [String]?
            let sourcesWithKgLite: [String]?
            let minMatchScore: Double?
            let maxDurationDiffSec: Int?
            let searchLimit: Int?
            let matchCacheTtlSec: Int?
            let negativeCacheTtlSec: Int?
        }

        let schemaVersion: Int?
        let revision: Int?
        let rules: [String: Rule]?
    }

    struct LoggingPolicy: Decodable, Hashable {
        struct LocalStorage: Decodable, Hashable {
            let softLimitMiB: Int?
            let errorRetentionDays: Int?
        }

        struct Upload: Decodable, Hashable {
            let mode: String?
            let intervalMinutes: Int?
            let network: String?
            let requireBatteryNotLow: Bool?
            let batchMaxEvents: Int?
            let batchMaxBytes: Int?
            let dailyMaxEvents: Int?
            let dailyMaxBytes: Int?
        }

        struct Module: Decodable, Hashable {
            let enabled: Bool?
            let captureMinLevel: String?
            let manualUploadEnabled: Bool?
            let autoUploadEnabled: Bool?
            let autoUploadMinLevel: String?
            let trigger: String?
            let localRetentionDays: Int?
            let sampleRate: Double?
            let includeRelatedContext: Bool?
            let detail: String?
        }

        let schemaVersion: Int?
        let revision: Int64?
        let issuedAt: Int64?
        let expiresAt: Int64?
        let enabled: Bool?
        let manualUploadEnabled: Bool?
        let autoUploadEnabled: Bool?
        let localStorage: LocalStorage?
        let upload: Upload?
        let modules: [String: Module]?
    }

    struct ClientRequestCache: Decodable, Hashable {
        let enabled: Bool?
        let pmEnabled: Bool?
        let dailyEnabled: Bool?
        let staleOnError: Bool?
        let epoch: Int?
        let pmDiskMb: Int?
        let cleanupIntervalMin: Int?
        let tierTtlSec: [String: Int64]?
        let ttlSec: [String: Int64]?
        let sourceTtlSec: [String: Int64]?
    }

    struct Updater: Decodable, Hashable {
        let desktop: BootstrapJSONValue?
    }

    let version: String?
    let updatedAt: Int64?
    let endpoints: [String: String]
    let gatewaySign: GatewaySigningConfiguration?
    let musicService: MusicService?
    let musicSources: MusicSources?
    let batchDownload: BatchDownload?
    let downloadProtocolVersion: Int?
    let userPermissions: UserPermissions?
    let playbackQuality: PlaybackQuality?
    let playbackSourceFallback: PlaybackSourceFallback?
    let loggingPolicy: LoggingPolicy?
    let clientRequestCache: ClientRequestCache?
    let updater: Updater?
    let rawFields: [String: BootstrapJSONValue]
    private let permittedOrigins: [URL]

    enum CodingKeys: String, CodingKey {
        case version
        case updatedAt
        case endpoints
        case gatewaySign
        case musicService
        case musicSources
        case batchDownload
        case downloadProtocolVersion
        case userPermissions
        case playbackQuality
        case playbackSourceFallback
        case loggingPolicy
        case clientRequestCache
        case updater
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        version = try? container.decodeIfPresent(String.self, forKey: .version)
        updatedAt = try? container.decodeIfPresent(Int64.self, forKey: .updatedAt)
        endpoints = (try? container.decodeIfPresent([String: String].self, forKey: .endpoints)) ?? [:]
        gatewaySign = try? container.decodeIfPresent(GatewaySigningConfiguration.self, forKey: .gatewaySign)
        musicService = try? container.decodeIfPresent(MusicService.self, forKey: .musicService)
        musicSources = try? container.decodeIfPresent(MusicSources.self, forKey: .musicSources)
        batchDownload = try? container.decodeIfPresent(BatchDownload.self, forKey: .batchDownload)
        downloadProtocolVersion = try? container.decodeIfPresent(Int.self, forKey: .downloadProtocolVersion)
        userPermissions = try? container.decodeIfPresent(UserPermissions.self, forKey: .userPermissions)
        playbackQuality = try? container.decodeIfPresent(PlaybackQuality.self, forKey: .playbackQuality)
        playbackSourceFallback = try? container.decodeIfPresent(PlaybackSourceFallback.self, forKey: .playbackSourceFallback)
        loggingPolicy = try? container.decodeIfPresent(LoggingPolicy.self, forKey: .loggingPolicy)
        clientRequestCache = try? container.decodeIfPresent(ClientRequestCache.self, forKey: .clientRequestCache)
        updater = try? container.decodeIfPresent(Updater.self, forKey: .updater)

        let dynamic = try decoder.container(keyedBy: BootstrapDynamicCodingKey.self)
        var captured: [String: BootstrapJSONValue] = [:]
        for key in dynamic.allKeys {
            if let value = try? dynamic.decode(BootstrapJSONValue.self, forKey: key) {
                captured[key.stringValue] = value
            }
        }
        rawFields = captured

        let configured = Array(endpoints.values) + (musicSources?.sources?.values.compactMap(\.serviceBaseUrl) ?? [])
        permittedOrigins = configured.compactMap(URL.init(string:))
    }

    var apiRouteMode: MusicApiRouteMode {
        musicSources?.apiRouteMode?.lowercased() == "proxy" ? .proxy : .direct
    }

    var apiRouteRevision: Int64 {
        max(0, musicSources?.apiRouteRevision ?? 0)
    }

    func rawValue(forKey key: String) -> BootstrapJSONValue? {
        rawFields[key]
    }

    func endpoint(_ key: String) -> URL? {
        endpoints[key].flatMap(URL.init(string:))
    }

    func sourceBaseURL(_ source: String) -> URL? {
        musicSources?.sources?[source]?.serviceBaseUrl.flatMap(URL.init(string:))
    }

    func supports(source: String, capability: String) -> Bool {
        guard let sources = musicSources?.sources else { return true }
        guard let entry = sources[source], entry.enabled != false else { return false }
        return entry.capabilities?.contains(capability) ?? true
    }

    /// 精确约束 origin 和路径段前缀，避免把签名提供给任意相似域名。
    func permits(_ target: URL, environment: APIEnvironment) -> Bool {
        guard target.user == nil, target.password == nil, target.fragment == nil,
              target.host != nil, target.scheme == "https" || (environment == .debug && target.scheme == "http") else {
            return false
        }
        return permittedOrigins.contains { base in
            guard base.scheme == target.scheme, base.host == target.host, base.port == target.port,
                  base.user == nil, base.password == nil else { return false }
            let prefix = base.path.hasSuffix("/") ? base.path : base.path + "/"
            return target.path == base.path || target.path.hasPrefix(prefix)
        }
    }
}
