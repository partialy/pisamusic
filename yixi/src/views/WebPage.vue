<template>
  <section class="web-host-page" :aria-label="pageTitle" :aria-busy="loading">
    <webview
      v-if="source"
      ref="page"
      class="web-host-webview"
      :class="{ 'is-loading': loading }"
      :src="source"
      partition="pisa-webhost" />

    <div v-if="loading" class="web-host-status" role="status">
      <n-spin size="small" />
      <span>正在加载{{ pageTitle }}</span>
    </div>
    <div v-else-if="failed" class="web-host-status">
      <span role="alert">页面加载失败</span>
      <n-button secondary @click="loadPage">重试</n-button>
    </div>
  </section>
</template>

<script setup lang="ts">
import { NButton, NSpin } from "naive-ui";
import { computed, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useThemeStore } from "@/store/theme";
import electronAPI from "@/utils/electron";

defineOptions({ name: "WebPage" });

const route = useRoute();
const router = useRouter();
const themeStore = useThemeStore();
const { openAccountLogin } = useAccountLoginDialog();

const page = useTemplateRef<HTMLElement>("page");
const source = ref("");
const loading = ref(true);
const failed = ref(false);
let loadGeneration = 0;

const targetUrl = computed(() => {
  const raw = route.query.url;
  return typeof raw === "string" ? raw.trim() : "";
});

const pageTitle = computed(() => {
  const raw = route.query.title;
  return typeof raw === "string" && raw.trim() ? raw.trim() : "网页";
});

async function loadPage() {
  const rawUrl = targetUrl.value;
  const generation = ++loadGeneration;
  source.value = "";
  if (!rawUrl) {
    loading.value = false;
    failed.value = true;
    return;
  }

  failed.value = false;
  loading.value = true;
  try {
    await electronAPI.syncWebHostTheme(themeStore.resolvedColorScheme === "dark");
    const prepared = await electronAPI.prepareWebHostPage(rawUrl);
    if (generation === loadGeneration) {
      source.value = prepared.url;
    }
  } catch {
    if (generation === loadGeneration) showError();
  }
}

function showError() {
  failed.value = true;
  loading.value = false;
  source.value = "";
}

watch(page, (webview, _, onCleanup) => {
  if (!webview) return;
  const handlers = new AbortController();
  const options = { signal: handlers.signal };
  const timeout = window.setTimeout(showError, 20_000);
  webview.addEventListener("did-finish-load", () => {
    window.clearTimeout(timeout);
    loading.value = false;
    void electronAPI.syncWebHostTheme(themeStore.resolvedColorScheme === "dark");
  }, options);
  webview.addEventListener("did-fail-load", (event) => {
    const { isMainFrame, errorCode } = event as Event & { isMainFrame: boolean; errorCode: number };
    if (isMainFrame && errorCode !== -3) showError();
  }, options);
  webview.addEventListener("did-navigate", (event) => {
    if ((event as Event & { httpResponseCode: number }).httpResponseCode >= 400) showError();
  }, options);
  webview.addEventListener("render-process-gone", showError, options);
  onCleanup(() => {
    window.clearTimeout(timeout);
    handlers.abort();
  });
});

watch(targetUrl, () => {
  void loadPage();
});

let stopOpenLogin: (() => void) | null = null;
let stopNavigateBack: (() => void) | null = null;

onMounted(() => {
  stopOpenLogin = electronAPI.onWebHostOpenLogin(() => {
    openAccountLogin();
  });
  stopNavigateBack = electronAPI.onWebHostNavigateBack(() => {
    if (window.history.state?.back) {
      router.back();
    } else {
      void router.push("/");
    }
  });
  void loadPage();
});

onBeforeUnmount(() => {
  loadGeneration += 1;
  stopOpenLogin?.();
  stopNavigateBack?.();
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
  background: var(--surface-card);
  border-radius: var(--radius-control);
}

.web-host-webview {
  display: flex;
  width: 100%;
  height: 100%;
  min-height: 0;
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
