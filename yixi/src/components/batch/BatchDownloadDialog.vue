<template>
  <AppModal :show="show" title="批量下载" :icon="Download" :close-disabled="submitting" @update:show="close">
    <div class="batch-download-form">
      <p>共选择 {{ plan.total }} 首，可入队 {{ plan.count }} 首；不支持、不可播放及重复项跳过 {{ plan.skipped }} 首。</p>
      <label v-for="[source, songs] in plan.groups" :key="source">
        <span>{{ getSourceDisplayName(source) }} · {{ songs.length }} 首</span>
        <n-select v-model:value="qualities[source]" :options="qualityOptions(source)" :disabled="submitting || qualityLoading" />
      </label>
      <p v-if="qualityLoading">正在查询歌曲音质…</p>
      <n-button v-else-if="qualityError" text @click="loadQualities">音质查询失败，点击重试</n-button>
      <div class="batch-directory"><n-input :value="directory" readonly placeholder="选择下载目录" /><n-button round :disabled="submitting" @click="chooseDirectory"><template #icon><n-icon :component="FolderOpen" /></template>选择</n-button></div>
      <p v-if="message" role="status">{{ message }}</p>
    </div>
    <template #footer-options>
      <n-checkbox v-model:checked="redownload" :disabled="submitting">已下载则重新下载</n-checkbox>
      <n-checkbox v-if="plan.count > 100" v-model:checked="largeConfirmed" :disabled="submitting">确认将超过 100 首歌曲加入下载队列</n-checkbox>
    </template>
    <template #footer>
      <n-button round :disabled="submitting" @click="close(false)"><template #icon><n-icon :component="X" /></template>关闭</n-button>
      <n-button v-if="submitting" round @click="cancelEnqueue = true"><template #icon><n-icon :component="Square" /></template>停止后续入队</n-button>
      <n-button round type="primary" :loading="submitting" :disabled="qualityLoading || qualityError || !plan.count || (plan.count > 100 && !largeConfirmed)" @click="enqueue"><template #icon><n-icon :component="ListPlus" /></template>加入下载队列</n-button>
    </template>
  </AppModal>
  <DownloadQuotaExceededModal :show="quotaModalShow" :result="quotaExceededResult" @update:show="quotaModalShow = $event" />
</template>
<script setup lang="ts">
import { queryDownloadQualityOptions } from "@/musicQuality/songDownloadQualities";
import type { QualityAccessOption } from "@/musicQuality/musicQualityPolicy";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, onBeforeUnmount, reactive, ref } from "vue";
import { NButton, NCheckbox, NIcon, NInput, NSelect } from "naive-ui";
import { Download, FolderOpen, ListPlus, Square, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import type { Song } from "@/types/song";
import type { SongDownloadQuotaAcquireResult } from "@/types/download";
import DownloadQuotaExceededModal from "@/components/download/DownloadQuotaExceededModal.vue";
import { planBatchDownloads } from "@/batch/BatchDownloadPlanner";
import { resolveBatchDownloadMaxCount } from "@/batch/batchDownloadPolicy";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { enqueueDownloads } from "@/utils/api/downloadAPI";
import { getQualityOptionsForSong, type QualitySource } from "@/utils/musicQuality";
import { getSourceDisplayName } from "@/musicQuality/musicSourceRuntime";
import { getQualityAccessLevel, normalizeQualityKeyForAccess } from "@/musicQuality/musicQualityPolicy";
import { useAudioStore, useRuntimeConfigStore, useUserStore } from "@/store";
import { useSettingStore } from "@/store/settingStore";
import { captureLibraryRevision, isCurrentLibraryRevision, onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import electronAPI from "@/utils/electron";
const show = ref(false), submitting = ref(false), directory = ref(""), message = ref(""), largeConfirmed = ref(false);
const quotaModalShow = ref(false), quotaExceededResult = ref<SongDownloadQuotaAcquireResult | null>(null);
const targets = ref<Song[]>([]);
const redownload = ref(false), cancelEnqueue = ref(false);
const qualities = reactive<Record<string, string>>({});
const dynamicOptions = ref<Record<string, QualityAccessOption[]>>({});
const qualityLoading = ref(false), qualityError = ref(false);
const plan = computed(() =>
  planBatchDownloads(targets.value, {
    bootstrap: runtimeConfig.bootstrapSnapshot,
    localMode: runtimeConfig.localMode,
    access: getQualityAccessLevel(user),
  }),
);
const user = useUserStore(), audio = useAudioStore(), settings = useSettingStore(), runtimeConfig = useRuntimeConfigStore();
const { openAccountLogin } = useAccountLoginDialog();
let revision = -1, generation = 0;
const stopIdentity = onLibraryIdentityChanged(() => { generation++; show.value = false; targets.value = []; });
onBeforeUnmount(() => { generation++; stopIdentity(); });
function qualityOptions(source: QualitySource) {
  return (dynamicOptions.value[source] ?? []).map(option => ({ value: option.key, label: `${option.label}${option.enabled ? '' : `（${option.badge || '需登录'}）`}`, disabled: !option.enabled }));
}
async function open(songs: Song[]) {
  if (submitting.value) return;
  if (!runtimeConfig.downloadEnabled) {
    window.$message.warning("当前账号暂无下载权限");
    return;
  }
  const maxBatchCount = resolveBatchDownloadMaxCount(user, runtimeConfig.batchDownloadPolicy);
  if (maxBatchCount === null) {
    window.$message.warning("该功能需登录使用");
    openAccountLogin();
    return;
  }
  const cloned = JSON.parse(JSON.stringify(songs)) as Song[];
  const nextPlan = planBatchDownloads(cloned, {
    bootstrap: runtimeConfig.bootstrapSnapshot,
    localMode: runtimeConfig.localMode,
    access: getQualityAccessLevel(user),
  });
  if (nextPlan.count > maxBatchCount) {
    window.$message.warning(`为防止触发接口限流，单次下载最多${maxBatchCount}首！`);
    return;
  }
  const request = ++generation;
  const currentRevision = await captureLibraryRevision();
  await settings.initLocalSetting();
  if (request !== generation || !isCurrentLibraryRevision(currentRevision)) return;
  revision = currentRevision;
  targets.value = cloned;
  directory.value = settings.local.downloadDirectory;
  for (const source of plan.value.groups.keys()) {
    qualities[source] = normalizeQualityKeyForAccess(
      source,
      audio.getPreferredQualityKey(source, true),
      getQualityAccessLevel(user),
      runtimeConfig.bootstrapSnapshot,
      true,
    );
  }
  message.value = "";
  largeConfirmed.value = false;
  redownload.value = false;
  show.value = true;
  await loadQualities();
}
async function loadQualities() {
  const request = ++generation;
  const current = () => request === generation && show.value && isCurrentLibraryRevision(revision);
  qualityLoading.value = true;
  qualityError.value = false;
  dynamicOptions.value = {};
  try {
    const next: Record<string, QualityAccessOption[]> = {};
    for (const [source, songs] of plan.value.groups) {
      const base = getQualityOptionsForSong({ source }, getQualityAccessLevel(user), runtimeConfig.bootstrapSnapshot, true);
      next[source] = await queryDownloadQualityOptions(songs, base, current);
      if (!current()) return;
      if (!next[source].some(opt => opt.key === qualities[source] && opt.enabled)) {
        qualities[source] = next[source].find(opt => opt.enabled)?.key ?? "";
      }
    }
    if (current()) dynamicOptions.value = next;
  } catch (error) {
    if (current()) { qualityError.value = true; message.value = getUserErrorMessage(error); }
  } finally {
    if (current()) qualityLoading.value = false;
  }
}
function close(next: boolean) { if (!next && !submitting.value) { generation++; show.value = false; } }
async function chooseDirectory() {
  const selected = await electronAPI.selectDirectory("选择批量下载目录");
  if (selected && show.value && isCurrentLibraryRevision(revision)) { directory.value = selected; await settings.updateDownloadDirectory(selected); }
}
async function enqueue() {
  if (submitting.value || qualityLoading.value || qualityError.value || !plan.value.count || (plan.value.count > 100 && !largeConfirmed.value)) return;
  if (!runtimeConfig.downloadEnabled) {
    window.$message.warning("当前账号暂无下载权限");
    return;
  }
  if (!isCurrentLibraryRevision(revision)) return;
  const maxBatchCount = resolveBatchDownloadMaxCount(user, runtimeConfig.batchDownloadPolicy);
  if (maxBatchCount === null) {
    window.$message.warning("该功能需登录使用");
    show.value = false;
    openAccountLogin();
    return;
  }
  if (plan.value.count > maxBatchCount) {
    window.$message.warning(`为防止触发接口限流，单次下载最多${maxBatchCount}首！`);
    return;
  }
  if (!directory.value) { await chooseDirectory(); if (!directory.value) return; }
  if (!isCurrentLibraryRevision(revision) || !show.value || !plan.value.count) return;
  for (const source of plan.value.groups.keys()) {
    if (!qualityOptions(source).some(option => option.value === qualities[source] && !option.disabled)) { message.value = "请选择当前账号可用的音质。"; return; }
  }
  const request = generation;
  submitting.value = true;
  cancelEnqueue.value = false;
  try {
    const items = [...plan.value.groups].flatMap(([source, songs]) => songs.map(song => ({ song, qualityKey: qualities[source], directory: directory.value, redownload: redownload.value })));
    if (items.length > 5000) { message.value = "单批次最多支持 5000 首歌曲，请分批下载。"; return; }
    const result = { added: 0, existing: 0, rejected: [] as { index: number; message: string }[], unexecuted: items.length };
    const response = await enqueueDownloads(items, { identityRevision: revision });
    if (request !== generation || !isCurrentLibraryRevision(revision)) return;
    if (response.quotaExceeded) {
      quotaExceededResult.value = response.quotaExceeded;
      quotaModalShow.value = true;
      return;
    }
    result.added += response.added; result.existing += response.existing;
    result.rejected.push(...response.rejected);
    result.unexecuted -= items.length;
    message.value = `已入队 ${result.added} 首，已存在 ${result.existing} 首，跳过 ${plan.value.skipped} 首，失败 ${result.rejected.length} 首，未执行 ${result.unexecuted} 首。`;
    if (result.rejected.length) message.value += ` ${result.rejected.slice(0, 3).map(getUserErrorMessage).join('；')}`;
    else if (!result.unexecuted) { window.$message.success(message.value); show.value = false; }
  } catch (error) { if (request === generation) message.value = getUserErrorMessage(error); }
  finally { submitting.value = false; }
}
defineExpose({ open });
</script>
<style scoped>
.batch-download-form { display: grid; gap: 16px; color: var(--text-primary); }
.batch-download-form p { margin: 0; }
.batch-download-form label { display: grid; grid-template-columns: 110px minmax(0,1fr); gap: 12px; align-items: center; }
.batch-directory { display: flex; gap: 10px; }
</style>
