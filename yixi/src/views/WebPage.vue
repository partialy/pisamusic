<template>
  <section class="web-host-page" :aria-label="pageTitle" :aria-busy="loading || retrying">
    <webview
      v-if="source"
      ref="page"
      class="web-host-webview"
      :class="{ 'is-loading': loading || failed }"
      :src="source"
      allowtransparency
      partition="pisa-webhost" />

    <div v-if="loading && !failed" class="web-host-status" role="status">
      <n-spin size="small" />
      <span>正在加载{{ pageTitle }}</span>
    </div>

    <WebViewErrorOverlay
      v-if="failed"
      :title="failureInfo.title"
      :detail="failureInfo.detail"
      :retrying="retrying"
      :show-back="Boolean(windowHistoryHasBack)"
      @retry="retryPage"
      @back="navigateBack" />
  </section>
</template>

<script setup lang="ts">
import { NSpin } from "naive-ui";
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import WebViewErrorOverlay from "@/components/common/WebViewErrorOverlay.vue";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import {
  registerWebHostBackHandler,
  setWebHostCanGoBack,
} from "@/composables/useWebHostNavigation";
import { useThemeStore } from "@/store/theme";
import type { WebHostThemeState } from "@/types/sidebarMenu";
import electronAPI from "@/utils/electron";
import { describeWebViewFailure, type WebViewFailureInfo } from "@/utils/webViewError";

type WebviewElement = HTMLElement & {
  canGoBack?: () => boolean;
  goBack?: () => void;
  reload?: () => void;
  loadURL?: (url: string) => Promise<void>;
  executeJavaScript?: (code: string) => Promise<unknown>;
};

defineOptions({ name: "WebPage" });

const route = useRoute();
const router = useRouter();
const themeStore = useThemeStore();
const { openAccountLogin } = useAccountLoginDialog();

const page = useTemplateRef<WebviewElement>("page");
const source = ref("");
const loading = ref(true);
const failed = ref(false);
const retrying = ref(false);
const crashed = ref(false);
const pendingAttemptFailed = ref(false);
const dynamicTitle = ref("");
const failureInfo = ref<WebViewFailureInfo>(describeWebViewFailure({}));
let loadGeneration = 0;
let activeLoadTimeout: number | null = null;

const windowHistoryHasBack = computed(() => Boolean(window.history.state?.back));

const targetUrl = computed(() => {
  const raw = route.query.url;
  return typeof raw === "string" ? raw.trim() : "";
});

const pageTitle = computed(() => {
  if (dynamicTitle.value) return dynamicTitle.value;
  const raw = route.query.title;
  return typeof raw === "string" && raw.trim() ? raw.trim() : "网页";
});

function clearActiveTimeout() {
  if (activeLoadTimeout !== null) {
    window.clearTimeout(activeLoadTimeout);
    activeLoadTimeout = null;
  }
}

function armLoadTimeout(generation: number) {
  clearActiveTimeout();
  activeLoadTimeout = window.setTimeout(() => {
    if (generation !== loadGeneration) return;
    showError({ kind: "timeout" });
  }, 20_000);
}

function buildHostThemePayload(): WebHostThemeState {
  const profile = themeStore.runtimeProfile;
  return {
    isDark: profile.surfaceScheme === "dark",
    surfaceScheme: profile.surfaceScheme,
    colorScheme: profile.colorScheme,
    backgroundMode: profile.backgroundMode,
    imageTone: profile.imageTone,
    accentColor: themeStore.accentColor,
  };
}

async function syncThemeToHost() {
  await electronAPI.syncWebHostTheme(buildHostThemePayload());
}

function syncBackAvailability(webview: WebviewElement | null) {
  if (!webview || typeof webview.canGoBack !== "function") {
    setWebHostCanGoBack(false);
    return;
  }
  try {
    setWebHostCanGoBack(webview.canGoBack());
  } catch {
    setWebHostCanGoBack(false);
  }
}

function showError(input: Parameters<typeof describeWebViewFailure>[0]) {
  clearActiveTimeout();
  pendingAttemptFailed.value = true;
  failureInfo.value = describeWebViewFailure(input);
  failed.value = true;
  retrying.value = false;
  loading.value = false;
  setWebHostCanGoBack(false);
  if (input.kind === "crash") {
    crashed.value = true;
    source.value = "";
  }
}

async function loadPage(keepOverlayForRetry = false) {
  const rawUrl = targetUrl.value;
  const generation = ++loadGeneration;
  clearActiveTimeout();
  pendingAttemptFailed.value = false;
  dynamicTitle.value = "";
  setWebHostCanGoBack(false);

  if (!keepOverlayForRetry) {
    failed.value = false;
    retrying.value = false;
    loading.value = true;
    source.value = "";
  }

  if (!rawUrl) {
    showError({ kind: "prepare", message: "未提供有效的网页地址" });
    return;
  }

  try {
    await syncThemeToHost();
    const prepared = await electronAPI.prepareWebHostPage(rawUrl);
    if (generation !== loadGeneration) return;
    crashed.value = false;
    source.value = prepared.url;
    armLoadTimeout(generation);
  } catch (error) {
    if (generation === loadGeneration) {
      showError({
        kind: "prepare",
        message: error instanceof Error ? error.message : "页面地址准备失败",
      });
    }
  }
}

async function retryPage() {
  if (retrying.value) return;
  const webview = page.value;
  if (webview && source.value && !crashed.value) {
    const generation = ++loadGeneration;
    retrying.value = true;
    pendingAttemptFailed.value = false;
    armLoadTimeout(generation);
    try {
      await syncThemeToHost();
      if (typeof webview.loadURL === "function") {
        await webview.loadURL(source.value);
      } else {
        webview.reload?.();
      }
      return;
    } catch {
      // 原位重载失败时继续走重新准备路径
    }
  }

  retrying.value = true;
  source.value = "";
  await nextTick();
  await loadPage(true);
}

function navigateBack() {
  if (window.history.state?.back) {
    router.back();
  } else {
    void router.push("/");
  }
}

watch(page, (webview, _, onCleanup) => {
  if (!webview) return;
  const handlers = new AbortController();
  const options = { signal: handlers.signal };

  webview.addEventListener("dom-ready", () => {
    void syncThemeToHost();
    syncBackAvailability(webview);
  }, options);
  webview.addEventListener("did-finish-load", () => {
    clearActiveTimeout();
    if (!pendingAttemptFailed.value) {
      failed.value = false;
      retrying.value = false;
      loading.value = false;
      void syncThemeToHost();
      syncBackAvailability(webview);
    }
  }, options);
  webview.addEventListener("did-fail-load", (event) => {
    const { isMainFrame, errorCode, errorDescription } = event as Event & {
      isMainFrame: boolean;
      errorCode: number;
      errorDescription?: string;
    };
    if (isMainFrame && errorCode !== -3) {
      showError({ kind: "network", errorCode, errorDescription });
    }
  }, options);
  webview.addEventListener("did-navigate", (event) => {
    const code = (event as Event & { httpResponseCode: number }).httpResponseCode;
    if (code >= 400) {
      showError({ kind: "http", httpStatusCode: code });
      return;
    }
    syncBackAvailability(webview);
  }, options);
  webview.addEventListener("did-navigate-in-page", () => {
    syncBackAvailability(webview);
  }, options);
  webview.addEventListener("render-process-gone", () => {
    showError({ kind: "crash" });
  }, options);

  onCleanup(() => {
    clearActiveTimeout();
    handlers.abort();
  });
});

watch(targetUrl, () => {
  void loadPage();
});

let stopOpenLogin: (() => void) | null = null;
let stopNavigateBack: (() => void) | null = null;
let stopSetTitle: (() => void) | null = null;
let unregisterBackHandler: (() => void) | null = null;

onMounted(() => {
  unregisterBackHandler = registerWebHostBackHandler(async () => {
    const webview = page.value;
    if (!webview) return false;
    try {
      if (typeof webview.executeJavaScript === "function") {
        const handled = await webview.executeJavaScript(
          "typeof window.__pisaDesktopHandleBack === 'function' ? Boolean(window.__pisaDesktopHandleBack()) : false",
        );
        if (handled) {
          syncBackAvailability(webview);
          return true;
        }
      }
      if (typeof webview.canGoBack === "function" && webview.canGoBack()) {
        webview.goBack?.();
        return true;
      }
    } catch {
      // 忽略 webview 已卸载场景
    }
    return false;
  });

  stopOpenLogin = electronAPI.onWebHostOpenLogin(() => {
    openAccountLogin();
  });
  stopNavigateBack = electronAPI.onWebHostNavigateBack(() => {
    navigateBack();
  });
  stopSetTitle = electronAPI.onWebHostSetTitle?.((title) => {
    const clean = String(title ?? "").trim();
    if (clean) {
      dynamicTitle.value = clean;
    }
  }) ?? null;
  void loadPage();
});

onBeforeUnmount(() => {
  loadGeneration += 1;
  clearActiveTimeout();
  unregisterBackHandler?.();
  stopOpenLogin?.();
  stopNavigateBack?.();
  stopSetTitle?.();
});
</script>

<style scoped>
.web-host-page {
  position: relative;
  display: grid;
  flex: 1 1 auto;
  min-width: 0;
  min-height: 0;
  width: 100%;
  overflow: hidden;
  background: transparent;
  border-radius: var(--radius-control);
}

.web-host-webview {
  display: flex;
  width: 100%;
  height: 100%;
  min-height: 0;
  background: transparent;
}

.web-host-webview.is-loading {
  visibility: hidden;
}

.web-host-status {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: var(--text-secondary);
}
</style>
