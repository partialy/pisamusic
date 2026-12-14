import { DESKTOP_SETTINGS_OVERLAY_PAGES } from "./desktopActionRegistry";
import { parseAction, selectAction, type ActionBinding } from "./protocol";

const ACTION_DIALOGS_MANAGED = new Set([
  "sleep_timer",
  "sleep_timer_settings",
  "link_import",
  "theme",
  "listen_together",
  "checkin_history",
  "extra_quota_history",
  "play_queue",
  "lyric_style",
  "dynamic_background_settings",
]);

const OVERLAY_PAGES = new Set([
  "redemption",
  "feedback_history",
  "audio_effects",
  "advanced_audio_effects",
  "cached_songs",
  "player",
  "login",
  ...DESKTOP_SETTINGS_OVERLAY_PAGES,
]);

const NAVIGATION_CLOSING_OPERATIONS = new Set([
  "open_faq",
  "search",
  "open_playlist",
  "open_url",
]);

export type OverlaySuspendMode =
  | "none"
  | "actionDialogs"
  | "redemption"
  | "feedbackHistory";

export function resolveDesktopOverlaySuspendMode(action?: ActionBinding | null): OverlaySuspendMode {
  if (!action) return "none";
  try {
    const parsed = parseAction(selectAction(action, "desktop"));
    if (parsed.operation === "open_dialog") {
      if (parsed.params.dialog === "redemption_history") return "redemption";
      if (ACTION_DIALOGS_MANAGED.has(parsed.params.dialog)) return "actionDialogs";
      return "none";
    }
    if (parsed.operation === "open_setting" || parsed.operation === "check_update") {
      return "actionDialogs";
    }
    if (parsed.operation === "open_page") {
      if (parsed.params.page === "cached_songs" || DESKTOP_SETTINGS_OVERLAY_PAGES.has(parsed.params.page)) {
        return "actionDialogs";
      }
      if (parsed.params.page === "redemption") return "redemption";
      if (parsed.params.page === "feedback_history") return "feedbackHistory";
    }
    return "none";
  } catch {
    return "none";
  }
}

export function isDesktopOverlayAction(action?: ActionBinding | null): boolean {
  if (!action) return false;
  try {
    const parsed = parseAction(selectAction(action, "desktop"));
    if (parsed.operation === "open_dialog") {
      return (
        parsed.params.dialog === "redemption_history" ||
        ACTION_DIALOGS_MANAGED.has(parsed.params.dialog)
      );
    }
    if (parsed.operation === "open_page") {
      return OVERLAY_PAGES.has(parsed.params.page);
    }
    return (
      parsed.operation === "open_setting" ||
      parsed.operation === "check_update" ||
      parsed.operation === "share_app" ||
      parsed.operation === "open_login"
    );
  } catch {
    return false;
  }
}

export function isDesktopAnnouncementClosingAction(action?: ActionBinding | null): boolean {
  if (!action) return false;
  try {
    const parsed = parseAction(selectAction(action, "desktop"));
    if (parsed.operation === "open_page") {
      return !OVERLAY_PAGES.has(parsed.params.page);
    }
    if (parsed.operation === "open_dialog") {
      return (
        parsed.params.dialog === "feedback" ||
        parsed.params.dialog === "my_questions" ||
        parsed.params.dialog === "ask_question"
      );
    }
    return NAVIGATION_CLOSING_OPERATIONS.has(parsed.operation);
  } catch {
    return false;
  }
}
