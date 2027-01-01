import SwiftUI

/// 统一使用 Pisa Music 24×24 图标套件；未覆盖的系统语义继续使用 SF Symbols。
struct PisaIcon: View {
    let symbol: String
    var size: CGFloat = 24
    var weight: Font.Weight = .regular

    init(_ symbol: String, size: CGFloat = 24, weight: Font.Weight = .regular) {
        self.symbol = symbol
        self.size = size
        self.weight = weight
    }

    var body: some View {
        if Self.assets[symbol] != nil {
            Self.image(for: symbol)
                .resizable()
                .scaledToFit()
                .frame(width: size, height: size)
        } else {
            Image(systemName: symbol)
                .font(.system(size: size * 0.80, weight: weight))
                .frame(width: size, height: size)
        }
    }

    /// 用于原生 Tab、Label 和 Menu，保留系统对图标颜色与布局的处理。
    static func image(for symbol: String) -> Image {
        if let asset = assets[symbol] {
            Image(asset).renderingMode(.template)
        } else {
            Image(systemName: symbol)
        }
    }

    private static let assets: [String: String] = [
        "magnifyingglass": "ic_search_24",
        "house": "ic_home_24",
        "house.fill": "ic_home_24",
        "person.crop.circle": "ic_feedback_type_account",
        "person.crop.circle.fill": "ic_feedback_type_account",
        "chevron.left": "ic_back_24",
        "chevron.right": "ic_chevron_right_24",
        "chevron.down": "ic_expand_more_24",
        "arrow.up.left": "ic_left_top_24",
        "line.3.horizontal": "ic_menu_24",
        "ellipsis": "ic_feedback_type_other",
        "ellipsis.vertical": "ic_more_vert_24",
        "xmark.circle.fill": "ic_close_24dp",
        "checkmark": "ic_check_24",
        "trash": "ic_delete_24",
        "play.fill": "ic_play_24",
        "pause.fill": "ic_pause_24",
        "pause.circle": "ic_pause_24",
        "backward.fill": "ic_prev_new_24",
        "forward.fill": "ic_next_new_24",
        "forward.end.fill": "ic_next_new_24",
        "shuffle": "ic_shuffle_24",
        "repeat": "ic_repeat_list_24",
        "repeat.1": "ic_repeat_one_24",
        "speedometer": "ic_play_speed_24",
        "alarm": "ic_sleep_timer_24",
        "clock.arrow.circlepath": "ic_history_recent_24",
        "waveform": "ic_listen_together_equalizer",
        "text.line.first.and.arrowtriangle.forward": "ic_play_next_24",
        "list.bullet": "ic_play_queue_24",
        "text.badge.plus": "ic_add_to_playlist_24",
        "music.note.list": "ic_playlist_24",
        "music.note": "ic_music_note_24",
        "iphone": "ic_local_music_folder",
        "icloud": "ic_home_cloud_space_24",
        "icloud.fill": "ic_home_cloud_space_24",
        "dot.radiowaves.left.and.right": "ic_home_radar_24",
        "square.grid.2x2": "ic_more_24",
        "slider.vertical.3": "ic_equalizer_24",
        "hifispeaker": "ic_audio_quality_24",
        "quote.bubble": "ic_lyric_disabled_24",
        "quote.bubble.fill": "ic_lyric_enabled_24",
        "captions.bubble": "ic_settings_row_lyrics_24",
        "heart": "ic_like_24",
        "heart.fill": "ic_love_fill_24",
        "arrow.down.circle": "ic_download_24",
        "square.and.arrow.up": "ic_share_24",
        "info.circle": "ic_song_detail_24",
        "person.2": "ic_listen_together_24",
        "person.2.wave.2": "ic_listen_together_24",
        "gearshape": "ic_settings_24",
    ]
}
