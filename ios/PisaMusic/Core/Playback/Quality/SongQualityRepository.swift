import Foundation

struct SongQualityOption: Identifiable, Equatable {
    enum Availability: String { case available, locked, unknown }
    let key: String
    let label: String
    let rank: Int
    var availability: Availability = .unknown
    var bitrate: Int? = nil
    var size: Int64? = nil
    var format: String? = nil
    var id: String { key }

    var detail: String {
        var parts: [String] = []
        if let format, !format.isEmpty { parts.append(format.uppercased()) }
        if let bitrate, bitrate > 0 { parts.append("\(bitrate > 10_000 ? bitrate / 1000 : bitrate) kbps") }
        if let size, size > 0 { parts.append(ByteCountFormatter.string(fromByteCount: size, countStyle: .file)) }
        switch availability {
        case .available: break
        case .locked: parts.append("需播放权益")
        case .unknown: parts.append("可用性待确认")
        }
        return parts.joined(separator: " · ")
    }
}

struct SongQualityCatalog {
    let options: [SongQualityOption]
    var notice: String? = nil
    var canRetry = false
}

protocol SongQualityLoading {
    func qualities(for track: TrackSummary, identity: PlaybackIdentity) async throws -> SongQualityCatalog
}

/// 音质查询只读取元数据及权限，不申请播放/下载链接，也不消耗播放配额。
final class SongQualityRepository: SongQualityLoading {
    private let system: SystemAPIClient
    private let gateway: MusicGatewayClient
    private let device: DeviceIdentityService

    init(system: SystemAPIClient, gateway: MusicGatewayClient, device: DeviceIdentityService) {
        self.system = system
        self.gateway = gateway
        self.device = device
    }

    func qualities(for track: TrackSummary, identity: PlaybackIdentity) async throws -> SongQualityCatalog {
        if let media = track.localMedia {
            let row = SongQualityOption(key: "local:original", label: "原始音质 · " + media.format, rank: 0,
                                        availability: .available, bitrate: media.bitrate, size: media.size, format: media.format)
            return .init(options: [row], notice: media.detail)
        }
        guard let source = track.syncSource.flatMap(MusicSource.init(rawValue:)), let id = track.syncID, !id.isEmpty else {
            return .init(options: [], notice: "当前歌曲没有可切换的在线音质")
        }
        let configuration = try await gateway.configuration()
        guard configuration.musicSources?.sources?[source.rawValue]?.enabled == true,
              configuration.musicSources?.sources?[source.rawValue]?.capabilities?.contains("play") == true else {
            throw PlaybackLinkError.unavailableSource
        }
        let tiers = configuration.musicSources?.qualities?[source.rawValue] ?? []
        let base = unique(tiers.map { SongQualityOption(key: $0.key, label: $0.label, rank: $0.rank) })
        guard !base.isEmpty else { return .init(options: [], notice: "当前音源未配置音质") }
        guard source != .cloud else { return .init(options: base, notice: "云盘歌曲按原始音质播放") }
        guard [.kg, .kgLite, .wy, .qq].contains(source) else {
            return .init(options: base, notice: "此音源提供配置档位，实际可用性以播放服务返回为准")
        }
        do {
            let payload = try await query(track: track, source: source, id: id, identity: identity, config: configuration)
            try Task.checkCancellation()
            guard payload.songId.caseInsensitiveCompare(id) == .orderedSame,
                  payload.source == nil || payload.source == source.rawValue else { throw APIError.invalidResponse }
            let actual = base.compactMap { option -> SongQualityOption? in
                let value = PlaybackQualityRouter.normalizedValue(option.key)
                let entry = payload.qualities.first { item in
                    item.key == option.key || item.value == value || item.quality == value
                }
                guard let entry else {
                    return source == .kgLite ? option : nil
                }
                if entry.state == "missing" || (entry.exists == false && entry.state != "unknown") { return nil }
                if source != .kgLite && entry.exists != true { return nil }
                var row = option
                row.availability = entry.state == "locked" ? .locked : (entry.state == "unknown" ? .unknown : .available)
                row.size = entry.size; row.bitrate = entry.bitrate; row.format = entry.format
                return row
            }
            return .init(options: actual, notice: actual.isEmpty ? "该歌曲暂无可查询的音质档位" : nil)
        } catch is CancellationError { throw CancellationError() }
        catch {
            try Task.checkCancellation()
            return .init(options: base, notice: "歌曲音质查询失败，显示配置档位，可重试查询。", canRetry: true)
        }
    }

    private func query(track: TrackSummary, source: MusicSource, id: String, identity: PlaybackIdentity,
                       config: GatewayBootstrap) async throws -> QualityPayload {
        var parameters = [URLQueryItem(name: source == .kgLite ? "hash" : "id", value: id)]
        if source == .kg || source == .kgLite {
            let extra = track.musicServiceExtra ?? [:]
            for key in ["album_id", "album_audio_id"] {
                if let value = extra[key], value.range(of: "^[0-9]{1,20}$", options: .regularExpression) != nil {
                    parameters.append(.init(name: key, value: value))
                }
            }
        }
        let hasDownload = config.musicSources?.sources?[source.rawValue]?.capabilities?.contains("download") == true
        if source != .kgLite && !hasDownload {
            // 下载能力关闭时，仍可读取自有网关的公共音质元数据。
            guard let base = config.endpoint("msBaseUrl"), var target = URLComponents(url: base.appendingPathComponent("api/v1/\(source.rawValue)/song/quality"), resolvingAgainstBaseURL: false) else { throw APIError.invalidRequest }
            parameters[0].name = source == .kg ? "hash" : (source == .qq && !id.allSatisfy(\.isNumber) ? "mid" : "id")
            target.queryItems = parameters
            guard let url = target.url else { throw APIError.invalidRequest }
            let envelope: QualityGatewayEnvelope = try await gateway.request(.get, url: url, snapshot: config)
            guard envelope.code == 0, envelope.success == true, let data = envelope.data else { throw APIError.invalidResponse }
            return data
        }
        if identity.userID != nil && identity.token == nil { throw APIError.invalidRequest }
        let path = source == .kgLite ? "/api/music/v2/kg-lite/song/qualities" : "/api/music/v2/\(source.rawValue)/song/download-qualities"
        let credentials = try await device.credentials()
        do {
            return try await system.request(.get, path: path, query: parameters,
                credentials: .init(userToken: identity.token, deviceToken: credentials.token, deviceID: credentials.id))
        } catch let error as APIError where error.errorKey == "DEVICE_IDENTITY_INVALID" {
            let refreshed = try await device.credentials(replacing: credentials.token)
            return try await system.request(.get, path: path, query: parameters,
                credentials: .init(userToken: identity.token, deviceToken: refreshed.token, deviceID: refreshed.id))
        }
    }

    private func unique(_ rows: [SongQualityOption]) -> [SongQualityOption] {
        var seen = Set<String>()
        return rows.filter { seen.insert($0.key).inserted }.sorted { $0.rank == $1.rank ? $0.key < $1.key : $0.rank < $1.rank }
    }
}

private struct QualityGatewayEnvelope: Decodable {
    let code: Int
    let success: Bool?
    let data: QualityPayload?
}

private struct QualityPayload: Decodable {
    let songId: String
    let source: String?
    let qualities: [QualityEntry]
}

private struct QualityEntry: Decodable {
    let key: String?
    let value: String?
    let quality: String?
    let state: String?
    let exists: Bool?
    let size: Int64?
    let bitrate: Int?
    let format: String?

    enum CodingKeys: String, CodingKey { case key, value, quality, state, exists, size, sizeBytes, bitrate, extName, extname, format }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = try c.decodeIfPresent(String.self, forKey: .key)
        value = try c.decodeIfPresent(String.self, forKey: .value)
        quality = try c.decodeIfPresent(String.self, forKey: .quality)
        state = try c.decodeIfPresent(String.self, forKey: .state)
        exists = try c.decodeIfPresent(Bool.self, forKey: .exists)
        size = (try? c.decode(Int64.self, forKey: .size)) ?? (try? c.decode(Int64.self, forKey: .sizeBytes))
            ?? (try? c.decode(String.self, forKey: .size)).flatMap(Int64.init)
        bitrate = (try? c.decode(Int.self, forKey: .bitrate)) ?? (try? c.decode(String.self, forKey: .bitrate)).flatMap(Int.init)
        format = (try? c.decode(String.self, forKey: .extName)) ?? (try? c.decode(String.self, forKey: .extname)) ?? (try? c.decode(String.self, forKey: .format))
    }
}
