<template>
  <ThirdPartyAccountCard
    v-for="source in displayedSources"
    :key="source"
    :short-code="sourceMeta[source].code"
    :source-color="sourceMeta[source].color"
    :avatar="statuses[source].avatar"
    :nickname="statuses[source].nickname"
    :user-id="statuses[source].userId"
    :has-cookie="statuses[source].hasCookie"
    :validity="statuses[source].validity"
    :is-vip="statuses[source].isVip"
    :can-refresh="source === 'qq'"
    :loading="busy[source] || (source === 'qq' && refreshing)"
    :login-disabled="!runtime.can(source, 'accountLogin') || refreshing"
    :refresh-disabled="!statuses[source].hasCookie || !runtime.can(source, 'accountLogin') || refreshing"
    :logout-disabled="!statuses[source].hasCookie || busy[source] || refreshing"
    login-tooltip="使用官方网页登录"
    login-mode-hint="网页授权"
    :empty-hint="sourceMeta[source].emptyHint"
    :checked-at-text="formatCheckedTime(source, statuses[source].checkedAt)"
    :meta-tooltip="formatCheckedTooltip(source, statuses[source].checkedAt)"
    :logout-confirm-text="`将清除本机保存的 ${sourceMeta[source].code} 登录凭据。`"
    :compact="compact"
    @login="login(source)"
    @refresh="refreshQq"
    @logout="clearSource(source)"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, watch } from "vue";
import ThirdPartyAccountCard from "./ThirdPartyAccountCard.vue";
import { MUSIC_SOURCE_TAG_META, getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import { useRuntimeConfigStore } from "@/store";
import { onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import {
  emptyWebMusicStatus,
  type WebMusicAccountSource,
  type WebMusicAccountStatus,
} from "@/types/webMusicAccount";
import electronAPI from "@/utils/electron";

defineOptions({ name: "WebMusicAccountCards" });

const props = withDefaults(
  defineProps<{
    refreshing: boolean;
    lastAttemptAt: number;
    compact?: boolean;
    showExtra?: boolean;
    hideQq?: boolean;
  }>(),
  {
    compact: false,
    showExtra: true,
    hideQq: false,
  },
);

const emit = defineEmits<{
  (event: "extra-count", count: number): void;
  (event: "expired-change", count: number): void;
}>();

const runtime = useRuntimeConfigStore();
const sources = ["qq", "migu", "fivesing", "qianqian"] as const;

const sourceMeta: Record<WebMusicAccountSource, { code: string; color: string; emptyHint: string }> = {
  qq: {
    code: getSourceDisplayName("qq"),
    color: MUSIC_SOURCE_TAG_META.qq.color,
    emptyHint: "官方网页登录 · 个人歌单",
  },
  migu: {
    code: getSourceDisplayName("migu"),
    color: MUSIC_SOURCE_TAG_META.migu.color,
    emptyHint: "网页登录 · 扩展音源凭据",
  },
  fivesing: {
    code: getSourceDisplayName("fivesing"),
    color: MUSIC_SOURCE_TAG_META.fivesing.color,
    emptyHint: "网页登录 · 扩展音源凭据",
  },
  qianqian: {
    code: getSourceDisplayName("qianqian"),
    color: MUSIC_SOURCE_TAG_META.qianqian.color,
    emptyHint: "网页登录 · 扩展音源凭据",
  },
};

const statuses = reactive<Record<WebMusicAccountSource, WebMusicAccountStatus>>({
  qq: emptyWebMusicStatus("qq"),
  migu: emptyWebMusicStatus("migu"),
  fivesing: emptyWebMusicStatus("fivesing"),
  qianqian: emptyWebMusicStatus("qianqian"),
});

const busy = reactive<Record<WebMusicAccountSource, boolean>>({
  qq: false,
  migu: false,
  fivesing: false,
  qianqian: false,
});

const enabledSources = computed(() =>
  sources.filter((s) => !(props.hideQq && s === "qq") && (runtime.can(s, "accountLogin") || (s === "qq" && statuses.qq.hasCookie))),
);

const extraEnabledSources = computed(() =>
  enabledSources.value.filter((s) => s !== "qq"),
);

const displayedSources = computed(() =>
  enabledSources.value.filter((s) => s === "qq" || props.showExtra || statuses[s].hasCookie),
);

const expiredCount = computed(() =>
  enabledSources.value.filter((s) => statuses[s].hasCookie && statuses[s].validity === "expired").length,
);

watch(
  () => extraEnabledSources.value.length,
  (count) => emit("extra-count", count),
  { immediate: true },
);

watch(
  expiredCount,
  (count) => emit("expired-change", count),
  { immediate: true },
);

let generation = 0;

function formatCheckedTime(source: WebMusicAccountSource, checkedAt: number) {
  if (source !== "qq" || !checkedAt) return "";
  const date = new Date(checkedAt);
  if (Number.isNaN(date.getTime())) return "";
  const hh = String(date.getHours()).padStart(2, "0");
  const mm = String(date.getMinutes()).padStart(2, "0");
  return `${hh}:${mm} 已校验`;
}

function formatCheckedTooltip(source: WebMusicAccountSource, checkedAt: number) {
  if (source !== "qq" || !checkedAt) return "";
  const date = new Date(checkedAt);
  if (Number.isNaN(date.getTime())) return "";
  return `上次校验：${date.toLocaleString("zh-CN", { hour12: false })}`;
}

async function load() {
  const gen = generation;
  await Promise.all(
    sources.map(async (source) => {
      if (busy[source] || (source !== "qq" && !runtime.can(source, "accountLogin"))) return;
      try {
        const result =
          source === "qq"
            ? await electronAPI.qqWebLoginStatus()
            : await electronAPI.extraWebLoginStatus(source);
        if (gen === generation && !busy[source]) statuses[source] = result;
      } catch {
        // 保持当前状态
      }
    }),
  );
}

async function run(source: WebMusicAccountSource, action: () => Promise<void>) {
  if (busy[source]) return;
  busy[source] = true;
  try {
    await action();
  } catch (e) {
    window.$message.error(getUserErrorMessage(e));
  } finally {
    busy[source] = false;
    void load();
  }
}

function login(source: WebMusicAccountSource) {
  const gen = generation;
  void run(source, async () => {
    const result =
      source === "qq"
        ? await electronAPI.qqOpenWebLogin()
        : await electronAPI.extraOpenWebLogin(source);
    if (gen !== generation) return;
    statuses[source] = result;
    if (result.saved) {
      window.$message.success(result.validity === "valid" ? "登录有效" : "凭据已安全保存，尚未通过校验");
    }
  });
}

function refreshQq() {
  const gen = generation;
  void run("qq", async () => {
    const result = await electronAPI.qqRefreshWebLogin();
    if (gen !== generation) return;
    statuses.qq = result.status;
    if (result.success) window.$message.success(result.message);
    else window.$message.warning(result.message);
  });
}

function clearSource(source: WebMusicAccountSource) {
  const gen = generation;
  void run(source, async () => {
    const result =
      source === "qq"
        ? await electronAPI.qqClearWebLogin()
        : await electronAPI.extraClearWebLogin(source);
    if (gen === generation) {
      statuses[source] = result;
      window.$message.success("登录凭据已清除");
    }
  });
}

const stop = onLibraryIdentityChanged(() => {
  generation++;
  for (const source of sources) statuses[source] = emptyWebMusicStatus(source);
  void load();
});

watch(
  () => [props.refreshing, props.lastAttemptAt, enabledSources.value.join(",")],
  () => {
    if (!props.refreshing) void load();
  },
);

onMounted(() => void load());
onUnmounted(() => {
  generation++;
  stop();
});
</script>
