<template>
  <section class="discover-page" aria-label="发现" :aria-busy="loading || retrying">
    <webview
      v-if="source"
      :key="source"
      ref="page"
      class="discover-webview"
      :class="{ 'is-loading': loading || failed }"
      :src="source"
      :partition="isBusinessH5 ? 'pisa-webhost' : 'pisa-discover'" />

    <div v-if="loading && !failed" class="discover-status" role="status">
      <n-spin size="small" />
      <span>正在加载发现页</span>
    </div>

    <WebViewErrorOverlay
      v-if="failed"
      :title="failureInfo.title"
      :detail="failureInfo.detail"
      :retrying="retrying"
      @retry="retryPage" />
  </section>
</template>

<script setup lang="ts">
import { NSpin } from "naive-ui";
import { nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import WebViewErrorOverlay from "@/components/common/WebViewErrorOverlay.vue";
import { describeWebViewFailure, type WebViewFailureInfo } from "@/utils/webViewError";

type DiscoverWebviewElement = HTMLElement & {
  reload?: () => void;
  loadURL?: (url: string) => Promise<void>;
};

defineOptions({ name: "Discover" });

const page = useTemplateRef<DiscoverWebviewElement>("page");
const route = useRoute();
const router = useRouter();
const { openAccountLogin } = useAccountLoginDialog();
const source = ref("");
const isBusinessH5 = ref(false);
const loading = ref(true);
const failed = ref(false);
const retrying = ref(false);
const crashed = ref(false);
const pendingAttemptFailed = ref(false);
const failureInfo = ref<WebViewFailureInfo>(describeWebViewFailure({}));
let loadGeneration = 0;
let activeLoadTimeout: number | null = null;
let stopOpenLogin: (() => void) | undefined;
let stopNavigateBack: (() => void) | undefined;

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

async function loadPage(keepOverlayForRetry = false) {
  const generation = ++loadGeneration;
  clearActiveTimeout();
  pendingAttemptFailed.value = false;
  if (!keepOverlayForRetry) {
    source.value = "";
    failed.value = false;
    retrying.value = false;
    loading.value = true;
  }
  try {
    const prepared = await window.electronAPI.getDiscoverPage();
    if (generation !== loadGeneration) return;
    crashed.value = false;
    isBusinessH5.value = prepared.trustedHost;
    source.value = prepared.url;
    armLoadTimeout(generation);
  } catch (error) {
    if (generation === loadGeneration) {
      showError({
        kind: "prepare",
        message: error instanceof Error ? error.message : "发现页加载失败",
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
      if (typeof webview.loadURL === "function") {
        await webview.loadURL(source.value);
      } else {
        webview.reload?.();
      }
      return;
    } catch {
      // 原位重载失败时回退到重新拉取地址
    }
  }

  retrying.value = true;
  source.value = "";
  await nextTick();
  await loadPage(true);
}

function showError(input: Parameters<typeof describeWebViewFailure>[0]) {
  clearActiveTimeout();
  pendingAttemptFailed.value = true;
  failureInfo.value = describeWebViewFailure(input);
  failed.value = true;
  retrying.value = false;
  loading.value = false;
  if (input.kind === "crash") {
    crashed.value = true;
    source.value = "";
  }
}

watch(page, (webview, _, onCleanup) => {
  if (!webview) return;
  const handlers = new AbortController();
  const options = { signal: handlers.signal };
  webview.addEventListener("did-finish-load", () => {
    clearActiveTimeout();
    if (!pendingAttemptFailed.value) {
      failed.value = false;
      retrying.value = false;
      loading.value = false;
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
    }
  }, options);
  webview.addEventListener("render-process-gone", () => {
    showError({ kind: "crash" });
  }, options);
  onCleanup(() => {
    clearActiveTimeout();
    handlers.abort();
  });
});

onMounted(() => {
  stopOpenLogin = window.electronAPI.onWebHostOpenLogin(() => {
    if (route.path === "/discover" && isBusinessH5.value) openAccountLogin();
  });
  stopNavigateBack = window.electronAPI.onWebHostNavigateBack(() => {
    if (route.path === "/discover" && isBusinessH5.value) void router.push("/");
  });
  void loadPage();
});
onBeforeUnmount(() => {
  loadGeneration += 1;
  clearActiveTimeout();
  stopOpenLogin?.();
  stopNavigateBack?.();
});
</script>

<style scoped>
.discover-page {
  position: relative;
  display: grid;
  flex: 1 1 auto;
  min-width: 0;
  min-height: 0;
  width: 100%;
  overflow: hidden;
  background: var(--surface-card);
  border-radius: var(--radius-control);
}

.discover-webview {
  display: flex;
  width: 100%;
  height: 100%;
  min-height: 0;
}

.discover-webview.is-loading {
  visibility: hidden;
}

.discover-status {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: var(--text-secondary);
}
</style>
