import { SETTING_PROTOCOL_MAP } from "../settings/registry";
import { parseAction, supportsPlatform, type Action, type Operation } from "./protocol";

export const DESKTOP_SUPPORTED_OPERATIONS: ReadonlySet<Operation> = new Set([
  "open_page",
  "open_setting",
  "open_faq",
  "open_dialog",
  "open_url",
  "copy_text",
  "show_message",
  "open_login",
  "share_app",
  "check_update",
  "join_room",
  "open_share",
  "appeal_20028",
  "set_theme",
  "search",
  "open_playlist",
  "playback_control",
]);

export const DESKTOP_SUPPORTED_PAGES: ReadonlySet<string> = new Set([
  "home",
  "ranking",
  "discover",
  "mine",
  "library",
  "search",
  "player",
  "announcements",
  "notifications",
  "contact_author",
  "profile",
  "edit_profile",
  "login",
  "feedback",
  "about",
  "checkin",
  "faq",
  "listening_footprint",
  "lan_link",
  "concept_vip",
  "cloud_music",
  "playlist_square",
  "playlist_explore",
  "recommend_playlists",
  "recommend_songs",
  "personal_cloud",
  "downloads",
  "local_music",
  "favorites",
  "favorite_playlists",
  "favorite_artists",
  "kg_account",
  "wy_account",
  "playlist_management",
  "local_playlist_management",
  "favorites_management",
  "third_party_playlist_import",
  "cloud_music_submission",
  "credential_contribution",
  "redemption",
  "feedback_history",
  "cached_songs",
  "local_media_match",
  "local_music_scan",
  "custom_source",
  "audio_analysis",
  "log_center",
  "dev_debug",
  "settings",
  "account_settings",
  "playback_settings",
  "download_settings",
  "appearance_settings",
  "player_settings",
  "lyric_settings",
  "lyric_color_presets",
  "desktop_lyric_settings",
  "playerbar_lyric_settings",
  "player_theme",
  "audio_effects",
  "basic_audio_effects",
  "advanced_audio_effects",
  "audio_effect_peq",
  "audio_effect_tone",
  "audio_effect_spatial",
  "audio_effect_reverb",
  "audio_effect_output",
  "audio_effect_presets",
  "shortcut_settings",
  "cache_management",
  "data_management",
  "favorites_sync",
  "third_party_accounts",
  "labs_settings",
  "diagnostics_settings",
]);

export const DESKTOP_SUPPORTED_DIALOGS: ReadonlySet<string> = new Set([
  "feedback",
  "sleep_timer",
  "sleep_timer_settings",
  "link_import",
  "theme",
  "listen_together",
  "redemption_history",
  "checkin_history",
  "extra_quota_history",
  "my_questions",
  "ask_question",
  "play_queue",
  "lyric_style",
  "dynamic_background_settings",
]);

export const DESKTOP_SETTINGS_OVERLAY_PAGES: ReadonlySet<string> = new Set([
  "settings",
  "account_settings",
  "announcements",
  "about",
  "playback_settings",
  "download_settings",
  "appearance_settings",
  "player_settings",
  "lyric_settings",
  "lyric_color_presets",
  "desktop_lyric_settings",
  "playerbar_lyric_settings",
  "player_theme",
  "shortcut_settings",
  "cache_management",
  "local_music_scan",
  "data_management",
  "favorites_sync",
  "third_party_accounts",
  "labs_settings",
  "custom_source",
  "diagnostics_settings",
  "log_center",
]);

export const DESKTOP_OVERLAY_PAGES: ReadonlySet<string> = new Set([
  "redemption",
  "feedback",
  "feedback_history",
  "audio_effects",
  "basic_audio_effects",
  "advanced_audio_effects",
  "audio_effect_peq",
  "audio_effect_tone",
  "audio_effect_spatial",
  "audio_effect_reverb",
  "audio_effect_output",
  "audio_effect_presets",
  "cached_songs",
  "notifications",
  "contact_author",
  "lan_link",
  "player",
  "login",
  ...DESKTOP_SETTINGS_OVERLAY_PAGES,
]);

export function isDesktopActionSupported(action: Action): boolean {
  if (!DESKTOP_SUPPORTED_OPERATIONS.has(action.operation) || !supportsPlatform(action, "desktop")) {
    return false;
  }
  if (action.operation === "open_page") {
    return DESKTOP_SUPPORTED_PAGES.has(action.params.page);
  }
  if (action.operation === "open_setting") {
    const { section, item } = action.params;
    return Boolean(section && item && Object.prototype.hasOwnProperty.call(SETTING_PROTOCOL_MAP, `${section}:${item}`));
  }
  if (action.operation === "open_faq") {
    return Boolean(action.params.id?.trim());
  }
  if (action.operation === "open_dialog") {
    return DESKTOP_SUPPORTED_DIALOGS.has(action.params.dialog);
  }
  if (action.operation === "appeal_20028") {
    return Boolean(action.params.credentialId?.trim());
  }
  return true;
}

export function isDesktopActionSupportedUri(uri: string): boolean {
  try {
    return isDesktopActionSupported(parseAction(uri));
  } catch {
    return false;
  }
}
