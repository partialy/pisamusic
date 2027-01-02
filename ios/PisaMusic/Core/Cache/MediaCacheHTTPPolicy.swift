import Foundation

/// 已获准缓存的媒体仍需服从上游禁止缓存及有效期指令。
nonisolated enum MediaCacheHTTPPolicy {
    static func lifetime(_ response: HTTPURLResponse, maximum: TimeInterval) -> TimeInterval? {
        let directives = (response.value(forHTTPHeaderField: "Cache-Control") ?? "")
            .lowercased().split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
        let forbidden = ["private", "no-store", "no-cache"]
        guard !directives.contains(where: { directive in forbidden.contains { directive == $0 || directive.hasPrefix($0 + "=") } }),
              response.value(forHTTPHeaderField: "Pragma")?.lowercased() != "no-cache",
              response.value(forHTTPHeaderField: "Set-Cookie") == nil else { return nil }
        let maxAge = directives.first(where: { $0.hasPrefix("max-age=") }).flatMap {
            Double($0.dropFirst(8).trimmingCharacters(in: CharacterSet(charactersIn: "\"")))
        }
        let age = Double(response.value(forHTTPHeaderField: "Age") ?? "") ?? 0
        let ttl = min(maximum, (maxAge ?? maximum) - max(0, age))
        return ttl.isFinite && ttl > 0 ? ttl : nil
    }
}
