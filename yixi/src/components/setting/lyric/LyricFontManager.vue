<template>
  <div class="lyric-font-card">
    <div class="lyric-font-header">
      <div class="lyric-font-title-block">
        <div class="lyric-font-title-row">
          <span class="lyric-font-title">全局歌词字体</span>
          <n-tag size="small" type="info" round>{{ fontStore.activeFontName }}</n-tag>
        </div>
        <span class="lyric-font-desc">应用于主播放器、桌面歌词与底栏歌词，支持本地导入 .ttf/.otf 或在线按需下载。</span>
      </div>
      <div class="lyric-font-actions">
        <n-button size="small" secondary @click="handleImport">导入本地字体</n-button>
        <n-button size="small" quaternary :loading="fontStore.isRefreshing" @click="handleRefresh">
          刷新
        </n-button>
        <n-button size="small" type="primary" ghost @click="toggleExpanded">
          {{ expanded ? "收起" : "管理字体" }}
        </n-button>
      </div>
    </div>

    <div v-if="expanded" class="lyric-font-body">
      <div
        class="lyric-font-preview"
        :style="fontStore.activeFontFamily ? { fontFamily: `'${fontStore.activeFontFamily}', sans-serif` } : undefined"
      >
        <div class="preview-label">当前效果预览：{{ fontStore.activeFontName }}</div>
        <div class="preview-main">微风轻轻吹过，听见你的声音</div>
        <div class="preview-sub">Every melody lingers in the quiet night.</div>
      </div>

      <n-alert v-if="fontStore.error" type="error" :show-icon="true" size="small">
        {{ fontStore.error }}
      </n-alert>

      <div class="lyric-font-section">
        <div class="section-label">系统与本地字体</div>
        <div class="font-row">
          <div class="font-meta">
            <div class="font-name">系统默认</div>
            <div class="font-sub">跟随当前系统默认字体渲染全部歌词</div>
          </div>
          <n-button
            size="small"
            :type="!fontStore.activeFontId ? 'primary' : 'default'"
            :ghost="!fontStore.activeFontId"
            :disabled="!fontStore.activeFontId"
            @click="handleSelect('')"
          >
            {{ !fontStore.activeFontId ? "使用中" : "应用" }}
          </n-button>
        </div>

        <div v-for="rec in localFonts" :key="rec.id" class="font-row">
          <div class="font-meta">
            <div class="font-name-row">
              <span class="font-name">{{ rec.name }}</span>
              <n-tag size="tiny" round>本地</n-tag>
            </div>
            <div class="font-sub">本地导入 · {{ formatSize(rec.regularSizeBytes) }}</div>
          </div>
          <div class="row-actions">
            <n-button size="small" quaternary @click="handleDelete(rec.id)">清理</n-button>
            <n-button
              size="small"
              :type="fontStore.activeFontId === rec.id ? 'primary' : 'default'"
              :ghost="fontStore.activeFontId === rec.id"
              :disabled="fontStore.activeFontId === rec.id"
              @click="handleSelect(rec.id)"
            >
              {{ fontStore.activeFontId === rec.id ? "使用中" : "应用" }}
            </n-button>
          </div>
        </div>
      </div>

      <div v-if="fontStore.remote.length || fontStore.isRefreshing" class="lyric-font-section">
        <div class="section-label">在线字体库</div>
        <div v-for="item in fontStore.remote" :key="item.id" class="font-row">
          <div class="font-meta">
            <div class="font-name-row">
              <span class="font-name">{{ item.name }}</span>
              <n-tag v-if="item.license" size="tiny" type="info" round>{{ item.license }}</n-tag>
              <n-tag v-if="item.bold" size="tiny" type="success" round>含粗体</n-tag>
            </div>
            <div class="font-sub">
              {{ item.author ? item.author + " · " : "" }}
              {{ item.regular.format.toUpperCase() }} ·
              {{ formatSize(item.regular.sizeBytes + (item.bold?.sizeBytes || 0)) }}
              <span v-if="item.previewText"> · {{ item.previewText }}</span>
            </div>
            <n-progress
              v-if="fontStore.downloadProgress[item.id] !== undefined"
              type="line"
              :percentage="fontStore.downloadProgress[item.id]"
              :height="6"
              style="margin-top: 6px; max-width: 240px"
            />
          </div>
          <div class="row-actions">
            <template v-if="isInstalled(item.id)">
              <n-button size="small" quaternary @click="handleDelete(item.id)">清理</n-button>
              <n-button
                size="small"
                :type="fontStore.activeFontId === item.id ? 'primary' : 'default'"
                :ghost="fontStore.activeFontId === item.id"
                :disabled="fontStore.activeFontId === item.id"
                @click="handleSelect(item.id)"
              >
                {{ fontStore.activeFontId === item.id ? "使用中" : "应用" }}
              </n-button>
            </template>
            <n-button
              v-else
              size="small"
              type="primary"
              :loading="fontStore.downloadProgress[item.id] !== undefined"
              @click="handleDownload(item)"
            >
              {{
                fontStore.downloadProgress[item.id] !== undefined
                  ? `${fontStore.downloadProgress[item.id]}%`
                  : "下载"
              }}
            </n-button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { NAlert, NButton, NProgress, NTag, useMessage } from "naive-ui";
import { useLyricFontStore } from "@/store";
import type { RemoteLyricFontItem } from "@/types/lyricFont";

const fontStore = useLyricFontStore();
const message = useMessage();
const expanded = ref(false);

const localFonts = computed(() =>
  fontStore.installed.filter((item) => item.source === "local_import"),
);

function isInstalled(id: string) {
  return fontStore.installed.some((item) => item.id === id);
}

function formatSize(bytes: number) {
  if (!bytes || bytes <= 0) return "0 KB";
  const mb = bytes / (1024 * 1024);
  return mb >= 1 ? `${mb.toFixed(1)} MB` : `${Math.round(bytes / 1024)} KB`;
}

function toggleExpanded() {
  expanded.value = !expanded.value;
  if (expanded.value && fontStore.remote.length === 0) {
    void fontStore.refreshCatalog();
  }
}

async function handleRefresh() {
  await fontStore.refreshCatalog();
  if (!fontStore.error) {
    message.success("已刷新字体列表");
  }
}

async function handleImport() {
  try {
    const res = await fontStore.importLocalFont();
    if (!res.canceled && res.record) {
      message.success(`已导入并应用「${res.record.name}」`);
    }
  } catch (e) {
    message.error(e instanceof Error ? e.message : "导入字体失败");
  }
}

async function handleDownload(item: RemoteLyricFontItem) {
  try {
    await fontStore.downloadFont(item);
    message.success(`已下载「${item.name}」`);
  } catch (e) {
    message.error(e instanceof Error ? e.message : "下载字体失败");
  }
}

async function handleSelect(fontId: string) {
  try {
    await fontStore.selectFont(fontId);
  } catch (e) {
    message.error(e instanceof Error ? e.message : "切换字体失败");
  }
}

async function handleDelete(fontId: string) {
  try {
    await fontStore.deleteFont(fontId);
    message.success("已清理本地字体缓存");
  } catch (e) {
    message.error(e instanceof Error ? e.message : "清理失败");
  }
}

onMounted(() => {
  void fontStore.init();
});
</script>

<style scoped lang="scss">
.lyric-font-card {
  display: grid;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 14px;
  border: 1px solid var(--border-color-subtle, rgba(255, 255, 255, 0.08));
  background: var(--card-bg, rgba(255, 255, 255, 0.03));
}

.lyric-font-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.lyric-font-title-block {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.lyric-font-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.lyric-font-title {
  font-size: 14px;
  font-weight: 600;
}

.lyric-font-desc {
  font-size: 12px;
  opacity: 0.72;
}

.lyric-font-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.lyric-font-body {
  display: grid;
  gap: 12px;
  padding-top: 8px;
  border-top: 1px solid var(--border-color-subtle, rgba(255, 255, 255, 0.08));
}

.lyric-font-preview {
  padding: 14px 16px;
  border-radius: 12px;
  background: linear-gradient(135deg, #243044, #111827);
  color: #fff;

  .preview-label {
    font-size: 11px;
    opacity: 0.65;
    margin-bottom: 6px;
  }

  .preview-main {
    font-size: 20px;
    font-weight: 700;
    line-height: 1.4;
  }

  .preview-sub {
    font-size: 13px;
    opacity: 0.75;
    margin-top: 4px;
  }
}

.lyric-font-section {
  display: grid;
  gap: 8px;
}

.section-label {
  font-size: 12px;
  font-weight: 600;
  opacity: 0.68;
}

.font-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--surface-subtle, rgba(128, 128, 128, 0.08));
}

.font-meta {
  min-width: 0;
  flex: 1;
}

.font-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.font-name {
  font-size: 13.5px;
  font-weight: 600;
}

.font-sub {
  font-size: 12px;
  opacity: 0.7;
  margin-top: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
</style>
