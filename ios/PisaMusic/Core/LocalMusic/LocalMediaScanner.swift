import Foundation
import AVFoundation
import CryptoKit
import ImageIO
import UniformTypeIdentifiers

/// 仅扫描有音轨且可由 AVFoundation 播放的本地文件，元数据读取在后台执行。
nonisolated enum LocalMediaScanner {
    private static let extensions: Set<String> = ["mp3", "m4a", "aac", "flac", "wav", "wave", "aif", "aiff", "aifc", "caf", "alac", "mp4", "ogg", "opus", "wma", "ape", "dsf", "dff", "m4b"]
    static let resourceKeys: Set<URLResourceKey> = [.isRegularFileKey, .isDirectoryKey, .isSymbolicLinkKey, .fileSizeKey, .contentModificationDateKey]

    static func isAudioCandidate(_ url: URL) -> Bool { extensions.contains(url.pathExtension.lowercased()) }

    static func files(under directory: URL) -> [URL] {
        guard let enumerator = FileManager.default.enumerator(at: directory, includingPropertiesForKeys: Array(resourceKeys),
            options: [.skipsHiddenFiles, .skipsPackageDescendants]) else { return [] }
        var result: [URL] = []
        for case let url as URL in enumerator {
            guard !Task.isCancelled else { break }
            guard let values = try? url.resourceValues(forKeys: resourceKeys) else { continue }
            if values.isSymbolicLink == true { enumerator.skipDescendants(); continue }
            if values.isRegularFile == true && isAudioCandidate(url) { result.append(url) }
        }
        return result.sorted { $0.path.localizedStandardCompare($1.path) == .orderedAscending }
    }

    static func relativePath(_ url: URL, root: URL) -> String? {
        let prefix = root.standardizedFileURL.resolvingSymlinksInPath().path + "/"
        let path = url.standardizedFileURL.resolvingSymlinksInPath().path
        guard path.hasPrefix(prefix) else { return nil }
        return String(path.dropFirst(prefix.count))
    }

    static func id(for relative: String) -> String {
        SHA256.hash(data: Data(relative.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    static func record(url: URL, relative: String, size: Int64, modified: Date, artworkDirectory: URL) async throws -> LocalMediaRecord? {
        let asset = AVURLAsset(url: url)
        guard try await asset.load(.isPlayable), let track = try await asset.loadTracks(withMediaType: .audio).first else { return nil }
        let duration = try await asset.load(.duration).seconds
        guard duration.isFinite, duration > 0, size > 0 else { return nil }
        let metadata = (try? await asset.load(.commonMetadata)) ?? []
        func text(_ identifier: AVMetadataIdentifier) async -> String? {
            guard let item = AVMetadataItem.metadataItems(from: metadata, filteredByIdentifier: identifier).first,
                  let value = try? await item.load(.stringValue) else { return nil }
            let cleaned = value.trimmingCharacters(in: .whitespacesAndNewlines)
            return cleaned.isEmpty ? nil : cleaned
        }
        let title = await text(.commonIdentifierTitle) ?? url.deletingPathExtension().lastPathComponent
        let artist = await text(.commonIdentifierArtist) ?? "未知歌手"
        let album = await text(.commonIdentifierAlbumName) ?? "未知专辑"
        let descriptions = (try? await track.load(.formatDescriptions)) ?? []
        let stream = descriptions.first.flatMap { CMAudioFormatDescriptionGetStreamBasicDescription($0)?.pointee }
        let format: String
        switch stream?.mFormatID {
        case kAudioFormatMPEG4AAC: format = "AAC"
        case kAudioFormatAppleLossless: format = "ALAC"
        case kAudioFormatFLAC: format = "FLAC"
        case kAudioFormatMPEGLayer3: format = "MP3"
        default: format = url.pathExtension.uppercased()
        }
        let estimated = Double((try? await track.load(.estimatedDataRate)) ?? 0)
        let calculated = estimated > 0 ? estimated / 1000 : Double(size) * 8 / duration / 1000
        let bitrate = calculated.isFinite && calculated > 0 && calculated < Double(Int.max) ? Int(calculated.rounded()) : nil
        let sampleRate = stream.flatMap { $0.mSampleRate > 0 && $0.mSampleRate < 1_000_000 ? Int($0.mSampleRate.rounded()) : nil }
        let bits = stream.flatMap { $0.mBitsPerChannel > 0 ? Int($0.mBitsPerChannel) : nil }
        let lyrics = url.deletingPathExtension().appendingPathExtension("lrc")
        let hasLyrics = FileManager.default.fileExists(atPath: lyrics.path) && lyrics.resolvingSymlinksInPath() == lyrics.standardizedFileURL
        let id = id(for: relative)
        let coverID = Self.id(for: relative + "|\(modified.timeIntervalSince1970)|\(size)")
        let artworkID = coverID + ".jpg"
        let savedCover: String?
        if let item = AVMetadataItem.metadataItems(from: metadata, filteredByIdentifier: .commonIdentifierArtwork).first,
           let data = try? await item.load(.dataValue), data.count <= 16 * 1024 * 1024,
           let image = CGImageSourceCreateWithData(data as CFData, nil),
           let thumbnail = CGImageSourceCreateThumbnailAtIndex(image, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: 800, kCGImageSourceCreateThumbnailWithTransform: true] as CFDictionary),
           let output = CGImageDestinationCreateWithURL(artworkDirectory.appendingPathComponent(artworkID) as CFURL, UTType.jpeg.identifier as CFString, 1, nil) {
            CGImageDestinationAddImage(output, thumbnail, [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
            savedCover = CGImageDestinationFinalize(output) ? coverID : nil
        } else { savedCover = nil }
        let media = LocalMediaReference(relativePath: relative, format: format, size: size, bitrate: bitrate, sampleRate: sampleRate, bitDepth: bits, hasLyrics: hasLyrics)
        return .init(id: id, media: media, title: title, artist: artist, album: album, duration: duration, modified: modified, artworkID: savedCover)
    }
}
