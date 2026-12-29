<template>
  <AppModal :show="show" title="下载歌曲" :icon="DownloadIcon" :close-disabled="submitting" @update:show="closeDialog">
    <div class="dialog-body">
      <div class="song-line">
        <img :src="coverUrl" :alt="song?.name || ''" />
        <div class="song-info">
          <div class="song-name" :title="song?.name || ''"><SongTitle :name="song?.name || '未知歌曲'" :song="song" /></div>
          <div class="song-meta" :title="song?.singer || ''">{{ song?.singer || "未知歌手" }}</div>
          <div v-if="localDownload?.origin.localFormat" class="song-meta">本地文件 {{ localDownload.origin.localFormat }}</div>
        </div>
      </div>

      <div class="form-row">
        <div class="label">音质</div>
        <span v-if="qualityLoading">正在查询歌曲音质…</span>
        <n-button v-else-if="qualityError" text @click="loadQualities">音质查询失败，点击重试</n-button>
        <span v-else-if="!qualityOptions.length">暂无可下载音质</span>
        <MusicQualityPicker v-else
          v-model="qualityKey"
          :options="qualityOptions"
          placement="bottom"
          :z-index="3500"
          @login-required="openAccountLogin">
          <div class="quality-selector-box">
            <span class="selected-quality-label">{{ qualitySelectorLabel }}</span>
            <n-icon :component="ChevronDown" class="chevron-icon" />
          </div>
        </MusicQualityPicker>
      </div>

      <div class="form-row">
        <div class="label">保存到</div>
        <div class="path-row">
          <n-input
            v-model:value="directory"
            class="field-control path-input"
            readonly
            placeholder="请选择下载目录" />
          <n-button secondary class="path-btn" @click="chooseDirectory">选择</n-button>
        </div>
      </div>
    </div>

    <template #footer-options>
      <n-checkbox v-if="!localDownload" v-model:checked="redownload" :disabled="submitting">已下载则重新下载</n-checkbox>
    </template>
    <template #footer>
      <n-button quaternary class="cancel-btn" @click="closeDialog">取消</n-button>
      <n-button class="confirm-btn" :loading="submitting" :disabled="qualityLoading || !!qualityError || !qualityKey" @click="confirmDownload">确定下载</n-button>
    </template>
  </AppModal>
  <DownloadQuotaExceededModal :show="quotaModalShow" :result="quotaExceededResult" @update:show="quotaModalShow = $event" />
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import SongTitle from "@/components/common/SongTitle.vue";
import AppModal from "@/components/common/AppModal.vue";
import { computed, onBeforeUnmount, ref } from "vue";
import { NButton, NCheckbox, NIcon, NInput } from "naive-ui";
import { Download as DownloadIcon, ChevronDown } from "lucide-vue-next";
import type { Song } from "@/types/song";
import type { SongDownloadQuotaAcquireResult } from "@/types/download";
import DownloadQuotaExceededModal from "@/components/download/DownloadQuotaExceededModal.vue";
import { useAudioStore } from "@/store/audio";
import { useRuntimeConfigStore, useUserStore } from "@/store";
import { useSettingStore } from "@/store/settingStore";
import { defaultSongCover, getSongCover } from "@/utils/common";
import { enqueueDownloads } from "@/utils/api/downloadAPI";
import { captureLibraryRevision, isCurrentLibraryRevision, onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { getQualityOptionsForSong, isQualitySource } from "@/utils/musicQuality";
import {
  getQualityAccessLevel,
  isQualityKeyAllowed,
  normalizeQualityKeyForAccess,
} from "@/musicQuality/musicQualityPolicy";
import electronAPI from "@/utils/electron";
import { queryDownloadQualityOptions } from "@/musicQuality/songDownloadQualities";
import { applyLocalDownloadedQualities, downloadedBadge } from "@/musicQuality/localDownloadQualities";
import type { QualityAccessOption } from "@/musicQuality/musicQualityPolicy";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { refreshLocalSongOrigin, type LocalSongDownload } from "@/composables/useLocalSongOrigin";
import MusicQualityPicker from "./MusicQualityPicker.vue";

const player = useAudioStore();
const userStore = useUserStore();
const runtimeConfig = useRuntimeConfigStore();
const settingStore = useSettingStore();
const { openAccountLogin } = useAccountLoginDialog();
const show = ref(false);
const submitting = ref(false);
const quotaModalShow = ref(false);
const quotaExceededResult = ref<SongDownloadQuotaAcquireResult | null>(null);
const song = ref<Song | null>(null);
const localDownload = ref<LocalSongDownload>();
const qualityKey = ref("");
const directory = ref("");
const redownload = ref(false);
let revision = -1, generation = 0;
const stopIdentity = onLibraryIdentityChanged(() => { generation++; show.value = false; song.value = null; localDownload.value = undefined; });
onBeforeUnmount(() => { generation++; stopIdentity(); });

const qualityOptions = ref<QualityAccessOption[]>([]);
const qualityLoading = ref(false);
const qualityError = ref("");
const selectedQualityOption = computed(() => qualityOptions.value.find(opt => opt.key === qualityKey.value) ?? null);
const qualitySelectorLabel = computed(() => {
  if (localDownload.value && qualityOptions.value.length && !qualityOptions.value.some(opt => opt.enabled)) {
    return "已下载全部可用音质";
  }
  return selectedQualityOption.value?.label || "选择音质";
});
const coverUrl = computed(() => song.value ? getSongCover(song.value, 480) : defaultSongCover);

async function open(target: Song | null | undefined, local?: LocalSongDownload) {
  if (submitting.value) return;
  if (!target) {
    window.$message.warning("当前没有可下载的歌曲");
    return;
  }
  if (target.playable === false) {
    window.$message.warning("该歌曲已禁用，无法下载");
    return;
  }
  if (!runtimeConfig.downloadEnabled) {
    window.$message.warning("当前账号暂无下载权限");
    return;
  }
  if (!isQualitySource(target.source) || !runtimeConfig.can(target.source, "download")) {
    window.$message.warning("当前歌曲来源暂不支持下载");
    return;
  }
  const access = getQualityAccessLevel(userStore);
  const availableOptions = getQualityOptionsForSong(
    target,
    access,
    runtimeConfig.bootstrapSnapshot,
    true,
  );
  if (!availableOptions.length) {
    window.$message.warning("当前歌曲来源暂无可下载音质");
    return;
  }
  const request = ++generation;
  const currentRevision = await captureLibraryRevision();
  if (local) {
    const original = await refreshLocalSongOrigin(local.localSong, local.origin,
      () => request === generation && isCurrentLibraryRevision(currentRevision) && (local.isCurrent?.() ?? true));
    if (!original) return;
    target = original.song;
    local = { ...local, origin: original };
  }
  await settingStore.initLocalSetting();
  if (request !== generation || !isCurrentLibraryRevision(currentRevision) || local?.isCurrent?.() === false) return;
  revision = currentRevision;
  song.value = target;
  localDownload.value = local;
  redownload.value = false;
  directory.value = settingStore.local.downloadDirectory;
  qualityKey.value = normalizeQualityKeyForAccess(
    target.source,
    player.getPreferredQualityKey(target.source, true),
    access,
    runtimeConfig.bootstrapSnapshot,
    true,
  );
  show.value = true;
  await loadQualities();
}

async function loadQualities() {
  const target = song.value;
  if (!target) return;
  const request = ++generation;
  const current = () => request === generation && show.value && isCurrentLibraryRevision(revision)
    && localDownload.value?.isCurrent?.() !== false;
  qualityLoading.value = true;
  qualityError.value = "";
  qualityOptions.value = [];
  try {
    const base = getQualityOptionsForSong(target, getQualityAccessLevel(userStore), runtimeConfig.bootstrapSnapshot, true);
    const options = await queryDownloadQualityOptions([target], base, current);
    if (!current()) return;
    const local = localDownload.value?.origin;
    qualityOptions.value = local ? applyLocalDownloadedQualities(options, local) : options;
    if (!qualityOptions.value.some(opt => opt.key === qualityKey.value && opt.enabled)) {
      qualityKey.value = qualityOptions.value.find(opt => opt.enabled)?.key ?? "";
    }
  } catch (error) {
    if (current()) qualityError.value = getUserErrorMessage(error);
  } finally {
    if (current()) qualityLoading.value = false;
  }
}

function closeDialog() {
  if (submitting.value) return;
  generation++;
  show.value = false;
  localDownload.value = undefined;
}

async function chooseDirectory() {
  const selected = await electronAPI.selectDirectory("选择下载目录");
  if (!selected) return;
  directory.value = selected;
  await settingStore.updateDownloadDirectory(selected);
}

async function confirmDownload() {
  if (!song.value || submitting.value || qualityLoading.value || qualityError.value ||
      !qualityOptions.value.some(opt => opt.enabled && opt.key === qualityKey.value) || !isCurrentLibraryRevision(revision)) return;
  if (!runtimeConfig.downloadEnabled) {
    window.$message.warning("当前账号暂无下载权限");
    return;
  }
  if (!isQualitySource(song.value.source) || !runtimeConfig.can(song.value.source, "download")) {
    window.$message.warning("当前歌曲来源暂不支持下载");
    return;
  }
  if (!qualityKey.value) {
    window.$message.warning("请选择下载音质");
    return;
  }
  const access = getQualityAccessLevel(userStore);
  if (!isQualityKeyAllowed(song.value.source, qualityKey.value, access, runtimeConfig.bootstrapSnapshot, true)) {
    window.$message.warning("所选音质当前不可下载");
    return;
  }
  const request = generation;
  const local = localDownload.value;
  const current = () => generation === request && show.value && isCurrentLibraryRevision(revision)
    && (local?.isCurrent?.() ?? true);
  submitting.value = true;
  try {
    if (!current()) return;
    if (!directory.value) await chooseDirectory();
    if (!current() || !directory.value || !song.value) return;
    if (local) {
      const original = await refreshLocalSongOrigin(local.localSong, local.origin, current);
      if (!original || !current()) return;
      const badge = downloadedBadge(qualityKey.value, original);
      if (badge) {
        localDownload.value = { ...local, origin: original };
        window.$message.info(badge);
        await loadQualities();
        return;
      }
    }
    const items = JSON.parse(JSON.stringify([{ song: song.value, qualityKey: qualityKey.value, directory: directory.value, redownload: redownload.value }]));
    const result = await enqueueDownloads(items, { identityRevision: revision });
    if (!isCurrentLibraryRevision(revision)) return;
    if (result.quotaExceeded) {
      quotaExceededResult.value = result.quotaExceeded;
      quotaModalShow.value = true;
      return;
    }
    if (result.rejected.length) throw new Error(result.rejected[0].message);
    if (result.existing) { window.$message.info("已有相同任务或已完成文件；需要新副本时请勾选重新下载。"); return; }
    window.$message.success(`已加入 ${result.added} 个下载任务`);
    show.value = false;
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    submitting.value = false;
  }
}

defineExpose({ open });
</script>

<style scoped lang="scss">
.dialog-body { min-width: 0; }

.song-line {
  display: grid;
  grid-template-columns: 52px minmax(0, 1fr);
  align-items: center;
  gap: 14px;
  padding: 12px 14px;
  margin-bottom: 18px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);

  img {
    width: 52px;
    height: 52px;
    object-fit: cover;
    border-radius: var(--radius-control);
    box-shadow: 0 6px 16px rgba(0, 0, 0, 0.15);
  }
}

.song-info {
  min-width: 0;
}

.song-name {
  color: var(--text-primary);
  font-size: 15px;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.song-meta {
  margin-top: 4px;
  color: var(--text-secondary);
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.form-row {
  display: grid;
  grid-template-columns: 60px minmax(0, 1fr);
  align-items: center;
  gap: 12px;
  margin-top: 14px;

  .label {
    color: var(--text-secondary);
    font-size: 13px;
    font-weight: 600;
  }
}

.field-control {
  min-width: 0;
  max-width: 100%;
}

.quality-selector-box {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 38px;
  padding: 0 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  cursor: pointer;
  box-sizing: border-box;
  transition: all 0.2s ease;

  &:hover {
    border-color: var(--border-default);
    background: var(--surface-input-hover);
  }

  .selected-quality-label {
    color: var(--text-primary);
    font-size: 13px;
    font-weight: 500;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .chevron-icon {
    color: var(--text-secondary);
    font-size: 16px;
    flex-shrink: 0;
  }
}

.path-row {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;

  :deep(.n-input) {
    background: var(--surface-input) !important;
    border: 1px solid var(--border-subtle) !important;
    border-radius: var(--radius-control) !important;
    color: var(--text-primary) !important;

    .n-input__input-el {
      color: var(--text-primary) !important;
      font-size: 13px;
    }

    .n-input__placeholder {
      color: var(--text-muted) !important;
    }

    &:hover,
    &.n-input--focus {
      border-color: var(--border-default) !important;
    }
  }
}

.path-btn {
  flex: 0 0 auto;
  height: 38px;
  border-radius: var(--radius-pill);
  background: var(--surface-card) !important;
  color: var(--text-primary) !important;
  border: 1px solid var(--border-subtle) !important;
  transition: all 0.2s ease;

  &:hover {
    background: var(--surface-card-hover) !important;
    border-color: var(--border-default) !important;
  }
}

.cancel-btn,
.confirm-btn {
  min-width: 84px;
  border-radius: var(--radius-pill);
  font-size: 13px;
  font-weight: 600;
}

.cancel-btn {
  color: var(--text-secondary) !important;
  background: var(--surface-card) !important;
  border: 1px solid var(--border-subtle) !important;
  transition: all 0.2s ease;

  &:hover {
    color: var(--text-primary) !important;
    background: var(--surface-card-hover) !important;
  }
}

.confirm-btn {
  color: #ffffff !important;
  background: var(--color-primary) !important;
  border: none !important;
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.15);
  transition: all 0.2s ease;

  &:hover {
    background: var(--color-primary-hover) !important;
  }
}

</style>
