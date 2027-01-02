import SwiftUI
import UniformTypeIdentifiers

enum LocalImportKind {
    case songs, folders
    var types: [UTType] {
        switch self {
        case .folders: [.folder]
        case .songs: [.audio] + ["flac", "m4a", "aac", "wav", "ape", "ogg", "opus"].compactMap { UTType(filenameExtension: $0) }
        }
    }
}

struct LocalScanControls: View {
    let isScanning: Bool
    let isEmpty: Bool
    let onImport: () -> Void
    let onFolder: () -> Void
    let onScan: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if isScanning {
                ProgressView("正在读取本地歌曲…").frame(maxWidth: .infinity, alignment: .leading)
            } else if isEmpty {
                Text("将歌曲放入系统「文件」App 的 Pisa Music 音乐文件夹，也可以直接导入歌曲或文件夹。")
                    .font(.subheadline).foregroundStyle(PisaTheme.secondary)
            }
            if isEmpty || isScanning {
                HStack(spacing: 12) {
                    Button("导入歌曲", systemImage: "plus", action: onImport).buttonStyle(.borderedProminent)
                    Button("文件夹", systemImage: "folder", action: onFolder).buttonStyle(.bordered)
                    Button("扫描", systemImage: "arrow.clockwise", action: onScan).buttonStyle(.bordered)
                }
                .font(.caption.weight(.semibold))
                .disabled(isScanning)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, isEmpty || isScanning ? 12 : 0)
    }
}
