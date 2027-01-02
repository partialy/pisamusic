import Foundation

nonisolated struct PlaybackIdentity: Equatable, Sendable {
    var userID: String? = nil
    var token: String? = nil
    var generation = 0
}

struct ResolvedPlaybackLink {
    let url: URL
    let qualityKey: String?
    var qualityLabel: String? = nil
}

protocol PlaybackLinkResolving {
    func resolve(track: TrackSummary, quality: AudioQualityOption, identity: PlaybackIdentity) async throws -> ResolvedPlaybackLink
    func resolve(track: TrackSummary, quality: AudioQualityOption, exactQualityKey: String?, identity: PlaybackIdentity) async throws -> ResolvedPlaybackLink
}

extension PlaybackLinkResolving {
    func resolve(track: TrackSummary, quality: AudioQualityOption, exactQualityKey: String?, identity: PlaybackIdentity) async throws -> ResolvedPlaybackLink {
        try await resolve(track: track, quality: quality, identity: identity)
    }
}

enum PlaybackLinkError: LocalizedError {
    case unavailable
    case unavailableSource
    case noLocalFile
    case missingIdentity
    case notPlayable
    case mediaFailed
    case qualityUnavailable
    var errorDescription: String? {
        switch self {
        case .unavailable: "当前音质暂无可播放链接"
        case .unavailableSource: "当前音源尚未启用播放能力"
        case .noLocalFile: "当前设备没有这首本地歌曲的文件"
        case .missingIdentity: "当前歌曲尚未接入播放音源"
        case .notPlayable: "当前歌曲暂不可播放"
        case .mediaFailed: "音频加载失败，请重试"
        case .qualityUnavailable: "当前音质已不可用"
        }
    }
}

private struct MusicLinkRequestBody: Encodable {
    let id: String
    let quality: String?
    let extra: [String: String]?
    let allowFallback: Bool?
    let durationMs: Int64?
}

/// 各入口只传标准曲目与期望音质。统一复用设备身份和自有服务 V2 加密取链，不保存临时播放地址。
final class SystemPlaybackLinkResolver: PlaybackLinkResolving {
    private let system: SystemAPIClient
    private let device: DeviceIdentityService
    private let gateway: MusicGatewayClient
    private let downloadDatabase: DownloadTaskDatabase

    init(system: SystemAPIClient, device: DeviceIdentityService, gateway: MusicGatewayClient, downloadDatabase: DownloadTaskDatabase = .shared) {
        self.system = system; self.device = device; self.gateway = gateway; self.downloadDatabase = downloadDatabase
    }

    func resolve(track: TrackSummary, quality: AudioQualityOption, identity: PlaybackIdentity) async throws -> ResolvedPlaybackLink {
        try await resolve(track: track, quality: quality, exactQualityKey: nil, identity: identity)
    }

    func resolve(track: TrackSummary, quality: AudioQualityOption, exactQualityKey: String?, identity: PlaybackIdentity) async throws -> ResolvedPlaybackLink {
        if let media = track.localMedia {
            guard let url = media.fileURL, FileManager.default.fileExists(atPath: url.path) else { throw PlaybackLinkError.noLocalFile }
            return .init(url: url, qualityKey: "local:original", qualityLabel: media.badge)
        }
        guard let key = track.syncSource, let source = MusicSource(rawValue: key), let id = track.syncID, !id.isEmpty else { throw PlaybackLinkError.missingIdentity }
        if source == .local { throw PlaybackLinkError.noLocalFile }
        guard track.playable != false else { throw PlaybackLinkError.notPlayable }
        if exactQualityKey == nil, let taskID = track.downloadTaskID {
            guard let download = try await downloadDatabase.completedTask(id: taskID, source: key, songID: id,
                                                                          environment: system.environment),
                  let url = download.fileURL,
                  let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size > 0,
                  download.fileSize.map({ $0 == Int64(size) }) ?? true else { throw PlaybackLinkError.noLocalFile }
            return .init(url: url, qualityKey: download.effectiveQualityKey, qualityLabel: "离线 · \(download.effectiveQualityBadge)")
        }
        // 离线优先：未显式指定在线音质时，优先命中已下载并与在线身份关联的本地文件，不消耗播放配额。
        if exactQualityKey == nil,
           let links = try? await downloadDatabase.findLinks(source: source.rawValue, songID: id) {
            for link in links {
                if let url = link.fileURL,
                   let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
                   let size = attrs[.size] as? NSNumber, size.int64Value > 0 {
                    let label = link.qualityLabel.map { "离线 · \($0)" } ?? "离线"
                    return .init(url: url, qualityKey: link.qualityKey ?? "local:downloaded", qualityLabel: label)
                }
            }
        }
        if identity.userID != nil && identity.token == nil {
            throw APIError.server(status: 401, code: 401, key: nil, message: "账号登录已失效，请重新登录", retryAfter: nil)
        }
        let bootstrap = try await gateway.configuration()
        guard bootstrap.supports(source: source.rawValue, capability: "play") else { throw PlaybackLinkError.unavailableSource }
        let tiers = bootstrap.musicSources?.qualities?[source.rawValue] ?? []
        let choices: [PlaybackQualityRouter.Choice]
        if let exactQualityKey {
            guard let entry = tiers.first(where: { $0.key == exactQualityKey }) else { throw PlaybackLinkError.qualityUnavailable }
            choices = [.init(key: entry.key, value: entry.value)]
        } else {
            choices = PlaybackQualityRouter.choices(source: source, requested: quality, catalog: tiers)
        }
        let credentials = try await device.credentials()
        var current = credentials
        for (index, choice) in choices.enumerated() {
            try Task.checkCancellation()
            do {
                return labelled(try await fetch(track: track, id: id, source: source, choice: choice, identity: identity, device: current), tiers: tiers)
            } catch let error as APIError where error.errorKey == "DEVICE_IDENTITY_INVALID" {
                current = try await device.credentials(replacing: current.token)
                return labelled(try await fetch(track: track, id: id, source: source, choice: choice, identity: identity, device: current), tiers: tiers)
            } catch PlaybackLinkError.unavailable where index + 1 < choices.count { continue }
            catch let error as APIError where error.httpStatus == 502 && index + 1 < choices.count { continue }
        }
        throw PlaybackLinkError.unavailable
    }

    private func labelled(_ link: ResolvedPlaybackLink, tiers: [GatewayBootstrap.MusicSources.Quality]) -> ResolvedPlaybackLink {
        var result = link
        result.qualityLabel = tiers.first { $0.key == link.qualityKey }?.label
        return result
    }

    private func fetch(track: TrackSummary, id: String, source: MusicSource, choice: PlaybackQualityRouter.Choice, identity: PlaybackIdentity, device: DeviceCredentials) async throws -> ResolvedPlaybackLink {
        var path = "/api/music/v2/\(source.rawValue)/song/url"
        var query = [URLQueryItem(name: "purpose", value: "play")]
        let method: HTTPMethod = source == .kg || source == .wy ? .get : .post
        var body: MusicLinkRequestBody?
        switch source {
        case .kg:
            query += [.init(name: "hash", value: id), .init(name: "quality", value: choice.value)]
        case .wy:
            let br = choice.key?.hasPrefix("wy-br:") == true
            if !br { path += "/v1" }
            query += [.init(name: "id", value: id), .init(name: br ? "br" : "level", value: choice.value)]
        default:
            let duration = track.duration.isFinite && track.duration > 0 && track.duration < 86_400 ? Int64(track.duration * 1000) : nil
            body = .init(id: id, quality: choice.value, extra: source.playbackFields(track.musicServiceExtra),
                         allowFallback: source == .kgLite ? true : nil, durationMs: source == .kgLite ? duration : nil)
        }
        let (data, response) = try await system.requestRaw(method, path: path, query: query, body: body,
            credentials: .init(userToken: identity.token, deviceToken: device.token, deviceID: device.id))
        let url = try PlaybackLinkResponse.mediaURL(from: data, source: source)
        return .init(url: url, qualityKey: response.value(forHTTPHeaderField: "x-pm-playback-quality") ?? (source == .cloud ? "cloud:default" : nil))
    }
}

/// 优先使用启动配置的音质目录，按既有四档界面选择音源的合法 wire value。
enum PlaybackQualityRouter {
    struct Choice: Equatable { let key: String?; let value: String? }

    static func normalizedValue(_ key: String) -> String {
        let value = key.split(separator: ":").last.map(String.init) ?? key
        guard key.hasPrefix("wy-br:"), let bitrate = Int(value) else { return value }
        switch bitrate {
        case ...128000: return "standard"
        case ...192000: return "higher"
        case ...320000: return "exhigh"
        default: return "lossless"
        }
    }

    static func badge(_ key: String, label: String? = nil) -> String {
        let value = key.split(separator: ":").last.map(String.init) ?? key
        switch value {
        case "128", "128000", "standard", "low": return "标准"
        case "320", "320000", "higher", "high", "exhigh":
            if key == "kg:high" { return label ?? "无损" }
            if key == "kg-lite:high" { return "Hi-Res" }
            return "高品"
        case "flac", "lossless": return "SQ 无损"
        case "hires": return "Hi-Res"
        case "jymaster", "master", "viper_tape": return "母带"
        case "jyeffect", "sky", "spatial", "vivid", "viper_atmos": return "环绕声"
        case "dolby": return "杜比"
        case "viper_clear": return "超清"
        case "viper_hifi": return "HiFi"
        case "multichannel": return "多声道"
        case "acappella": return "纯人声"
        case "super": return "至臻"
        case "preview": return "试听"
        case "default": return "默认"
        default: return label ?? value.uppercased()
        }
    }

    static func choices(source: MusicSource, requested: AudioQualityOption, catalog: [GatewayBootstrap.MusicSources.Quality]) -> [Choice] {
        if source == .cloud { return [.init(key: "cloud:default", value: nil)] }
        let standard: String
        let desired: String
        switch source {
        case .kg, .kgLite:
            standard = "128"
            desired = [.standard: "128", .high: "320", .lossless: "flac", .hiRes: "high"][requested]!
        case .wy:
            standard = "standard"; desired = [.standard: "standard", .high: "exhigh", .lossless: "lossless", .hiRes: "hires"][requested]!
        case .kw:
            standard = "standard"; desired = requested == .standard ? standard : requested == .high ? "exhigh" : "lossless"
        case .qq:
            standard = "standard"; desired = requested == .standard ? standard : requested == .high ? "high" : "lossless"
        case .apple:
            standard = "preview"; desired = standard
        case .migu, .soda:
            standard = "standard"; desired = [.standard: standard, .high: "high", .lossless: "lossless", .hiRes: "hires"][requested]!
        case .qianqian:
            standard = "standard"; desired = requested == .standard ? standard : requested == .high ? "high" : "lossless"
        case .fivesing, .bilibili:
            standard = "standard"; desired = requested == .standard ? standard : "high"
        case .jamendo, .joox, .cloud, .local:
            standard = "standard"; desired = standard
        }
        let prefix = source == .wy ? "wy-level" : source.rawValue
        func choice(_ value: String) -> Choice? {
            let key = "\(prefix):\(value)"
            if let tier = catalog.first(where: { $0.key == key }) { return .init(key: tier.key, value: tier.value) }
            return catalog.isEmpty ? .init(key: key, value: value) : nil
        }
        let lowest = choice(standard) ?? catalog.sorted(by: { $0.rank < $1.rank }).first.map { .init(key: $0.key, value: $0.value) }
        let selected = choice(desired) ?? lowest
        guard let selected else { return [] }
        // 概念版单次请求由服务端在同一次播放配额事务中处理降档。
        if source == .kgLite || selected == lowest { return [selected] }
        return [selected] + (lowest.map { [$0] } ?? [])
    }
}

/// 仅解析服务器约定的音源响应字段，不搜索任意 JSON 中的 URL。
enum PlaybackLinkResponse {
    static func mediaURL(from data: Data, source: MusicSource) throws -> URL {
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw APIError.invalidResponse }
        func first(_ value: Any?) -> String? {
            if let value = value as? String, !value.isEmpty { return value }
            return (value as? [String])?.first(where: { !$0.isEmpty })
        }
        func number(_ value: Any?) -> Int? { (value as? NSNumber)?.intValue ?? (value as? String).flatMap(Int.init) }
        func blocked(_ object: [String: Any]) -> Bool {
            let fail = object["fail_process"].map(String.init(describing:)) ?? ""
            return fail.lowercased().contains("buy") || (number(object["error_code"]) ?? 0) != 0 || (number(object["errcode"]) ?? 0) != 0
        }
        let value: String?
        switch source {
        case .kg, .kgLite:
            let nested = root["data"] as? [String: Any] ?? [:]
            guard !blocked(root), !blocked(nested) else { throw PlaybackLinkError.unavailable }
            if source == .kgLite {
                guard number(root["status"]) == 1, number(nested["priv_status"] ?? root["priv_status"]) == 1 else { throw PlaybackLinkError.unavailable }
            }
            value = first(nested["url"]) ?? first(nested["backupUrl"]) ?? first(root["url"]) ?? first(root["backupUrl"])
        case .wy:
            guard number(root["code"]) == 200 else { throw PlaybackLinkError.unavailable }
            value = (root["data"] as? [[String: Any]])?.compactMap { first($0["url"]) }.first
        case .cloud: value = first(root["url"])
        default:
            guard (root["success"] as? Bool) != false, root["code"] == nil || [0, 200].contains(number(root["code"]) ?? -1) else { throw PlaybackLinkError.unavailable }
            value = first(root["data"])
        }
        guard let value, let url = URL(string: value.trimmingCharacters(in: .whitespacesAndNewlines)),
              ["http", "https"].contains(url.scheme ?? ""), url.host != nil, url.user == nil, url.password == nil, url.fragment == nil else { throw PlaybackLinkError.unavailable }
        return url
    }
}
