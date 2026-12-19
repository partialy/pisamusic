import { describe, expect, it } from "vitest";
import { isDesktopActionSupportedUri, DESKTOP_SUPPORTED_PAGES, DESKTOP_SUPPORTED_DIALOGS } from "./desktopActionRegistry";
import {
  isDesktopAnnouncementClosingAction,
  isDesktopOverlayAction,
  resolveDesktopOverlaySuspendMode,
} from "./actionOverlayCoordinator";

describe("Yixi Native Quick Actions V2", () => {
  it("validates desktop-supported pages, dialogs, settings, and faq URIs", () => {
    expect(DESKTOP_SUPPORTED_PAGES.has("home")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("contact_author")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("lan_link")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("custom_source")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("downloads")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("labs_settings")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("audio_analysis")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("shortcut_settings")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("desktop_lyric_settings")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("playerbar_lyric_settings")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("kg_account")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("wy_account")).toBe(true);
    expect(DESKTOP_SUPPORTED_PAGES.has("status_bar_lyric")).toBe(false);
    expect(DESKTOP_SUPPORTED_PAGES.has("register")).toBe(false);
    expect(DESKTOP_SUPPORTED_DIALOGS.has("listen_together")).toBe(true);
    expect(DESKTOP_SUPPORTED_DIALOGS.has("mini_player_water_settings")).toBe(false);

    expect(isDesktopActionSupportedUri("pm://action/open_page?page=home&tab=cloud")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=discover&tab=checkin")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=shortcut_settings")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=desktop_lyric_settings")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=labs_settings")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=contact_author")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=lan_link")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=custom_source")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_setting?section=diagnostics&item=custom_source")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/search?keyword=%E7%A8%BB%E9%A6%99&source=kg-lite")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=permission_settings")).toBe(false);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=register")).toBe(false);
    expect(isDesktopActionSupportedUri("pm://action/open_page?page=download_settings&tab=faq")).toBe(false);

    expect(isDesktopActionSupportedUri("pm://action/open_setting?section=playback&item=source_policy")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_setting?section=appearance&item=perf_panel")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_setting?section=data&item=kl_accounts")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_setting?section=appearance&item=layout_mode")).toBe(false);
    expect(isDesktopActionSupportedUri("pm://action/open_setting?section=playback&item=keep_screen_on")).toBe(false);

    expect(isDesktopActionSupportedUri("pm://action/open_faq?id=123")).toBe(true);
    expect(isDesktopActionSupportedUri("pm://action/open_faq?id=bad/id")).toBe(false);
  });

  it("classifies overlay actions, suspend modes, and announcement closing actions", () => {
    expect(resolveDesktopOverlaySuspendMode({ default: "pm://action/open_dialog?dialog=checkin_history" })).toBe(
      "actionDialogs",
    );
    expect(resolveDesktopOverlaySuspendMode({ default: "pm://action/open_dialog?dialog=redemption_history" })).toBe(
      "redemption",
    );
    expect(resolveDesktopOverlaySuspendMode({ default: "pm://action/open_page?page=feedback_history" })).toBe(
      "feedbackHistory",
    );

    expect(isDesktopOverlayAction({ default: "pm://action/open_dialog?dialog=play_queue" })).toBe(true);
    expect(isDesktopAnnouncementClosingAction({ default: "pm://action/open_dialog?dialog=play_queue" })).toBe(false);

    // 设置中心已改为全局 Modal 覆盖层，支持挂起恢复且不误标公告已读
    expect(resolveDesktopOverlaySuspendMode({ default: "pm://action/open_setting?section=playback&item=source_policy" })).toBe(
      "actionDialogs",
    );
    expect(isDesktopOverlayAction({ default: "pm://action/open_setting?section=playback&item=source_policy" })).toBe(
      true,
    );
    expect(
      isDesktopAnnouncementClosingAction({
        default: "pm://action/open_setting?section=playback&item=source_policy",
      }),
    ).toBe(false);

    expect(resolveDesktopOverlaySuspendMode({ default: "pm://action/open_page?page=third_party_accounts" })).toBe(
      "actionDialogs",
    );
    expect(isDesktopOverlayAction({ default: "pm://action/open_page?page=third_party_accounts" })).toBe(true);

    expect(
      isDesktopAnnouncementClosingAction({
        default: "pm://action/open_dialog?dialog=my_questions",
      }),
    ).toBe(true);
    expect(
      isDesktopAnnouncementClosingAction({
        default: "pm://action/open_page?page=discover",
      }),
    ).toBe(true);
  });
});
