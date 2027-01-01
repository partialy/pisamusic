import SwiftUI

/// Android SongSourceTagBinder 的浅色、深色列表和播放页配色。
struct TrackSourcePalette {
    let border: Color
    let fill: Color
    let text: Color

    private init(_ border: UInt32, _ fill: UInt32, _ text: UInt32) {
        self.border = Self.color(border)
        self.fill = Self.color(fill)
        self.text = Self.color(text)
    }

    private static func color(_ argb: UInt32) -> Color {
        Color(red: Double((argb >> 16) & 255) / 255,
              green: Double((argb >> 8) & 255) / 255,
              blue: Double(argb & 255) / 255,
              opacity: Double((argb >> 24) & 255) / 255)
    }

    static func resolve(_ source: MusicSource, scheme: ColorScheme, onPlayer: Bool) -> Self {
        let light: Self, dark: Self, player: Self
        switch source {
        case .kg:
            light = .init(0xFF409EFF, 0xFFECF5FF, 0xFF409EFF)
            dark = .init(0xFF66B1FF, 0xFF1A2F4A, 0xFF79BBFF)
            player = .init(0xFF79BBFF, 0x33409EFF, 0xFFA8D0FF)
        case .kgLite:
            light = .init(0xFFA855F7, 0xFFF5ECFF, 0xFF9333EA)
            dark = .init(0xFFC084FC, 0xFF2E1E44, 0xFFD8B4FE)
            player = .init(0xFFC084FC, 0x33A855F7, 0xFFE9D5FF)
        case .wy:
            light = .init(0xFFF56C6C, 0xFFFEF0F0, 0xFFF56C6C)
            dark = .init(0xFFF89898, 0xFF3A2424, 0xFFFAB6B6)
            player = .init(0xFFFAB6B6, 0x33F56C6C, 0xFFFFC8C8)
        case .qq:
            light = .init(0xFF78BB82, 0xFFEAF7E9, 0xFF2E713C)
            dark = .init(0xFF81C48C, 0xFF233C2A, 0xFFACE2AF)
            player = .init(0xFF81C48C, 0x3381C48C, 0xFFACE2AF)
        case .kw:
            light = .init(0xFFE6A23C, 0xFFFDF6EC, 0xFFE6A23C)
            dark = .init(0xFFEEBE77, 0xFF3A3020, 0xFFF0C78A)
            player = .init(0xFFF0C78A, 0x33E6A23C, 0xFFFFD89E)
        case .soda:
            light = .init(0xFF63AC83, 0xFFE5F4EB, 0xFF23714B)
            dark = .init(0xFF79C596, 0xFF23392D, 0xFFA8E8BC)
            player = .init(0xFF79C596, 0x3379C596, 0xFFA8E8BC)
        case .migu:
            light = .init(0xFFDA868C, 0xFFFCECEE, 0xFF9C3D49)
            dark = .init(0xFFDF909A, 0xFF43292E, 0xFFFFC0C8)
            player = .init(0xFFDF909A, 0x33DF909A, 0xFFFFC0C8)
        case .qianqian:
            light = .init(0xFF749CCE, 0xFFEAF2FD, 0xFF295D9C)
            dark = .init(0xFF8AB8F0, 0xFF263A51, 0xFFB8DAFF)
            player = .init(0xFF8AB8F0, 0x338AB8F0, 0xFFB8DAFF)
        case .fivesing:
            light = .init(0xFFAC92CB, 0xFFF4ECFA, 0xFF69498E)
            dark = .init(0xFFC5A5EB, 0xFF392B4C, 0xFFE1CCFF)
            player = .init(0xFFC5A5EB, 0x33C5A5EB, 0xFFE1CCFF)
        case .bilibili:
            light = .init(0xFFDD85AE, 0xFFFDEDF5, 0xFFA03367)
            dark = .init(0xFFDD85AE, 0xFFFDEDF5, 0xFFA03367)
            player = .init(0xFFF094BE, 0x33F094BE, 0xFFFFBBD8)
        case .apple:
            light = .init(0xFFDE717A, 0xFFFDEBED, 0xFFA9243B)
            dark = .init(0xFFDE717A, 0xFFFDEBED, 0xFFA9243B)
            player = .init(0xFFF88393, 0x33F88393, 0xFFFFACB7)
        case .jamendo:
            light = .init(0xFF7C6AC8, 0xFFEFEBFA, 0xFF5942A2)
            dark = .init(0xFF7C6AC8, 0xFFEFEBFA, 0xFF5942A2)
            player = .init(0xFFAA98F1, 0x33AA98F1, 0xFFD5CAFF)
        case .joox:
            light = .init(0xFF159B72, 0xFFE4F6EE, 0xFF087450)
            dark = .init(0xFF159B72, 0xFFE4F6EE, 0xFF087450)
            player = .init(0xFF4ACDA3, 0x334ACDA3, 0xFF91E9C8)
        case .cloud:
            light = .init(0xFF14B8A6, 0xFFF0FDFA, 0xFF0F766E)
            dark = .init(0xFF5EEAD4, 0xFF173A37, 0xFF99F6E4)
            player = .init(0xFF99F6E4, 0x3342B8A5, 0xFFCCFBF1)
        case .local:
            light = .init(0xFF67C23A, 0xFFF0F9EB, 0xFF67C23A)
            dark = .init(0xFF85CE61, 0xFF243820, 0xFF95D475)
            player = .init(0xFF95D475, 0x3367C23A, 0xFFB8E994)
        }
        return onPlayer ? player : scheme == .dark ? dark : light
    }

    static func fallback(inactive: Bool) -> Self {
        let color = inactive ? PisaTheme.secondary : PisaTheme.brand
        return .init(border: color.opacity(0.47), fill: color.opacity(0.08), text: color)
    }

    private init(border: Color, fill: Color, text: Color) {
        self.border = border
        self.fill = fill
        self.text = text
    }
}
