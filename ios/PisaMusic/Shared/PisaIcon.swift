import SwiftUI

/// 优先使用 Pisa Music 24×24 图标套件及 Android 对应位置的 SVG。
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
        "face.smiling": "ic_im_emoji_24",
        "plus": "ic_add_24",
        "pin": "ic_im_pin_14",
        "archivebox": "ic_im_archive_24",
        "photo": "ic_image_24",
        "doc": "ic_im_file_24",
        "magnifyingglass": "ic_search_24",
        "house": "ic_nav_home_24",
        "house.fill": "ic_nav_home_24",
        "radio": "ic_nav_fm_24",
        "radio.fill": "ic_nav_fm_24",
        "safari": "ic_nav_discover_24",
        "safari.fill": "ic_nav_discover_24",
        "person.crop.circle": "ic_nav_mine_24",
        "person.crop.circle.fill": "ic_nav_mine_24",
        "chevron.left": "ic_back_24",
        "chevron.right": "ic_chevron_right_24",
        "chevron.down": "ic_expand_more_24",
        "arrow.up.left": "ic_left_top_24",
        "line.3.horizontal": "ic_menu_24",
        "ellipsis": "ic_more_actions_24",
        "ellipsis.vertical": "ic_more_actions_24",
        "xmark.circle.fill": "ic_close_24dp",
        "checkmark": "ic_check_24",
        "arrow.up.arrow.down": "ic_sort_24",
        "checklist": "ic_list_check_24",
        "trash": "ic_delete_24",
        "play.fill": "ic_play_24",
        "play.circle": "ic_play_circle_24",
        "pause.fill": "ic_pause_24",
        "pause.circle": "ic_pause_24",
        "backward.fill": "ic_apple_prev_24",
        "forward.fill": "ic_apple_next_24",
        "forward.end.fill": "ic_apple_next_24",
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
        "music.note.list.star": "ic_mine_card_playlist_star_24",
        "music.note": "ic_music_note_24",
        "iphone": "ic_local_music_folder",
        "icloud": "ic_home_cloud_space_24",
        "icloud.fill": "ic_home_cloud_space_24",
        "icloud.and.arrow.up": "ic_cloud_upload_24",
        "dot.radiowaves.left.and.right": "ic_home_radar_24",
        "square.grid.2x2": "ic_more_24",
        "slider.vertical.3": "ic_equalizer_24",
        "hifispeaker": "ic_audio_quality_24",
        "quote.bubble": "ic_apple_lyrics_outline_24",
        "quote.bubble.fill": "ic_apple_lyrics_fill_24",
        "square.stack": "ic_apple_gallery_outline_24",
        "square.stack.fill": "ic_apple_gallery_fill_24",
        "captions.bubble": "ic_lyric_settings_24",
        "speaker.fill": "ic_apple_volume_low_24",
        "speaker.wave.3.fill": "ic_apple_volume_high_24",
        "heart": "ic_like_24",
        "heart.fill": "ic_love_fill_24",
        "arrow.down.circle": "ic_download_24",
        "square.and.arrow.up": "ic_share_24",
        "info.circle": "ic_detail_24",
        "person.2": "ic_listen_together_24",
        "person.2.wave.2": "ic_listen_together_24",
        "gearshape": "ic_settings_24",
        "bell": "ic_notifications_24",
        "qrcode.viewfinder": "ic_scan_qrcode_24",
        "mic": "ic_microphone_24",
        "music.artist": "ic_vocal_24",
        "music.comments": "ic_comment_24",
        "wave.3.right.circle": "ic_nfc_24",
        "square.and.arrow.down": "ic_import_playlist_24",
        "bubble.left": "ic_sider_feedback_24",
        "link": "ic_link_24",
        "rectangle.stack.fill": "ic_library_24",
        "crown.fill": "ic_firefly_crown",
        "rocket": "ic_sider_update_24",
        "paintpalette": "ic_sider_theme_24",
        "rectangle.topthird.inset.filled": "ic_status_bar_lyric_24",
        "opticaldisc": "ic_settings_player_v2",
        "internaldrive": "ic_settings_storage_v2",
        "waveform.path": "ic_settings_diagnostics_v2",
        "wrench": "ic_wrench_24",
        "megaphone": "ic_sider_announcement_24",
        "checkmark.shield": "ic_permission_24",
        "phone": "ic_login_phone_24",
        "envelope": "ic_login_email_24",
        "lock": "ic_login_lock_24",
        "square.and.pencil": "ic_edit_24",
        "doc.on.doc": "ic_copy_24",
        "camera": "ic_camera_24",
        "clipboard": "ic_paste_24",
        "sparkles": "ic_sider_theme_24",
        "calendar": "ic_mine_watermark_star_24",
        "record.circle": "ic_nav_roam_24",
        "checkmark.seal": "ic_msg_success_24",
        "questionmark.circle": "ic_song_detail_24",
    ]
}
