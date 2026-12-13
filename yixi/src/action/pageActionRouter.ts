import type { RouteLocationRaw, Router } from "vue-router";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useFeedbackHistoryDialog } from "@/composables/useFeedbackHistoryDialog";
import { useFeedbackLoginGate } from "@/composables/useFeedbackLoginGate";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { useCommonStore } from "@/store/commonStore";
import { useEqualizerStore } from "@/store/equalizerStore";
import { useUserStore } from "@/store/user";
import { ProtocolError } from "./protocol";

export async function pushDesktopRoute(router: Router, target: RouteLocationRaw): Promise<void> {
  useCommonStore().hidePlayer();
  if (router.resolve(target).fullPath !== router.currentRoute.value.fullPath) {
    if (await router.push(target)) {
      throw new ProtocolError("EXECUTION_FAILED", "页面打开失败");
    }
  }
}

export async function executePageAction(
  router: Router,
  params: { page: string; tab?: string },
): Promise<void> {
  const { page, tab } = params;
  const login = () => useAccountLoginDialog().openAccountLogin();

  switch (page) {
    case "redemption":
      useRedemptionDialog().openRedemptionDialog();
      return;
    case "player":
      useCommonStore().openPlayer();
      return;
    case "login":
      login();
      return;
    case "profile":
      if (useUserStore().isLogin) {
        await pushDesktopRoute(router, "/user/profile");
      } else {
        login();
      }
      return;
    case "feedback_history":
      useFeedbackLoginGate().requireLogin(() => {
        useFeedbackHistoryDialog().openFeedbackHistory();
      });
      return;
    case "audio_effects":
    case "advanced_audio_effects":
      useEqualizerStore().openModal();
      return;
    case "home":
      if (tab === "cloud") {
        await pushDesktopRoute(router, "/cloud");
      } else if (tab === "playlist_square") {
        await pushDesktopRoute(router, "/playlist");
      } else {
        await pushDesktopRoute(router, "/");
      }
      return;
    case "discover":
      await pushDesktopRoute(router, tab ? { path: "/discover", query: { tab } } : "/discover");
      return;
    case "checkin":
      await pushDesktopRoute(router, { path: "/discover", query: { tab: "checkin" } });
      return;
    case "faq":
      await pushDesktopRoute(router, { path: "/discover", query: { tab: "faq" } });
      return;
    case "mine":
      await pushDesktopRoute(router, tab ? { path: "/mine", query: { tab } } : "/mine");
      return;
    case "library":
      await pushDesktopRoute(router, "/mine");
      return;
    case "downloads":
      await pushDesktopRoute(router, { path: "/mine", query: { tab: "download" } });
      return;
    case "personal_cloud":
      await pushDesktopRoute(router, { path: "/mine", query: { tab: "cloud" } });
      return;
    case "local_music":
      await pushDesktopRoute(router, {
        path: "/mine",
        query: { tab: tab === "cloud" ? "cloud" : "local" },
      });
      return;
    case "playlist_management":
      await pushDesktopRoute(router, { path: "/mine", query: { tab: "playlist" } });
      return;
    case "local_playlist_management":
      await pushDesktopRoute(router, {
        path: "/mine",
        query: { tab: "playlist", source: "local" },
      });
      return;
    case "third_party_playlist_import":
      await pushDesktopRoute(router, {
        path: "/mine",
        query: { tab: "playlist", action: "import" },
      });
      return;
    case "local_media_match":
      await pushDesktopRoute(router, {
        path: "/mine",
        query: { tab: "local", action: "media-match" },
      });
      return;
    case "search":
      await pushDesktopRoute(router, "/search");
      return;
    case "listening_footprint":
      await pushDesktopRoute(router, "/discover/listening");
      return;
    case "concept_vip":
      await pushDesktopRoute(router, "/concept-vip");
      return;
    case "cloud_music":
      await pushDesktopRoute(router, "/cloud");
      return;
    case "playlist_square":
      await pushDesktopRoute(router, "/playlist");
      return;
    case "cloud_music_submission":
      await pushDesktopRoute(router, {
        path: "/cloud/submit",
        query: { tab: tab === "history" ? "history" : "submit" },
      });
      return;
    case "credential_contribution":
      await pushDesktopRoute(
        router,
        tab ? { path: "/credential-contribution", query: { tab } } : "/credential-contribution",
      );
      return;
    case "favorites":
    case "favorites_management":
      await pushDesktopRoute(router, { path: "/favorite", query: { tab: "songs" } });
      return;
    case "favorite_playlists":
      await pushDesktopRoute(router, { path: "/favorite", query: { tab: "playlists" } });
      return;
    case "favorite_artists":
      await pushDesktopRoute(router, { path: "/favorite", query: { tab: "artists" } });
      return;
    case "audio_analysis":
      await pushDesktopRoute(router, "/audio-analysis-lab");
      return;
    case "settings":
      await pushDesktopRoute(router, "/setting");
      return;
    case "announcements":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "about", anchor: "announcements" } });
      return;
    case "about":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "about" } });
      return;
    case "playback_settings":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "playback" } });
      return;
    case "download_settings":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "download" } });
      return;
    case "appearance_settings":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "appearance" } });
      return;
    case "player_settings":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "lyric", scene: "player" } });
      return;
    case "lyric_settings":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "lyric" } });
      return;
    case "lyric_color_presets":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "lyric", anchor: "player-presets" } });
      return;
    case "player_theme":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "lyric", anchor: "player-theme-mode" } });
      return;
    case "cache_management":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "storage" } });
      return;
    case "cached_songs":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "storage", anchor: "storage-summary" } });
      return;
    case "local_music_scan":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "storage", anchor: "scan-path" } });
      return;
    case "data_management":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "data" } });
      return;
    case "favorites_sync":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "account", anchor: "account-sync" } });
      return;
    case "third_party_accounts":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "account", anchor: "third-party" } });
      return;
    case "labs_settings":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "lab" } });
      return;
    case "diagnostics_settings":
    case "log_center":
      await pushDesktopRoute(router, { path: "/setting", query: { tab: "lab", anchor: "logs" } });
      return;
    default:
      throw new ProtocolError("UNSUPPORTED_PLATFORM", "当前平台不支持该页面");
  }
}
