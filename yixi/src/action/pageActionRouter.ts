import type { RouteLocationRaw, Router } from "vue-router";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useFeedbackDialog } from "@/composables/useFeedbackDialog";
import { useFeedbackHistoryDialog } from "@/composables/useFeedbackHistoryDialog";
import { useFeedbackLoginGate } from "@/composables/useFeedbackLoginGate";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { useCommonStore } from "@/store/commonStore";
import { useEqualizerStore } from "@/store/equalizerStore";
import { useImStore } from "@/store/im";
import { useNotificationStore } from "@/store/notifications";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { useUserStore } from "@/store/user";
import { useActionDialogs } from "./actionDialogs";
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
  const runtimeConfig = useRuntimeConfigStore();
  const login = () => useAccountLoginDialog().openAccountLogin();

  switch (page) {
    case "redemption":
      if (!runtimeConfig.guardModule("redemption")) return;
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
    case "edit_profile":
      if (useUserStore().isLogin) {
        await pushDesktopRoute(router, "/user/editProfile");
      } else {
        login();
      }
      return;
    case "feedback":
      if (!runtimeConfig.guardModule("feedback")) return;
      useFeedbackDialog().openFeedbackDialog("bug");
      return;
    case "feedback_history":
      useFeedbackLoginGate().requireLogin(() => {
        useFeedbackHistoryDialog().openFeedbackHistory();
      });
      return;
    case "audio_effects":
    case "basic_audio_effects":
    case "advanced_audio_effects":
    case "audio_effect_peq":
    case "audio_effect_tone":
    case "audio_effect_spatial":
    case "audio_effect_reverb":
    case "audio_effect_output":
    case "audio_effect_presets":
      useEqualizerStore().openModal();
      return;
    case "home":
      if (tab === "cloud") {
        if (!runtimeConfig.guardModule("cloud_music")) return;
        await pushDesktopRoute(router, "/cloud");
      } else if (tab === "playlist_square") {
        await pushDesktopRoute(router, "/playlist");
      } else if (tab === "ranking") {
        await pushDesktopRoute(router, "/ranking");
      } else {
        await pushDesktopRoute(router, "/");
      }
      return;
    case "ranking":
      await pushDesktopRoute(router, "/ranking");
      return;
    case "discover":
      if (tab === "checkin" && !runtimeConfig.guardModule("checkin")) return;
      await pushDesktopRoute(router, tab ? { path: "/discover", query: { tab } } : "/discover");
      return;
    case "checkin":
      if (!runtimeConfig.guardModule("checkin")) return;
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
      if (!useUserStore().isLogin) {
        window.$message?.warning?.("请先登录后使用");
        login();
        return;
      }
      if (!runtimeConfig.guardModule("kl_auto")) return;
      await pushDesktopRoute(router, "/concept-vip");
      return;
    case "cloud_music":
      if (!runtimeConfig.guardModule("cloud_music")) return;
      await pushDesktopRoute(router, "/cloud");
      return;
    case "playlist_square":
    case "playlist_explore":
      await pushDesktopRoute(router, "/playlist");
      return;
    case "recommend_playlists":
      await pushDesktopRoute(router, "/recommend/playlists");
      return;
    case "recommend_songs":
      await pushDesktopRoute(router, "/recommend/songs");
      return;
    case "kg_account":
      await pushDesktopRoute(router, "/kg");
      return;
    case "wy_account":
      await pushDesktopRoute(router, "/wy");
      return;
    case "cloud_music_submission":
      if (!runtimeConfig.guardModule("cloud_music")) return;
      await pushDesktopRoute(router, {
        path: "/cloud/submit",
        query: { tab: tab === "history" ? "history" : "submit" },
      });
      return;
    case "credential_contribution":
      if (!runtimeConfig.guardModule("firefly")) return;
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
    case "dev_debug":
      if (!import.meta.env.DEV) {
        throw new ProtocolError("UNSUPPORTED_PLATFORM", "仅开发模式支持调试页面");
      }
      await pushDesktopRoute(router, "/debugger");
      return;
    case "settings":
      useSettingsDialog().openSettingsDialog();
      return;
    case "account_settings":
      useSettingsDialog().openSettingsDialog({ group: "account" });
      return;
    case "announcements":
      useSettingsDialog().openSettingsDialog({ group: "about", anchor: "announcements" });
      return;
    case "notifications":
      if (useUserStore().isLogin) {
        void useNotificationStore().openDrawer();
      } else {
        login();
      }
      return;
    case "contact_author":
      if (!runtimeConfig.guardModule("contact_author")) return;
      if (useUserStore().isLogin) {
        void useImStore().openImModal();
      } else {
        login();
      }
      return;
    case "lan_link":
      useActionDialogs().openLanLink();
      return;
    case "custom_source":
      if (!runtimeConfig.guardModule("custom_source")) return;
      useSettingsDialog().openSettingsDialog({ group: "lab", anchor: "custom-source" });
      return;
    case "about":
      useSettingsDialog().openSettingsDialog({ group: "about" });
      return;
    case "playback_settings":
      useSettingsDialog().openSettingsDialog({ group: "playback" });
      return;
    case "download_settings":
      useSettingsDialog().openSettingsDialog({ group: "download" });
      return;
    case "appearance_settings":
      useSettingsDialog().openSettingsDialog({ group: "appearance" });
      return;
    case "player_settings":
      useSettingsDialog().openSettingsDialog({ group: "lyric", scene: "player" });
      return;
    case "lyric_settings":
      useSettingsDialog().openSettingsDialog({ group: "lyric" });
      return;
    case "desktop_lyric_settings":
      useSettingsDialog().openSettingsDialog({ group: "lyric", scene: "desktop" });
      return;
    case "playerbar_lyric_settings":
      useSettingsDialog().openSettingsDialog({ group: "lyric", scene: "playerbar" });
      return;
    case "lyric_color_presets":
      useSettingsDialog().openSettingsDialog({ group: "lyric", anchor: "player-presets" });
      return;
    case "player_theme":
      useSettingsDialog().openSettingsDialog({
        group: "appearance",
        appearanceTab: "player",
        anchor: "player-theme-presets",
      });
      return;
    case "shortcut_settings":
      useSettingsDialog().openSettingsDialog({ group: "shortcut" });
      return;
    case "cache_management":
      useSettingsDialog().openSettingsDialog({ group: "storage" });
      return;
    case "cached_songs":
      useActionDialogs().openMediaCacheSongs();
      return;
    case "local_music_scan":
      useSettingsDialog().openSettingsDialog({ group: "storage", anchor: "scan-path" });
      return;
    case "data_management":
      useSettingsDialog().openSettingsDialog({ group: "storage", anchor: "backup" });
      return;
    case "favorites_sync":
      useSettingsDialog().openSettingsDialog({ group: "account", anchor: "account-sync" });
      return;
    case "third_party_accounts":
      useSettingsDialog().openSettingsDialog({ group: "account", anchor: "third-party" });
      return;
    case "labs_settings":
      useSettingsDialog().openSettingsDialog({ group: "lab" });
      return;
    case "diagnostics_settings":
    case "log_center":
      useSettingsDialog().openSettingsDialog({ group: "lab", anchor: "logs" });
      return;
    default:
      throw new ProtocolError("UNSUPPORTED_PLATFORM", "当前平台不支持该页面");
  }
}
