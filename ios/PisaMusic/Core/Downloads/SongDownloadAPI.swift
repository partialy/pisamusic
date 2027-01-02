import Foundation

private struct SongDownloadEnvelope<Value: Decodable>: Decodable {
    let code: Int
    let msg: String?
    let success: Bool?
    let errorKey: String?
    let data: Value?
}

/// 歌曲下载 V2/V3 预检、配额查询与扣次取链客户端。
final class SongDownloadAPI {
    private let system: SystemAPIClient
    private let device: DeviceIdentityService

    init(system: SystemAPIClient, device: DeviceIdentityService) {
        self.system = system
        self.device = device
    }

    func quota(identity: PlaybackIdentity) async throws -> SongDownloadQuotaSnapshot {
        try validateAccountToken(identity)
        var credentials = try await device.credentials()
        do {
            return try await system.request(
                .get,
                path: "/api/song-downloads/quota",
                credentials: .init(userToken: identity.token, deviceToken: credentials.token, deviceID: credentials.id)
            )
        } catch let error as APIError where error.errorKey == "DEVICE_IDENTITY_INVALID" {
            credentials = try await device.credentials(replacing: credentials.token)
            return try await system.request(
                .get,
                path: "/api/song-downloads/quota",
                credentials: .init(userToken: identity.token, deviceToken: credentials.token, deviceID: credentials.id)
            )
        }
    }

    func prepare(
        batchID: String,
        items: [SongDownloadPrepareItem],
        protocolVersion: Int,
        identity: PlaybackIdentity
    ) async throws -> SongDownloadPrepareResponse {
        guard !items.isEmpty else { throw APIError.invalidRequest }
        try validateAccountToken(identity)
        let version = protocolVersion >= 3 ? 3 : 2
        let path = version == 3 ? "/api/song-downloads/v3/prepare" : "/api/song-downloads/v2/prepare"
        // 服务端校验 platform 必须与设备令牌 kind 一致（当前设备上报签发为 android）。
        let body = SongDownloadPrepareRequest(
            clientBatchId: batchID,
            platform: "android",
            supportsKgLiteFallback: version == 3 ? true : nil,
            items: items
        )
        var credentials = try await device.credentials()
        do {
            return try await sendPrepare(path: path, body: body, identity: identity, credentials: credentials)
        } catch let error as APIError where error.errorKey == "DEVICE_IDENTITY_INVALID" {
            credentials = try await device.credentials(replacing: credentials.token)
            return try await sendPrepare(path: path, body: body, identity: identity, credentials: credentials)
        }
    }

    func resolveLink(
        task: DownloadTaskRecord,
        identity: PlaybackIdentity
    ) async throws -> SongDownloadResolvedLink {
        guard let batchID = task.batchID, !batchID.isEmpty else {
            throw APIError.invalidRequest
        }
        try validateAccountToken(identity)
        var credentials = try await device.credentials()
        do {
            return try await sendResolveLink(task: task, batchID: batchID, identity: identity, credentials: credentials)
        } catch let error as APIError where error.errorKey == "DEVICE_IDENTITY_INVALID" {
            credentials = try await device.credentials(replacing: credentials.token)
            return try await sendResolveLink(task: task, batchID: batchID, identity: identity, credentials: credentials)
        }
    }

    private func validateAccountToken(_ identity: PlaybackIdentity) throws {
        if identity.userID != nil && identity.token == nil {
            throw APIError.server(status: 401, code: 401, key: nil, message: "账号登录已失效，请重新登录", retryAfter: nil)
        }
    }

    private func sendPrepare(
        path: String,
        body: SongDownloadPrepareRequest,
        identity: PlaybackIdentity,
        credentials: DeviceCredentials
    ) async throws -> SongDownloadPrepareResponse {
        let (data, response) = try await system.requestRawWithStatus(
            .post,
            path: path,
            body: body,
            credentials: .init(userToken: identity.token, deviceToken: credentials.token, deviceID: credentials.id)
        )
        if (200...299).contains(response.statusCode) {
            let envelope = try JSONDecoder().decode(SongDownloadEnvelope<SongDownloadPrepareResponse>.self, from: data)
            guard envelope.code == 0, envelope.success != false, let payload = envelope.data else {
                throw system.apiError(from: data, response: response)
            }
            return payload
        }
        throw mapDownloadFailure(data: data, response: response, fallbackPermission: "当前账号暂无下载权限")
    }

    private func sendResolveLink(
        task: DownloadTaskRecord,
        batchID: String,
        identity: PlaybackIdentity,
        credentials: DeviceCredentials
    ) async throws -> SongDownloadResolvedLink {
        let reqBody = SongDownloadLinkRequest(clientBatchId: batchID, taskId: task.id)
        let reqCredentials = APIRequestCredentials(
            userToken: identity.token,
            deviceToken: credentials.token,
            deviceID: credentials.id
        )
        if task.protocolVersion >= 3 {
            let (data, response) = try await system.requestRawWithStatus(
                .post,
                path: "/api/song-downloads/v3/link",
                body: reqBody,
                credentials: reqCredentials
            )
            if response.statusCode == 404 { throw SongDownloadError.batchUnavailable }
            guard (200...299).contains(response.statusCode) else {
                throw mapDownloadFailure(data: data, response: response, fallbackPermission: "当前账号暂无下载权限")
            }
            let envelope = try JSONDecoder().decode(SongDownloadEnvelope<SongDownloadV3LinkData>.self, from: data)
            guard envelope.code == 0, envelope.success != false, let payload = envelope.data,
                  let url = validateMediaURL(payload.url) else {
                throw SongDownloadError.invalidPayload
            }
            return SongDownloadResolvedLink(
                url: url,
                actualSource: payload.actualSource,
                actualSongID: payload.actualSongId,
                actualQualityKey: payload.actualQualityKey,
                resourceIdentity: payload.resourceIdentity,
                fileExtension: payload.extension,
                downgraded: payload.downgraded == true
            )
        }

        // V2 下载取链：保留音源原始响应并读取 x-pm-download-quality 响应头
        guard let source = MusicSource(rawValue: task.source) else { throw APIError.invalidRequest }
        let (data, response) = try await system.requestRawWithStatus(
            .post,
            path: "/api/music/v2/\(source.rawValue)/song/url",
            query: [.init(name: "purpose", value: "download")],
            body: reqBody,
            credentials: reqCredentials
        )
        if response.statusCode == 404 { throw SongDownloadError.batchUnavailable }
        guard (200...299).contains(response.statusCode) else {
            throw mapDownloadFailure(data: data, response: response, fallbackPermission: "当前账号暂无下载权限")
        }
        let url: URL
        do {
            url = try PlaybackLinkResponse.mediaURL(from: data, source: source)
        } catch PlaybackLinkError.unavailable {
            throw SongDownloadError.unavailable("所选及可用较低音质均无资源")
        }
        let actualQuality = response.value(forHTTPHeaderField: "x-pm-download-quality")?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedQuality = (actualQuality?.isEmpty == false ? actualQuality : nil) ?? task.effectiveQualityKey
        return SongDownloadResolvedLink(
            url: url,
            actualSource: task.source,
            actualSongID: task.songID,
            actualQualityKey: resolvedQuality,
            resourceIdentity: nil,
            fileExtension: nil,
            downgraded: resolvedQuality != task.qualityKey
        )
    }

    private func mapDownloadFailure(data: Data, response: HTTPURLResponse, fallbackPermission: String) -> Error {
        let error = system.apiError(from: data, response: response)
        switch response.statusCode {
        case 401:
            return error
        case 403:
            if error.errorKey == "DEVICE_INSTANCE_REVIEW_REQUIRED" {
                return SongDownloadError.deviceReviewRequired(error.errorDescription ?? "当前设备需要核实后才能下载")
            }
            return SongDownloadError.permissionDenied(error.errorDescription ?? fallbackPermission)
        case 409:
            if let envelope = try? JSONDecoder().decode(SongDownloadEnvelope<SongDownloadQuotaSnapshot>.self, from: data),
               let quota = envelope.data {
                return SongDownloadError.quotaExceeded(quota, reason: quota.reason)
            }
            return error
        case 502:
            return SongDownloadError.unavailable("所选及可用较低音质均无资源")
        default:
            return error
        }
    }

    private func validateMediaURL(_ raw: String) -> URL? {
        guard let url = URL(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)),
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              url.host != nil, url.user == nil, url.password == nil else {
            return nil
        }
        return url
    }
}
