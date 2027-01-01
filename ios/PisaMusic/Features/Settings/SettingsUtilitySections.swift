import Foundation
import SwiftUI

struct SettingsUtilitySections: View {
    let category: SettingsCategory
    let library: LibraryCatalog

    @Environment(CollectionFavoritesStore.self) private var favorites
    @Environment(LibraryPlaylistStore.self) private var localPlaylists
    @Environment(LocalMusicStore.self) private var localMusic
    @Environment(AppRouter.self) private var router

    private var version: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
    }

    var body: some View {
        switch category {
        case .data: dataSections
        case .storage: storageSections
        case .diagnostics:
            Section("日志排查与导出") {
                SettingsUnavailableRow(title: "日志中心")
                SettingsUnavailableRow(title: "播放故障上报")
                SettingsUnavailableRow(title: "导出诊断日志")
            }
        case .labs:
            Section("实验功能") {
                SettingsUnavailableRow(title: "自定义音源")
                SettingsUnavailableRow(title: "音频分析实验室")
                SettingsUnavailableRow(title: "NFC 音乐贴纸")
            }
        case .feedback:
            Section("反馈与支持") {
                SettingsUnavailableRow(title: "提交意见反馈")
                SettingsUnavailableRow(title: "反馈历史")
                Button { router.open(.sidebarFeature(.contactAuthor)) } label: {
                    HStack(spacing: 8) {
                        Text("联系作者")
                            .foregroundStyle(PisaTheme.text)
                        Spacer()
                        PisaIcon("chevron.right", size: 15)
                            .foregroundStyle(PisaTheme.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        case .announcements:
            Section("系统公告") {
                ContentUnavailableView("暂无公告", systemImage: "bell", description: Text("公告服务待接入。"))
            }
        case .update:
            Section("版本信息") {
                LabeledContent("当前版本", value: version)
                SettingsUnavailableRow(title: "检查更新")
            }
        case .share:
            Section("分享应用") {
                LabeledContent("应用", value: "Pisa Music手机端")
                ShareLink(item: "Pisa Music手机端 · \(version)") {
                    Label { Text("分享应用信息") } icon: { PisaIcon.image(for: "square.and.arrow.up") }
                }
            }
        case .permissions:
            Section("应用权限") {
                SettingsUnavailableRow(title: "麦克风")
                SettingsUnavailableRow(title: "相机")
                SettingsUnavailableRow(title: "媒体资料库")
                SettingsUnavailableRow(title: "通知")
            }
        case .about: aboutSections
        default: EmptyView()
        }
    }

    @ViewBuilder
    private var dataSections: some View {
        Section("曲库概览") {
            LabeledContent("收藏歌曲", value: "\(library.favorites.tracks.count) 首")
            LabeledContent("本地歌单", value: "\(localPlaylists.collections(in: library.playlists).count) 个")
            LabeledContent("收藏歌单", value: "\(favorites.favorites.count) 个")
            LabeledContent("本地音乐", value: "\(localMusic.tracks.count) 首")
        }
        Section("同步与备份") {
            SettingsUnavailableRow(title: "收藏与歌单同步")
            SettingsUnavailableRow(title: "本地备份")
            SettingsUnavailableRow(title: "恢复数据")
        }
    }

    @ViewBuilder
    private var storageSections: some View {
        Section("存储空间 · 模拟统计") {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("音乐与缓存")
                    Spacer()
                    Text("256 MB")
                        .font(.headline.monospacedDigit())
                }
                ProgressView(value: 256, total: 1024)
                    .tint(PisaTheme.brand)
            }
            LabeledContent("歌曲媒体缓存", value: "128 MB")
            LabeledContent("已下载歌曲", value: "96 MB")
            LabeledContent("图片缓存", value: "24 MB")
            LabeledContent("歌词与请求缓存", value: "8 MB")
        }
        Section("缓存管理") {
            SettingsUnavailableRow(title: "清理缓存")
            SettingsUnavailableRow(title: "已缓存歌曲")
        }
    }

    @ViewBuilder
    private var aboutSections: some View {
        Section {
            HStack(spacing: 14) {
                MusicArtworkView(asset: "DefaultTrackCover", cornerRadius: 16)
                    .frame(width: 64, height: 64)
                VStack(alignment: .leading, spacing: 6) {
                    Text("Pisa Music手机端")
                        .font(.title3.bold())
                    Text("专注音乐本身")
                        .foregroundStyle(PisaTheme.secondary)
                }
            }
            .padding(.vertical, 8)
            LabeledContent("版本", value: version)
            LabeledContent("平台", value: "iOS / iPadOS")
        }
        Section("官方与协议") {
            SettingsUnavailableRow(title: "官方网站")
            SettingsUnavailableRow(title: "用户协议")
            SettingsUnavailableRow(title: "隐私政策")
        }
    }
}
