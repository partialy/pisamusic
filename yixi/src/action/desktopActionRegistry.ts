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
  "set_theme",
  "search",
  "open_playlist",
  "playback_control",
]);

export const DESKTOP_SUPPORTED_PAGES: ReadonlySet<string> = new Set([
  "home",
  "discover",
  "mine",
  "library",
  "search",
  "player",
  "announcements",
  "profile",
  "login",
  "about",
  "checkin",
  "faq",
  "listening_footprint",
  "concept_vip",
  "cloud_music",
  "playlist_square",
  "personal_cloud",
  "downloads",
  "local_music",
  "favorites",
  "favorite_playlists",
  "favorite_artists",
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
  "audio_analysis",
  "log_center",
  "settings",
  "playback_settings",
  "download_settings",
  "appearance_settings",
  "player_settings",
  "lyric_settings",
  "lyric_color_presets",
  "player_theme",
  "audio_effects",
  "advanced_audio_effects",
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
  "announcements",
  "about",
  "playback_settings",
  "download_settings",
  "appearance_settings",
  "player_settings",
  "lyric_settings",
  "lyric_color_presets",
  "player_theme",
  "cache_management",
  "local_music_scan",
  "data_management",
  "favorites_sync",
  "third_party_accounts",
  "labs_settings",
  "diagnostics_settings",
  "log_center",
]);

export const DESKTOP_OVERLAY_PAGES: ReadonlySet<string> = new Set([
  "redemption",
  "feedback_history",
  "audio_effects",
  "advanced_audio_effects",
  "cached_songs",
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
  return true;
}

export function isDesktopActionSupportedUri(uri: string): boolean {
  try {
    return isDesktopActionSupported(parseAction(uri));
  } catch {
    return false;
  }
}
