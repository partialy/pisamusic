<template>
  <n-config-provider
    :theme="themeStore.naiveTheme"
    :theme-overrides="themeStore.naiveThemeOverrides">
    <div class="app-root-shell">
      <!-- 焕新主题模式：全局光学 SVG 滤镜（业务界面或主播放器任一开启即挂载） -->
      <RefreshedGlassFilterDefs
        v-if="!lowPowerStore.active && (themeStore.isRefreshedMode || (showPlayer && themeStore.isMainPlayerRefreshed))"
      />
      <RefreshedAppBackdrop v-if="!lowPowerStore.active && themeStore.isRefreshedMode" />
      <RefreshedUpperWeather
        v-if="!lowPowerStore.active && themeStore.isRefreshedMode && !showPlayer"
      />
      <!-- 全屏覆盖背景层：铺满整个窗口（包含底部播放器 bar） -->
      <div
        v-if="!lowPowerStore.active && themeStore.backgroundMode === 'image' && themeStore.backgroundImage"
        class="app-full-bg-layer"
      />
      <!-- 极轻薄通透的微遮罩 -->
      <div
        v-if="!lowPowerStore.active && themeStore.backgroundMode === 'image'"
        class="app-full-bg-overlay"
      />

      <n-notification-provider>
        <n-message-provider>
          <n-modal-provider>
            <div v-if="!lowPowerStore.active" class="app-content-wrapper">
              <div
                v-show="!mainStageHidden"
                class="app-main-stage"
                :class="{
                  'is-stage-transitioning': stageTransitioning,
                  'is-player-receded': stageReceded,
                }"
              >
                <router-view v-slot="{ Component }">
                  <component :is="Component" />
                </router-view>
              </div>
              <PlayerBar
                v-show="!mainStageHidden"
                class="player-bar"
                :class="{ 'is-bar-inert': stageReceded }"
              ></PlayerBar>
              <StartupBrandSplash />
              <Transition
                name="player-slide"
                @after-enter="handlePlayerAfterEnter"
                @enter-cancelled="handlePlayerEnterCancelled"
                @after-leave="handlePlayerAfterLeave"
              >
                <MainPlayer v-if="showPlayer" class="player" />
              </Transition>
              <EqualizerModal v-if="equalizerMounted" />
              <ArtistPickerModal />
              <AppDialogHost />
              <RenderPerfHud v-if="themeStore.perfPanelEnabled" />
            </div>
            <ImportUnassociatedLibrary :logged-in="userStore.isLogin" auto-prompt :show-entry="false" />
            <GuestPlaybackQuotaModal />
            <AppDirectMessagePopup :ready="directMessageReady" :online="directMessageOnline" />
            <AppFeedbackReplyPopup :ready="directMessageReady" :online="directMessageOnline" />
            <AboutFeedbackHistoryDialog v-model:show="feedbackHistoryVisible" />
            <PmImageEditorModal />
            <ImChatModal />
            <ImImageViewerModal />
            <NotificationCenterDrawer />
          </n-modal-provider>
        </n-message-provider>
      </n-notification-provider>
    </div>
  </n-config-provider>
</template>

<script setup lang="ts">
import {
  NConfigProvider,
  NNotificationProvider,
  NModalProvider,
  NMessageProvider,
  NButton,
} from "naive-ui";
import { defineAsyncComponent, h, nextTick, onBeforeUnmount, ref, Transition, watch, watchEffect } from "vue";
import { useRouter } from "vue-router";
import PlayerBar from "./components/player/PlayerBar.vue";
import GuestPlaybackQuotaModal from "./components/player/GuestPlaybackQuotaModal.vue";

const RefreshedGlassFilterDefs = defineAsyncComponent(
  () => import("./components/theme/RefreshedGlassFilterDefs.vue")
);
const RefreshedAppBackdrop = defineAsyncComponent(
  () => import("./components/theme/RefreshedAppBackdrop.vue")
);
const RefreshedUpperWeather = defineAsyncComponent(
  () => import("./components/theme/RefreshedUpperWeather.vue")
);
const RenderPerfHud = defineAsyncComponent(
  () => import("./components/common/RenderPerfHud.vue")
);
const MainPlayer = defineAsyncComponent(() => import("./components/player/MainPlayer.vue"));
const EqualizerModal = defineAsyncComponent(() => import("./components/equalizer/EqualizerModal.vue"));
const ArtistPickerModal = defineAsyncComponent(() => import("./components/artist/ArtistPickerModal.vue"));
const ImportUnassociatedLibrary = defineAsyncComponent(
  () => import("./components/setting/sync/ImportUnassociatedLibrary.vue")
);
const AppDirectMessagePopup = defineAsyncComponent(
  () => import("./components/directMessage/AppDirectMessagePopup.vue")
);
const AppFeedbackReplyPopup = defineAsyncComponent(
  () => import("./components/feedback/AppFeedbackReplyPopup.vue")
);
const AboutFeedbackHistoryDialog = defineAsyncComponent(
  () => import("./components/about/AboutFeedbackHistoryDialog.vue")
);
const PmImageEditorModal = defineAsyncComponent(
  () => import("./components/imageEditor/PmImageEditorModal.vue")
);
const ImChatModal = defineAsyncComponent(
  () => import("./components/im/ImChatModal.vue")
);
const ImImageViewerModal = defineAsyncComponent(
  () => import("./components/im/ImImageViewerModal.vue")
);
const NotificationCenterDrawer = defineAsyncComponent(
  () => import("./components/notifications/NotificationCenterDrawer.vue")
);

import {
  useCommonStore,
  useCollectStore,
  useFavoriteArtistsStore,
  useAudioStore,
  useEqualizerStore,
  useImStore,
  useNotificationStore,
  useLyricFontStore,
  useLowPowerStore,
  useLyricStore,
  useMineLibraryStore,
  useRuntimeConfigStore,
  useSettingStore,
  useShortcutStore,
  useSidebarMenuStore,
  useThemeStore,
  useUserStore,
} from "./store";
import { storeToRefs } from "pinia";
import {
  dialog,
  notification,
  modal,
  loadingBar,
} from "./utils/common/message";
import electronAPI from "./utils/electron";
import { discreteThemeConfig } from "./theme/discreteTheme";
import { getColorFromUrl, getSongCover } from "./utils/common";
import { message } from "./utils/pure/message";
import { normalizeSong } from "./utils/song";
import { setupPlaybackBridge, usePlaybackCommands } from "./listenTogether/playbackCommands";
import { normalizeReleaseNotes, normalizeVersionLabel } from "./utils/updaterNotes";
import {
  requestBackupUpdateDownload,
  requestUpdateDownload,
  syncUpdateDownloadMessage,
  updateDownloadPending,
  updateDownloadRoute,
} from "./utils/updaterDownload";
import { openSharedMediaDetail } from "./share/mediaDetailRoute";
import { executeDesktopAction } from "./action/desktopDispatcher";
import { listeningPlaybackAdapter } from "./listening/listeningPlaybackAdapter";
import { setupDesktopLyricBridge } from "./desktopLyric/desktopLyricBridge";
import { setupLyricPlaybackBridge } from "./desktopLyric/lyricPlaybackBridge";
import AppDialogHost from "./components/common/AppDialogHost.vue";
import StartupBrandSplash from "./components/common/StartupBrandSplash.vue";
import { useFeedbackHistoryDialog } from "./composables/useFeedbackHistoryDialog";
import { useSettingsDialog } from "./composables/useSettingsDialog";
import { useStartupBrandTransition } from "./composables/useStartupBrandTransition";
import type { ConceptVipCheckinCompletedPayload } from "./types/conceptVip";
const player = useAudioStore();
const commonStore = useCommonStore();
const collector = useCollectStore();
const favoriteArtistsStore = useFavoriteArtistsStore();
const equalizerStore = useEqualizerStore();
const equalizerMounted = ref(false);
watch(
  () => equalizerStore.showModal,
  (show) => {
    if (show) equalizerMounted.value = true;
  },
  { immediate: true }
);
const lowPowerStore = useLowPowerStore();
const lyric = useLyricStore();
const mineLibrary = useMineLibraryStore();
const runtimeConfig = useRuntimeConfigStore();
const themeStore = useThemeStore();
// 与主 ConfigProvider 使用同一份响应式主题，已打开的动态弹窗也即时更新。
watchEffect(() => {
  discreteThemeConfig.value = {
    theme: themeStore.naiveTheme,
    themeOverrides: themeStore.naiveThemeOverrides,
  };
});
const shortcutStore = useShortcutStore();
const settingStore = useSettingStore();
const sidebarMenuStore = useSidebarMenuStore();
const userStore = useUserStore();
const imStore = useImStore();
const notificationStore = useNotificationStore();
const lyricFontStore = useLyricFontStore();
const router = useRouter();
const directMessageReady = ref(false);
const { historyVisible: feedbackHistoryVisible } = useFeedbackHistoryDialog();
const directMessageOnline = ref(false);
watch(() => runtimeConfig.localMode, local => { directMessageOnline.value = !local; });
watch(
  [directMessageReady, () => userStore.isLogin, () => userStore.userInfo.id, directMessageOnline],
  ([ready, loggedIn, userId, online]) => {
    if (!ready) return;
    void imStore.initForUser(loggedIn, userId, online);
    void notificationStore.initForUser(loggedIn, userId, online);
  },
);
// 初始化
commonStore.hidePlayer();

const { showPlayer } = storeToRefs(commonStore);

// 主界面与迷你播放器过渡状态机：
// - 打开主播放器：主界面与底栏同步缩放到 0.95x，待主播放器滑入动画结束后再 display:none 隐藏；
// - 关闭主播放器：先以 0.95x 恢复显示在底层，下一帧平滑放大回 1x，与主播放器滑出同步。
const mainStageHidden = ref(false);
const stageReceded = ref(false);
const stageTransitioning = ref(false);
let stageRaf1: number | null = null;
let stageRaf2: number | null = null;
let stageSettleTimer: ReturnType<typeof setTimeout> | null = null;

function clearStageTimers() {
  if (stageRaf1 !== null) {
    cancelAnimationFrame(stageRaf1);
    stageRaf1 = null;
  }
  if (stageRaf2 !== null) {
    cancelAnimationFrame(stageRaf2);
    stageRaf2 = null;
  }
  if (stageSettleTimer !== null) {
    clearTimeout(stageSettleTimer);
    stageSettleTimer = null;
  }
}

watch(showPlayer, (open) => {
  clearStageTimers();
  if (open) {
    mainStageHidden.value = false;
    stageTransitioning.value = true;
    stageReceded.value = true;
    // 兜底：若 reduced-motion 或异步首帧跳过动画事件，仍能按时隐藏主界面
    stageSettleTimer = setTimeout(() => {
      stageSettleTimer = null;
      if (showPlayer.value) {
        mainStageHidden.value = true;
        stageTransitioning.value = false;
      }
    }, 700);
  } else {
    stageTransitioning.value = true;
    stageReceded.value = true;
    mainStageHidden.value = false;
    void nextTick(() => {
      stageRaf1 = requestAnimationFrame(() => {
        stageRaf1 = null;
        stageRaf2 = requestAnimationFrame(() => {
          stageRaf2 = null;
          if (!showPlayer.value) {
            stageReceded.value = false;
          }
        });
      });
    });
    stageSettleTimer = setTimeout(() => {
      stageSettleTimer = null;
      if (!showPlayer.value) {
        stageReceded.value = false;
        stageTransitioning.value = false;
      }
    }, 700);
  }
});

function handlePlayerAfterEnter() {
  clearStageTimers();
  if (showPlayer.value) {
    mainStageHidden.value = true;
    stageTransitioning.value = false;
  }
}

function handlePlayerEnterCancelled() {
  clearStageTimers();
  if (!showPlayer.value) {
    mainStageHidden.value = false;
    stageReceded.value = false;
    stageTransitioning.value = false;
  }
}

function handlePlayerAfterLeave() {
  clearStageTimers();
  if (!showPlayer.value) {
    mainStageHidden.value = false;
    stageReceded.value = false;
    stageTransitioning.value = false;
  }
}

function setupListeners() {
  const { currentSong } = storeToRefs(player);
  const { followSongAccent } = storeToRefs(themeStore);
  // 托盘/桌面歌词的媒体控制统一走播放命令层，一起听模式下服从房间状态
  const playbackCommands = usePlaybackCommands();
  setupPlaybackBridge();
  electronAPI.onMediaControl(
    async (action: "play" | "pause" | "next" | "prev") => {
      switch (action) {
        case "play":
          playbackCommands.setPlaying(true);
          break;
        case "pause":
          playbackCommands.setPlaying(false);
          break;
        case "next":
          playbackCommands.next();
          break;
        case "prev":
          playbackCommands.prev();
          break;
      }
    }
  );

  disposeLyricPlaybackBridge = setupLyricPlaybackBridge();
  disposeDesktopLyricBridge = setupDesktopLyricBridge();
  handleWindowOnline = () => {
    void electronAPI.notifySyncNetworkOnline?.();
  };
  window.addEventListener("online", handleWindowOnline);
  stopWebHostActionListener = electronAPI.onWebHostAction(async id=>{
    try {
      const uri=await electronAPI.claimWebHostAction(id);
      if(uri)electronAPI.finishWebHostAction(id,await executeDesktopAction(uri,router));
    }catch{electronAPI.finishWebHostAction(id,{success:false,code:"EXECUTION_FAILED",message:"动作执行失败"});}
  });
  stopRouteSettingsListener =
    electronAPI.onRouteSettings?.(() => {
      useSettingsDialog().openSettingsDialog();
    }) ?? null;
  setupConceptVipListeners();

  watch(
    [() => currentSong.value, followSongAccent, () => lowPowerStore.active],
    ([newSong, enabled, isLowPower]) => {
      if (newSong) {
        const coverUrl = getSongCover(newSong);
        if (enabled && !isLowPower && coverUrl) {
          void getColorFromUrl(coverUrl).then((color) => {
            void themeStore.setAccentColor(color);
          });
        }
        electronAPI.changeCurrentSong(normalizeSong(newSong));
      } else {
        // void themeStore.setAccentColor('#2897ff');
        electronAPI.changeCurrentSong(null);
      }
    },
    {
      deep: true,
      immediate: true,
    }
  );
}

let stopShareInviteListener: (() => void) | null = null;
let stopWebHostActionListener: (()=>void)|null = null;
let stopRouteSettingsListener: (() => void) | null = null;
let stopConceptVipCompletedListener: (() => void) | null = null;
let stopConceptVipOpenPageListener: (() => void) | null = null;
let handleConceptVipVisibilityChange: (() => void) | null = null;
let pendingConceptVipCompleted: ConceptVipCheckinCompletedPayload | null = null;
let disposeDesktopLyricBridge: (() => void) | null = null;
let disposeLyricPlaybackBridge: (() => void) | null = null;
let handleWindowOnline: (() => void) | null = null;

function openConceptVipPage() {
  commonStore.hidePlayer();
  void router.push({ name: "ConceptVip" });
}

function showConceptVipCompletedCard(payload: ConceptVipCheckinCompletedPayload) {
  const results = payload.results;
  if (!results.length) return;
  const ok = results.filter((r) => r.success).length;
  const fail = results.length - ok;
  const summary =
    fail === 0
      ? `领取完成：全部成功（${ok}/${results.length}）`
      : ok === 0
        ? `领取完成：全部失败（0/${results.length}）`
        : `领取完成：成功 ${ok}/${results.length} 个账号`;
  const first = results[0];
  const detail =
    results.length === 1 && first
      ? `${first.nickname}：${first.error || (first.vipEndTime ? `VIP 至 ${first.vipEndTime}` : "点击查看日志")}`
      : fail === 0 && first?.vipEndTime
        ? `${first.nickname} 等 ${results.length} 个账号已领，VIP 至 ${first.vipEndTime}`
        : summary;
  const notifyFn = fail === 0 ? window.$notification.success : window.$notification.warning;
  const instance = notifyFn({
    title: "KLAUTO",
    content: () =>
      h("div", { style: "display: grid; gap: 4px;" }, [
        h("div", { style: "font-weight: 600;" }, summary),
        detail !== summary
          ? h("div", { style: "font-size: 12px; opacity: 0.85;" }, detail)
          : null,
      ]),
    duration: 6000,
    action: () =>
      h(
        NButton,
        {
          size: "small",
          type: "primary",
          onClick: () => {
            instance?.destroy?.();
            openConceptVipPage();
          },
        },
        { default: () => "查看日志" },
      ),
  });
}

function setupConceptVipListeners() {
  stopConceptVipCompletedListener?.();
  stopConceptVipOpenPageListener?.();
  if (handleConceptVipVisibilityChange) {
    document.removeEventListener("visibilitychange", handleConceptVipVisibilityChange);
  }
  stopConceptVipCompletedListener =
    electronAPI.onConceptVipCheckinCompleted?.((payload) => {
      if (document.visibilityState === "visible") {
        pendingConceptVipCompleted = null;
        showConceptVipCompletedCard(payload);
      } else if (payload.allowHiddenFallback) {
        pendingConceptVipCompleted = payload;
      } else {
        pendingConceptVipCompleted = null;
      }
    }) ?? null;
  stopConceptVipOpenPageListener =
    electronAPI.onConceptVipOpenPage?.(() => {
      openConceptVipPage();
    }) ?? null;
  handleConceptVipVisibilityChange = () => {
    if (document.visibilityState === "visible" && pendingConceptVipCompleted) {
      const queued = pendingConceptVipCompleted;
      pendingConceptVipCompleted = null;
      showConceptVipCompletedCard(queued);
    }
  };
  document.addEventListener("visibilitychange", handleConceptVipVisibilityChange);
}

function setupUpdaterNotifications() {
  let lastNotifiedAvailableKey = "";
  let availableNotification: ReturnType<typeof notification.info> | undefined;

  const renderAvailableContent = (versionLabel: string, notes: string, backupAvailable: boolean) =>
    h("div", { style: "display: grid; gap: 6px;" }, [
      h("div", { style: "font-weight: 600;" }, `新版本 v${versionLabel} 已可用`),
      ...(backupAvailable
        ? [
            h(
              "div",
              {
                style: "font-size: 11.5px; line-height: 1.5; opacity: 0.72;",
              },
              "主线路采用海外存储节点，部分用户可能下载较慢。若更新较慢，点击“加速下载”按钮。",
            ),
          ]
        : []),
      h(
        "div",
        {
          style:
            "white-space: pre-wrap; max-height: 150px; overflow-y: auto; font-size: 12px; line-height: 1.55; opacity: 0.88;",
        },
        notes,
      ),
    ]);

  electronAPI.onUpdaterState?.((state) => {
    syncUpdateDownloadMessage(state);
    if (state.status === "available") {
      if (state.manual) return;
      const versionLabel = normalizeVersionLabel(state.updateInfo?.version);
      const notes = normalizeReleaseNotes(state.updateInfo?.releaseNotes);
      const backupAvailable = Boolean(state.backupDownloadAvailable);
      const notifyKey = `${versionLabel}:${notes}:${state.simulated ? "sim" : "real"}:${backupAvailable ? "1" : "0"}`;
      if (notifyKey === lastNotifiedAvailableKey) return;
      lastNotifiedAvailableKey = notifyKey;

      if (state.simulated) {
        window.$notification.info({
          title: `发现新版本 v${versionLabel}`,
          content: () => renderAvailableContent(versionLabel, notes, backupAvailable),
          duration: 10000,
        });
        return;
      }
      availableNotification?.destroy();
      availableNotification = window.$notification.info({
        title: state.forceUpdate ? `发现必须更新版本 v${versionLabel}` : `发现新版本 v${versionLabel}`,
        content: () => renderAvailableContent(versionLabel, notes, backupAvailable),
        duration: state.forceUpdate ? 0 : 10000,
        action: () =>
          h("div", { style: "display: flex; align-items: center; gap: 8px; flex-wrap: wrap;" }, [
            h(
              NButton,
              {
                size: "small",
                type: "primary",
                loading: updateDownloadPending.value && updateDownloadRoute.value !== "backup",
                disabled: updateDownloadPending.value,
                onClick: () => void requestUpdateDownload(),
              },
              { default: () => "下载更新" },
            ),
            ...(backupAvailable
              ? [
                  h(
                    NButton,
                    {
                      size: "small",
                      strong: true,
                      style:
                        "background: linear-gradient(135deg, #34d399 0%, #059669 100%); color: #fff; border: none;",
                      loading: updateDownloadPending.value && updateDownloadRoute.value === "backup",
                      disabled: updateDownloadPending.value && updateDownloadRoute.value === "backup",
                      onClick: () => void requestBackupUpdateDownload(),
                    },
                    { default: () => "加速下载" },
                  ),
                ]
              : []),
          ]),
      });
    } else if (state.status === "downloaded") {
      availableNotification?.destroy();
      availableNotification = undefined;
      const versionLabel = normalizeVersionLabel(state.updateInfo?.version);
      window.$notification.success({
        title: versionLabel !== "-" ? `新版本 v${versionLabel} 下载完成` : "更新下载完成",
        content: "重启应用后将安装新版本",
        duration: state.forceUpdate ? 0 : 10000,
        action: () =>
          h(
            NButton,
            {
              size: "small",
              type: "primary",
              onClick: () => void electronAPI.quitAndInstallUpdate?.(),
            },
            { default: () => "立即重启安装" },
          ),
      });
    } else if (state.status === "error") {
      if (updateDownloadPending.value) {
        availableNotification?.destroy();
        availableNotification = undefined;
      } else if (state.manual) {
        window.$notification.warning({
          title: "检查更新失败",
          content: state.error || "请稍后重试",
          duration: 5000,
        });
      }
    } else if (state.status === "disabled" && state.manual) {
      window.$notification.info({
        title: "无法检查更新",
        content: state.error || "当前环境不支持自动更新",
        duration: 4000,
      });
    }
  });
}

function setupShareInviteListener() {
  if (stopShareInviteListener) return;
  stopShareInviteListener = electronAPI.onExternalShareInvite?.((invite) => {
    if (!invite?.uuid) return;
    void openSharedMediaDetail(router, invite.uuid);
  }) ?? null;
}

let stopRequestCacheNotice: (() => void) | undefined;
function setUpWindow() {
  stopRequestCacheNotice?.();
  stopRequestCacheNotice = electronAPI.onRequestCacheStale?.(() => message.warning("网络暂时不可用，已显示历史缓存"));
  window.$message = message;
  window.$notification = notification;
  window.$modal = modal;
  window.$dialog = dialog;
  window.$loadingBar = loadingBar;
  window.$mainServer = "";
}

let t: NodeJS.Timeout;
function setupAutoSaver() {
  t = setInterval(() => {
    player.saveState();
    if (collector.changed) {
      collector.save();
    }
  }, 1000 * 60 * 10);
}

function scheduleDeferredStartupTasks() {
  setTimeout(() => {
    void Promise.allSettled([
      collector.initStore(),
      favoriteArtistsStore.initStore(),
      mineLibrary.init(),
      shortcutStore.init(),
      sidebarMenuStore.load(),
    ]).then((results) => {
      results.forEach((result, index) => {
        if (result.status === "fulfilled") return;
        void electronAPI.reportError(result.reason, {
          scope: "startup",
          action: "deferredStartupTasks",
          taskIndex: index,
        });
      });
      // load() 内已自启动；此处幂等兜底，确保规则红点时钟运行
      sidebarMenuStore.startBadgeClock();
    });
    listeningPlaybackAdapter.sync(player.currentSong, player.isPlaying, player.duration * 1000);
    directMessageReady.value = true;
  }, 0);
}

async function bootstrapApp() {
  try {
    setUpWindow();
    setupListeners();
    setupUpdaterNotifications();
    setupShareInviteListener();
    setupAutoSaver();
    lyric.loadSetting();
    const startupServiceState = await electronAPI.getStartupServiceState?.();
    const isLocalMode = Boolean(startupServiceState?.localMode);
    directMessageOnline.value = !isLocalMode;
    if (startupServiceState?.accountBanMessage) window.$message.error(startupServiceState.accountBanMessage);
    if (isLocalMode) {
      window.$notification.warning({
        title: "服务不可用",
        content: "已进入本地模式，在线功能暂不可用",
        duration: 5000,
      });
    }

    // 首屏关键路径仅同步必要视觉、端点缓存、账号快照与播放状态，其余库初始化移至显窗后异步执行。
    const results = await Promise.allSettled([
      lowPowerStore.initialize(),
      lyricFontStore.init(),
      settingStore.initBasicSetting(),
      themeStore.init(),
      runtimeConfig.refresh(false),
      userStore.init(isLocalMode),
      player.loadState(),
    ]);

    results.forEach((result, index) => {
      if (result.status === "fulfilled") return;
      void electronAPI.reportError(result.reason, {
        scope: "startup",
        action: "bootstrapApp",
        taskIndex: index,
      });
    });
  } catch (error) {
    void electronAPI.reportError(error, {
      scope: "startup",
      action: "bootstrapApp",
    });
  } finally {
    electronAPI.notifyStartupReady?.();
    scheduleDeferredStartupTasks();
  }
}

const { initStartupWindowRevealWatch, disposeStartupWindowRevealWatch } = useStartupBrandTransition();
initStartupWindowRevealWatch();
void bootstrapApp();

// 离开页面保存数据
onBeforeUnmount(() => {
  stopRequestCacheNotice?.();
  disposeStartupWindowRevealWatch();
  disposeDesktopLyricBridge?.();
  disposeLyricPlaybackBridge?.();
  stopWebHostActionListener?.();
  stopRouteSettingsListener?.();
  stopConceptVipCompletedListener?.();
  stopConceptVipOpenPageListener?.();
  if (handleConceptVipVisibilityChange) {
    document.removeEventListener("visibilitychange", handleConceptVipVisibilityChange);
    handleConceptVipVisibilityChange = null;
  }
  pendingConceptVipCompleted = null;
  lowPowerStore.dispose();
  listeningPlaybackAdapter.sync(null, false, 0);

  player.saveState();
  collector.save();
  themeStore.dispose();
  shortcutStore.dispose();
  imStore.dispose();
  stopShareInviteListener?.();
  sidebarMenuStore.stopBadgeClock();
  if (handleWindowOnline) {
    window.removeEventListener("online", handleWindowOnline);
    handleWindowOnline = null;
  }
  clearStageTimers();
  clearInterval(t);
});
</script>

<style src="./css/animation.css"></style>
<style scoped lang="scss">
.app-root-shell {
  position: relative;
  width: 100vw;
  height: 100vh;
  overflow: hidden;
  background: var(--surface-app);
  transition: background-color 0.3s ease;
}

.app-full-bg-layer {
  position: fixed;
  inset: -24px;
  z-index: 0;
  background-size: cover;
  background-position: center;
  background-repeat: no-repeat;
  background-image: var(--app-bg-image);
  filter: blur(var(--app-bg-blur-px, 0px)) brightness(var(--app-bg-brightness-factor, 1));
  pointer-events: none;
  transform: scale(1.05);
  transition: background-image 0.3s ease, filter 0.1s ease;
}

.app-full-bg-overlay {
  position: fixed;
  inset: 0;
  z-index: 1;
  pointer-events: none;
  background: var(--app-image-overlay, transparent);
}

.app-content-wrapper {
  position: relative;
  z-index: 2;
  width: 100%;
  height: 100%;
}

.app-main-stage {
  position: relative;
  z-index: 1;
  width: 100%;
  height: 100%;
  transform-origin: center center;
  transition: transform 0.45s cubic-bezier(0.22, 1, 0.36, 1),
    opacity 0.45s cubic-bezier(0.22, 1, 0.36, 1);
}

.app-main-stage.is-stage-transitioning {
  will-change: transform, opacity;
}

.app-main-stage.is-player-receded {
  transform: scale(0.95);
  opacity: 0.72;
  pointer-events: none;
}

.player-bar {
  position: fixed;
  display: flex;
  bottom: 0;
  left: 0;
  width: 100%;
  z-index: 99;
}

.player-bar.is-bar-inert {
  pointer-events: none;
}

@keyframes slide-up {
  0% {
    transform: translateY(100%);
  }

  100% {
    transform: translateY(0);
  }
}

@keyframes slide-down {
  0% {
    transform: translateY(0);
  }

  100% {
    transform: translateY(100%);
  }
}

.player-slide-leave-active {
  animation: slide-down 0.45s cubic-bezier(0.22, 1, 0.36, 1);
}

.player-slide-enter-active {
  animation: slide-up 0.45s cubic-bezier(0.22, 1, 0.36, 1);
}

@media (prefers-reduced-motion: reduce) {
  .app-main-stage {
    transition: none;
  }

  .player-slide-leave-active,
  .player-slide-enter-active {
    animation: none;
  }
}
</style>
