import Foundation

/// 已知总长度的单个字节范围。采样缓存与文件续传共用响应格式校验。
nonisolated struct HTTPContentRange {
    let start: Int64
    let end: Int64
    let total: Int64
    var length: Int64 { end - start + 1 }

    init?(_ header: String?) {
        guard let header, header.hasPrefix("bytes ") else { return nil }
        let bounds = header.dropFirst(6).split(separator: "/", omittingEmptySubsequences: false)
        guard bounds.count == 2, let total = Int64(bounds[1]) else { return nil }
        let positions = bounds[0].split(separator: "-", omittingEmptySubsequences: false)
        guard positions.count == 2, let start = Int64(positions[0]), let end = Int64(positions[1]),
              start >= 0, end >= start, end < total else { return nil }
        self.start = start
        self.end = end
        self.total = total
    }
}
