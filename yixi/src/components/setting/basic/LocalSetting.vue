<template>
  <div class="settings-stack setting-con">
    <SettingSection v-if="!section || section === 'storage'" title="本地曲库" description="管理用于扫描本地音乐的目录。">
    <div class="setting-item single-column scan-item">
      <div class="setting-info">
        <div data-setting-id="scan-path" class="setting-title">本地扫描目录</div>
        <div class="setting-desc">最多添加 10 个本地音乐文件夹，修改后会自动重建本地曲库</div>
      </div>
      <div class="scan-list">
        <div
          v-for="(directory, index) in scanDirectories"
          :key="`${directory}-${index}`"
          class="path-input">
          <n-input
            class="path-field"
            :value="directory"
            placeholder="请选择扫描目录"
            readonly />
          <n-button secondary @click="settingStore.chooseScanDirectory(index)">选择</n-button>
          <n-button quaternary type="error" @click="settingStore.removeScanDirectory(index)">删除</n-button>
        </div>
        <div class="path-input">
          <n-button
            secondary
            :disabled="scanDirectories.length >= maxScanDirectories"
            @click="handleAddScanDirectory">
            添加目录
          </n-button>
          <span class="scan-count">{{ scanDirectories.length }}/{{ maxScanDirectories }}</span>
        </div>
      </div>
    </div>

    </SettingSection>
    <SettingSection v-if="!section || section === 'storage'" title="播放缓存" description="管理缓存位置、容量与清理。">
    <div class="setting-item single-column">
      <div class="setting-info">
        <div data-setting-id="cache-path" class="setting-title">缓存目录</div>
        <div class="setting-desc">{{ cacheDirectoryDescription }}</div>
      </div>
      <div class="path-input">
        <n-input
          class="path-field"
          :value="effectiveCacheDirectory"
          placeholder="使用应用默认缓存目录"
          readonly />
        <n-button secondary @click="handleChooseCacheDirectory">选择</n-button>
      </div>
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="cache-limit" class="setting-title">缓存大小限制</div>
        <div class="setting-desc">{{ cacheUsageDescription }}</div>
      </div>
      <div class="cache-actions">
        <n-button secondary @click="showCacheSongs=true">查看缓存歌曲</n-button>
        <n-input-number
          class="size-input"
          :value="settingStore.local.cacheLimitGb"
          :min="0"
          @update:value="handleCacheLimitChange">
          <template #suffix>GB</template>
        </n-input-number>
        <n-button secondary type="warning" :loading="clearingCache" @click="clearCacheConfirmVisible=true">清理缓存</n-button>
      </div>
    </div>

    <MediaCacheSongsModal v-model:show="showCacheSongs"/>
    </SettingSection>
    <SettingSection v-if="!section || section === 'storage'" title="请求缓存" description="减少搜索、歌单和推荐的重复网络请求">
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="request-enabled" class="setting-title">启用请求缓存</div>
          <div class="setting-desc">{{ requestStatus ? (requestStatus.enabled ? '已启用' : '已停用') : '读取中' }}</div>
        </div>
        <n-switch :disabled="!requestStatus || requestBusy" :value="requestStatus?.localEnabled ?? false" @update:value="updateRequestCache" />
      </div>
      <div class="setting-item">
        <div class="setting-info">
          <div data-setting-id="request-space" class="setting-title">请求缓存空间</div>
          <div class="setting-desc">{{ requestStatus ? formatBytes(requestStatus.bytes) + ' / ' + requestStatus.entries + ' 条，累计命中 ' + requestStatus.hits + ' 次，过期兜底 ' + requestStatus.staleHits + ' 次' : '--' }}</div>
        </div>
        <n-select class="naming-select" v-model:value="requestClearScope" :options="requestClearOptions" :disabled="requestBusy" />
        <n-button secondary type="warning" :loading="requestBusy" @click="clearRequestCacheConfirmVisible=true">清空缓存</n-button>
      </div>
    </SettingSection>

    <SettingSection v-if="!section || section === 'download'" title="歌曲下载" description="设置下载位置、文件命名和歌词资产。">
    <div class="setting-item single-column">
      <div class="setting-info">
        <div data-setting-id="download-path" class="setting-title">下载目录</div>
        <div class="setting-desc">设置下载歌曲的保存位置</div>
      </div>
      <div class="path-input">
        <n-input
          class="path-field"
          :value="settingStore.local.downloadDirectory"
          placeholder="请选择下载目录"
          readonly />
        <n-button secondary @click="settingStore.chooseDownloadDirectory">选择</n-button>
      </div>
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="download-concurrency" class="setting-title">同时下载数量</div>
        <div class="setting-desc">最多 1–5 个任务；新排队调度使用当前设置，已有任务保留入队时的文件配置</div>
      </div>
      <n-select class="naming-select" :value="settingStore.local.downloadConcurrency"
        :options="downloadConcurrencyOptions" :loading="savingConcurrency" :disabled="savingConcurrency"
        @update:value="handleConcurrencyChange" />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="download-naming" class="setting-title">歌曲命名方式</div>
        <div class="setting-desc">下载或缓存歌曲时的文件命名规则</div>
      </div>
      <n-select
        class="naming-select"
        :value="settingStore.local.songNamingMode"
        :options="songNamingOptions"
        @update:value="handleSongNamingChange" />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="download-tags" class="setting-title">写入歌曲标签</div>
        <div class="setting-desc">写入歌名、歌手和专辑；关闭仍保留音源标记</div>
      </div>
      <n-switch :value="settingStore.local.embedDownloadTags" @update:value="settingStore.updateEmbedDownloadTags" />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="download-cover" class="setting-title">写入封面标签</div>
        <div class="setting-desc">下载歌曲时将封面写入音频文件元数据</div>
      </div>
      <n-switch
        :value="settingStore.local.embedDownloadCover"
        @update:value="settingStore.updateEmbedDownloadCover" />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="download-lyric" class="setting-title">写入歌词标签</div>
        <div class="setting-desc">写入标准逐行 LRC，逐字歌词自动转换；关闭保留文件既有歌词</div>
      </div>
      <n-switch
        :value="settingStore.local.embedDownloadLyrics"
        @update:value="settingStore.updateEmbedDownloadLyrics" />
    </div>

    <div class="setting-item">
      <div class="setting-info">
        <div data-setting-id="download-sidecar" class="setting-title">下载歌词到同目录</div>
        <div class="setting-desc">逐字保存真实 KRC/YRC，缺失时回退 LRC；全部保存可用版本</div>
      </div>
      <n-select
        class="naming-select"
        :value="settingStore.local.downloadLyricsMode"
        :options="downloadLyricsOptions"
        @update:value="settingStore.updateDownloadLyricsMode" />
    </div>
    </SettingSection>

    <AppConfirmDialog
      v-model:show="clearCacheConfirmVisible"
      title="清理播放缓存"
      content="只清理播放缓存，不会删除下载歌曲、收藏或账号数据。"
      confirm-text="清理"
      confirm-type="error"
      @confirm="handleClearCache"
    />
    <AppConfirmDialog
      v-model:show="clearRequestCacheConfirmVisible"
      title="清空请求缓存"
      content="不会删除下载、收藏或音频缓存。"
      confirm-text="清空"
      confirm-type="error"
      @confirm="clearRequestCache"
    />
  </div>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import SettingSection from "../SettingSection.vue";
import MediaCacheSongsModal from "./MediaCacheSongsModal.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
const showCacheSongs=ref(false);
const clearCacheConfirmVisible=ref(false);
const clearRequestCacheConfirmVisible=ref(false);
import { NButton, NInput, NInputNumber, NSelect, NSwitch, useMessage } from "naive-ui";
import { computed, onMounted, ref } from "vue";
import { useSettingStore, type SongNamingMode } from "@/store/settingStore";
import electronAPI from "@/utils/electron";

const props = defineProps<{ section?: "storage" | "download" }>();
const settingStore = useSettingStore();
const message = useMessage();
const maxScanDirectories = 10;
const scanDirectories = computed(() => settingStore.local.scanDirectories);
const cacheStatus = ref<MediaCacheStatus | null>(null);
const clearingCache = ref(false);
const requestStatus = ref<Awaited<ReturnType<ElectronIpc["getRequestCacheStatus"]>> | null>(null);
const requestBusy = ref(false);
const requestClearScope = ref("all");
const requestClearOptions = [
  ["all", "全部"], ["songSearch", "歌曲搜索"], ["playlistSearch", "歌单搜索"],
  ["categories", "歌单分类"], ["categoryList", "分类歌单"], ["recommended", "推荐歌单"],
  ["daily", "每日推荐"], ["hotSearch", "热搜"], ["newSongs", "热门新歌"], ["suggest", "搜索联想"],
  ["lyrics", "网络歌词"], ["comments", "歌曲评论"], ["commentReplies", "评论楼中楼"],
  ["metadata", "元数据"], ["playlistDetail", "歌单详情"], ["playlistTracks", "歌单曲目"],
  ["fmCatalog", "FM 目录"], ["discoverLayout", "发现页布局"],
  ["cloudSearch", "云盘搜索"], ["cloudTrack", "云盘曲目详情"],
].map(([value, label]) => ({ value, label }));
async function updateRequestCache(enabled: boolean) {
  requestBusy.value = true;
  try { requestStatus.value = await electronAPI.setRequestCacheEnabled(enabled); }
  catch (error) { message.error(getUserErrorMessage(error)); }
  finally { requestBusy.value = false; }
}
async function clearRequestCache() {
  requestBusy.value = true;
  try { requestStatus.value = await electronAPI.clearRequestCache(requestClearScope.value === "all" ? undefined : requestClearScope.value); }
  catch (error) { message.error(getUserErrorMessage(error)); }
  finally { requestBusy.value = false; }
}
const effectiveCacheDirectory = computed(() =>
  cacheStatus.value?.directory || settingStore.local.cacheDirectory
);
const cacheDirectoryDescription = computed(() => {
  if (cacheStatus.value?.fallbackDirectory && settingStore.local.cacheDirectory) {
    return "所选目录不可用，当前已回退应用默认目录";
  }
  return "音频分片写入 PisaMusic 专属目录，不影响下载歌曲";
});
const cacheUsageDescription = computed(() => {
  const status = cacheStatus.value;
  if (!status) return "正在读取缓存用量";
  if (!status.enabled) return `播放缓存已关闭，当前占用 ${formatBytes(status.usedBytes)}`;
  const writing = status.writingCount > 0 ? `，正在写入 ${status.writingCount} 项` : "";
  return `${formatBytes(status.usedBytes)} / ${formatBytes(status.limitBytes)}，${status.entryCount} 首歌曲（${status.readyCount} 首完整）${writing}`;
});
const downloadLyricsOptions = [
  { label: "关闭", value: "off" },
  { label: "逐字歌词", value: "word" },
  { label: "逐行歌词（LRC）", value: "line" },
  { label: "全部", value: "all" },
];
const savingConcurrency = ref(false);
const downloadConcurrencyOptions = [1, 2, 3, 4, 5].map(value => ({ label: `${value} 个任务`, value }));
async function handleConcurrencyChange(value: number) {
  savingConcurrency.value = true;
  try { await settingStore.updateDownloadConcurrency(value); message.success("下载并发设置已保存"); }
  catch (error) { message.error(getUserErrorMessage(error)); }
  finally { savingConcurrency.value = false; }
}
const songNamingOptions = [
  { label: "歌手 - 歌名", value: "artist-title" },
  { label: "歌名 - 歌手", value: "title-artist" },
  { label: "仅歌曲名", value: "title" },
  { label: "序号 - 歌名 - 歌手", value: "index-title-artist" },
];

const handleAddScanDirectory = () => {
  settingStore.addScanDirectory();
};

const handleCacheLimitChange = async (value: number | null) => {
  await settingStore.updateCacheLimitGb(value);
  await refreshCacheStatus();
};

const handleChooseCacheDirectory = async () => {
  await settingStore.chooseCacheDirectory();
  await refreshCacheStatus();
};

const handleClearCache = async () => {
  if (clearingCache.value) return;
  clearingCache.value = true;
  try {
    cacheStatus.value = await electronAPI.clearMediaCache();
    message.success("播放缓存已清理");
  } catch (error) {
    message.error(getUserErrorMessage(error));
  } finally {
    clearingCache.value = false;
  }
};

const refreshCacheStatus = async () => {
  cacheStatus.value = await electronAPI.getMediaCacheStatus().catch(() => cacheStatus.value);
  requestStatus.value = await electronAPI.getRequestCacheStatus().catch(() => requestStatus.value);
};

const handleSongNamingChange = (value: SongNamingMode) => {
  void settingStore.updateSongNamingMode(value);
};

onMounted(async () => {
  await settingStore.initLocalSetting();
  if (props.section === "download") return;
  await refreshCacheStatus();
});

function formatBytes(bytes: number) {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  const units = ["B", "KB", "MB", "GB", "TB"];
  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1);
  const value = bytes / 1024 ** index;
  return `${value >= 10 || index === 0 ? value.toFixed(0) : value.toFixed(1)} ${units[index]}`;
}
</script>

<style lang="scss" scoped>
@use "../settingLayout.scss";
.scan-list { display: flex; flex-direction: column; gap: 8px; min-width: 0; }
.path-input { display: flex; align-items: center; gap: 8px; min-width: 0; }
.path-field { flex: 1; min-width: 0; }
.path-input :deep(.n-button) { flex-shrink: 0; }
.scan-count { color: var(--text-secondary); font-size: 12px; }
.size-input { width: 140px; }
.cache-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.naming-select { width: 220px; max-width: 100%; }
</style>
