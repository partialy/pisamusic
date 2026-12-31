import SwiftUI

/// 一级分类与图标颜色对照 Android SettingsRegistry。
enum SettingsCategory: String, CaseIterable, Identifiable {
    case account, playback, audio, lyrics, download
    case appearance, player, data, storage, diagnostics, labs, developer
    case feedback, announcements, update, share, permissions, about

    var id: Self { self }
    var title: String { descriptor.title }
    var symbol: String { descriptor.symbol }
    var tint: Color { PisaTheme.adaptive(descriptor.light, descriptor.dark) }

    var overview: String {
        switch self {
        case .account: "查看个人资料、听歌统计与账号状态。"
        case .playback: "管理播放音质、播放模式和定时关闭。"
        case .audio: "调节播放器的倍速、音高与音效。"
        case .lyrics: "设置歌词样式、渲染效果和排版。"
        case .download: "管理下载音质、文件及元数据偏好。"
        case .appearance: "选择应用主题、界面材质及布局预览。"
        case .player: "管理播放页的显示、转场与流光背景。"
        case .data: "查看曲库数据、同步与备份入口。"
        case .storage: "查看音乐文件与缓存空间。"
        case .diagnostics: "查看日志及诊断相关工具。"
        case .labs: "浏览正在开发的实验功能。"
        case .developer: "验收通用界面组件与交互效果。"
        case .feedback: "查看意见反馈与支持入口。"
        case .announcements: "查看应用公告。"
        case .update: "查看当前应用版本。"
        case .share: "分享 Pisa Music 应用信息。"
        case .permissions: "查看应用所需的系统权限。"
        case .about: "查看应用信息与官方协议。"
        }
    }

    func matches(_ query: String) -> Bool {
        title.localizedCaseInsensitiveContains(query) ||
        descriptor.keywords.localizedCaseInsensitiveContains(query)
    }

    private var descriptor: (title: String, symbol: String, light: UInt32, dark: UInt32, keywords: String) {
        switch self {
        case .account:
            ("个人账号", "person.crop.circle", 0x2196F3, 0x64B5F6, "昵称 个人资料 登录 第三方账号 账号安全 等级")
        case .playback:
            ("播放设置", "play.fill", 0x2196F3, 0x64B5F6, "默认播放音质 无损 音质 定时关闭 保持屏幕常亮 自动切歌 无源 自动下一曲")
        case .audio:
            ("音效设置", "slider.vertical.3", 0x9565D9, 0xB59AF0, "变速 倍速 升降调 音高 均衡器 音效预设 音色增强 空间音效 环境混响")
        case .lyrics:
            ("歌词设置", "rectangle.topthird.inset.filled", 0x8B5CF6, 0xB39DFF, "歌词样式 渲染帧率 字号 对齐 长词强调 模糊 不透明度 蓝牙歌词")
        case .download:
            ("下载设置", "arrow.down.circle", 0x14A68B, 0x4DD6B5, "下载目录 下载音质 同时下载歌词 音频封面 写入音频标签 文件命名")
        case .appearance:
            ("外观设置", "paintpalette", 0xD9579A, 0xF18DBF, "颜色模式 深浅色 主题 浅色 深色 跟随系统 液态玻璃 布局预览 iPhone iPad")
        case .player:
            ("播放器设置", "opticaldisc", 0x6879DA, 0xA0ACF2, "播放页外观 迷你播放器 底盘 背景 流光 光晕强度 流动幅度 流动速度 转场")
        case .data:
            ("数据管理", "rectangle.stack.fill", 0x5275D9, 0x91AAFF, "收藏 歌单 同步 本地备份 恢复 账号")
        case .storage:
            ("存储与缓存", "internaldrive", 0xD1A043, 0xE7BD66, "歌曲 媒体 请求 歌词 图片 缓存 已下载 空间")
        case .diagnostics:
            ("日志与诊断", "waveform.path", 0xDE7D68, 0xF3A091, "日志中心 故障 上报 诊断日志 导出")
        case .labs:
            ("实验室", "wrench", 0x84909E, 0xAAB5C3, "自定义音源 音频分析 NFC 音乐贴纸")
        case .developer:
            ("开发者界面", "wrench", 0x6879DA, 0xA0ACF2, "组件 验收 弹窗 提示 通知 对话框 玻璃")
        case .feedback:
            ("意见反馈", "bubble.left", 0x0B9EAC, 0x55D1DF, "问题反馈 反馈历史 联系作者")
        case .announcements:
            ("公告", "megaphone", 0xE47C35, 0xFFAB73, "站内通知 系统公告")
        case .update:
            ("检查更新", "rocket", 0x3DA65A, 0x75D990, "版本 应用更新")
        case .share:
            ("分享应用", "square.and.arrow.up", 0x448CE0, 0x79B7FF, "分享 App")
        case .permissions:
            ("权限查看", "checkmark.shield", 0x2196F3, 0x64B5F6, "麦克风 相机 媒体资料库 通知")
        case .about:
            ("关于", "info.circle", 0x6487AB, 0x92B9DE, "版本 应用信息 关于我们")
        }
    }
}

enum SettingsGroup: String, CaseIterable, Identifiable {
    case music = "音乐体验"
    case personal = "个性化"
    case data = "数据与存储"
    case support = "支持与关于"

    var id: Self { self }

    var categories: [SettingsCategory] {
        switch self {
        case .music: [.playback, .audio, .lyrics, .download]
        case .personal: [.appearance, .player]
        case .data: [.data, .storage, .diagnostics, .labs, .developer]
        case .support: [.feedback, .announcements, .update, .share, .permissions, .about]
        }
    }
}
