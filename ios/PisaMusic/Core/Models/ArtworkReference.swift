import Foundation

nonisolated struct ArtworkSizes: Codable, Hashable, Sendable {
    let s: String?
    let m: String?
    let l: String?
    let xl: String?
}

/// 保存原始封面及尺寸模板。展示时按需解析，避免把缩略图覆盖写回收藏。
nonisolated struct ArtworkReference: Codable, Hashable, Sendable {
    let raw: String?
    let source: String?
    var sizes: ArtworkSizes? = nil
    var localArtworkID: String? = nil

    var permitsPublicCache: Bool {
        guard let source = source.flatMap(MusicSource.init(rawValue:)) else { return false }
        return source != .local && source != .cloud
    }

    func candidates(size: Int, environment: APIEnvironment = .current) -> [URL] {
        if source == "local", let id = localArtworkID, let url = LocalMediaPaths.artwork(id) { return [url] }
        let target = min(1024, max(120, size))
        let variants = target >= 600 ? [sizes?.xl, sizes?.l, sizes?.m, sizes?.s] : [sizes?.m, sizes?.s, sizes?.l, sizes?.xl]
        let values = variants + [raw]
        var result: [URL] = []
        for value in values.compactMap({ $0 }) {
            for pixels in [target, 480, 240] {
                for url in resolve(value, size: pixels, environment: environment) where !result.contains(url) { result.append(url) }
            }
        }
        return result
    }

    private func resolve(_ value: String, size: Int, environment: APIEnvironment) -> [URL] {
        var raw = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return [] }
        raw = raw.replacingOccurrences(of: "{size}", with: String(size), options: .caseInsensitive)
            .replacingOccurrences(of: "%7Bsize%7D", with: String(size), options: .caseInsensitive)
        if raw.hasPrefix("//") { raw = "https:" + raw }
        else if raw.hasPrefix("/") {
            return environment.avatarURL(raw).map { [$0] } ?? []
        }
        guard let components = URLComponents(string: raw), let host = components.host?.lowercased(),
              let scheme = components.scheme?.lowercased(), ["http", "https"].contains(scheme),
              components.user == nil, components.password == nil else { return [] }
        var sized = components
        if Self.matches(host, "kugou.com") || Self.matches(host, "kgimg.com") {
            sized.percentEncodedPath = Self.replaceCDNSize(sized.percentEncodedPath, directory: "stdmusic", size: size)
        } else if Self.matches(host, "kuwo.cn") {
            sized.percentEncodedPath = Self.replaceCDNSize(sized.percentEncodedPath, directory: "wmvpic", size: size)
        } else if source == "wy" || Self.matches(host, "music.126.net") || Self.matches(host, "163.com") {
            var items = sized.queryItems ?? []
            if let index = items.firstIndex(where: { ["param", "thumbnail"].contains($0.name) && ($0.value?.range(of: "^\\d+y\\d+$", options: .regularExpression) != nil) }) {
                items[index].value = "\(size)y\(size)"
            } else if !items.contains(where: { ["param", "thumbnail"].contains($0.name) }) {
                items.append(.init(name: "param", value: "\(size)y\(size)"))
            }
            sized.queryItems = items
        }
        var urls: [URL] = []
        for var candidate in [sized, components] {
            candidate.fragment = nil
            if candidate.scheme == "http" {
                var secure = candidate; secure.scheme = "https"
                if let url = secure.url { urls.append(url) }
                if environment == .debug, let url = candidate.url { urls.append(url) }
            } else if let url = candidate.url { urls.append(url) }
        }
        return urls
    }

    private static func replaceCDNSize(_ path: String, directory: String, size: Int) -> String {
        var segments = path.components(separatedBy: "/")
        if segments.count > 3, segments[1].lowercased() == directory, Int(segments[2]) != nil {
            segments[2] = String(size)
        }
        return segments.joined(separator: "/")
    }

    static func matches(_ host: String, _ domain: String) -> Bool { host == domain || host.hasSuffix("." + domain) }

    static func referer(for url: URL) -> String? {
        guard let host = url.host?.lowercased() else { return nil }
        for (domains, referer) in [
            (["kugou.com", "kgimg.com"], "https://www.kugou.com/"),
            (["music.126.net", "163.com"], "https://music.163.com/"),
            (["qq.com", "gtimg.cn", "qpic.cn"], "https://y.qq.com/"),
            (["kuwo.cn"], "https://www.kuwo.cn/"),
            (["bilibili.com", "hdslb.com"], "https://www.bilibili.com/"),
            (["joox.com"], "https://www.joox.com/"),
            (["migu.cn"], "https://music.migu.cn/")
        ] where domains.contains(where: { matches(host, $0) }) { return referer }
        return nil
    }
}
