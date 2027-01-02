import Foundation

/// 与 Android 的两个构建环境对应，凭据也按环境隔离。
nonisolated enum APIEnvironment: String, Sendable {
    case debug, production

    static var current: Self {
        #if DEBUG
        .debug
        #else
        .production
        #endif
    }

    var baseURL: URL {
        switch self {
        case .debug:
            let configured = Bundle.main.object(forInfoDictionaryKey: "PisaDebugBaseURL") as? String
            if let configured, let url = URL(string: configured), url.host != nil,
               url.scheme == "http" || url.scheme == "https" { return url }
            return URL(string: "http://127.0.0.1:53380")!
        case .production: return URL(string: "https://pm.hs.partialy.cn")!
        }
    }

    var displayName: String {
        switch self {
        case .debug: "Debug · 本地环境"
        case .production: "线上环境"
        }
    }

    func systemURL(path: String, query: [URLQueryItem] = []) throws -> URL {
        guard path.hasPrefix("/"), !path.hasPrefix("//"), !path.contains("\\"),
              !path.contains("?"), !path.contains("#"),
              var components = URLComponents(url: baseURL, resolvingAgainstBaseURL: false) else {
            throw APIError.invalidRequest
        }
        components.path = path
        if !query.isEmpty {
            components.queryItems = query
            components.percentEncodedQuery = components.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        }
        guard let url = components.url, url.host == baseURL.host,
              url.scheme == baseURL.scheme, url.port == baseURL.port else {
            throw APIError.invalidRequest
        }
        return url
    }

    /// 相对头像只从当前环境解析，绝对头像须使用 HTTPS。
    func avatarURL(_ value: String?) -> URL? {
        guard let value, !value.isEmpty else { return nil }
        if value.hasPrefix("/") && !value.hasPrefix("//") {
            guard let url = URL(string: value, relativeTo: baseURL)?.absoluteURL, url.host == baseURL.host, url.scheme == baseURL.scheme, url.port == baseURL.port else { return nil }
            return url
        }
        guard let url = URL(string: value), url.scheme?.lowercased() == "https",
              url.host != nil, url.user == nil, url.password == nil else { return nil }
        return url
    }
}
