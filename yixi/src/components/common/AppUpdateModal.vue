<template>
  <AppModal
    :show="updateModalVisible"
    title=""
    :width="540"
    :closable="false"
    :mask-closable="!isForceUpdate"
    :close-on-esc="!isForceUpdate"
    :close-disabled="isForceUpdate"
    @update:show="handleModalShowChange"
  >
    <template #header>
      <div class="update-header">
        <div class="header-left">
          <div class="header-title">发现新版本</div>
          <div v-if="releaseTimeText" class="header-time">{{ releaseTimeText }}</div>
        </div>
        <button
          type="button"
          class="btn-skip"
          :class="isForceUpdate ? 'is-locked' : 'is-skippable'"
          :style="!isForceUpdate ? skipButtonStyle : undefined"
          @click="handleSkipClick"
        >
          {{ skipButtonLabel }}
        </button>
      </div>
    </template>

    <div class="update-body">
      <div v-if="isForceUpdate" class="force-banner">
        <n-icon :component="Lock" :size="15" />
        <span>此版本为重要强制更新，当前不可跳过或关闭，请完成更新后继续使用</span>
      </div>

      <!-- App Store 风格信息行 -->
      <div class="app-store-head">
        <div class="app-icon-box">
          <img
            :src="effectiveIconSrc"
            :alt="effectiveAppName"
            @error="iconLoadFailed = true"
          />
        </div>
        <div class="app-meta">
          <div class="app-name">{{ effectiveAppName }}</div>
          <div class="app-ver-row">
            <span class="ver-pill">v{{ versionLabel }}</span>
            <span v-if="updateModalState?.simulated" class="ver-sub">开发环境模拟更新</span>
          </div>
        </div>
      </div>

      <!-- 主按钮 + 对半开次要按钮 -->
      <div class="action-stack">
        <button
          type="button"
          class="btn-primary-pill"
          :class="{
            'is-downloading': isDownloading,
            'is-high-fill': isDownloading && downloadPercent >= 54,
          }"
          :style="!isDownloading ? updateButtonStyle : undefined"
          :disabled="isPrimaryDisabled"
          @click="handlePrimaryAction"
        >
          <span
            v-if="isDownloading"
            class="btn-progress-fill"
            :style="{ width: `${downloadPercent}%` }"
          />
          <span class="btn-label">
            <n-icon
              v-if="!isDownloading"
              :component="isDownloaded ? Check : Download"
              :size="17"
            />
            <span>{{ primaryButtonLabel }}</span>
          </span>
        </button>

        <div v-if="showBackupButton || showOfficialButton" class="secondary-row">
          <button
            v-if="showBackupButton"
            type="button"
            class="btn-half-pill btn-accel"
            :style="backupButtonStyle"
            :disabled="isBackupDisabled"
            @click="handleBackupDownload"
          >
            <n-icon :component="Zap" :size="15" />
            <span>{{ backupButtonLabel }}</span>
          </button>

          <button
            v-if="showOfficialButton"
            type="button"
            class="btn-half-pill btn-official"
            :disabled="isDownloading"
            @click="handleOpenOfficial"
          >
            <n-icon :component="Globe" :size="15" />
            <span>官网更新</span>
          </button>
        </div>
      </div>

      <!-- 更新日志 -->
      <section v-if="changelogLines.length > 0" class="section-block">
        <div class="section-head">
          <div class="section-title">更新内容</div>
          <div class="section-badge">{{ changelogLines.length }} 项更新</div>
        </div>
        <ul class="changelog-list">
          <li v-for="(line, idx) in changelogLines" :key="idx" class="changelog-item">
            <span class="changelog-dot" />
            <span>{{ line }}</span>
          </li>
        </ul>
      </section>

      <!-- 新功能预览：独立横向滚动图片画廊组件 -->
      <section v-if="previewImages.length > 0" class="section-block">
        <div class="section-head">
          <div class="section-title">新功能预览</div>
          <div class="section-badge">滚轮横滑 · 点击放大</div>
        </div>
        <AppImageGalleryStrip :images="previewImages" alt-prefix="新功能预览" />
      </section>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NIcon } from "naive-ui";
import { Check, Download, Globe, Lock, Zap } from "lucide-vue-next";
import defaultAppIcon from "@/assets/pisamusic_icon_1024.png";
import AppModal from "./AppModal.vue";
import AppImageGalleryStrip from "./AppImageGalleryStrip.vue";
import { useAppUpdateDialog } from "@/composables/useAppUpdateDialog";
import electronAPI from "@/utils/electron";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { normalizeReleaseNotes, normalizeVersionLabel } from "@/utils/updaterNotes";
import {
  requestBackupUpdateDownload,
  requestUpdateDownload,
  updateDownloadPending,
  updateDownloadRoute,
} from "@/utils/updaterDownload";

defineOptions({ name: "AppUpdateModal" });

const DEFAULT_APP_NAME = "Pisa Music";
const DEFAULT_OFFICIAL_URL = "https://pisamusic.partialy.cn";

const { updateModalVisible, updateModalState, closeUpdateModal } = useAppUpdateDialog();
const iconLoadFailed = ref(false);

watch(
  () => updateModalState.value?.appIconUrl,
  () => {
    iconLoadFailed.value = false;
  },
);

const isForceUpdate = computed(() => Boolean(updateModalState.value?.forceUpdate));
const isDownloading = computed(
  () => updateModalState.value?.status === "downloading" || updateDownloadPending.value,
);
const isDownloaded = computed(() => updateModalState.value?.status === "downloaded");
const downloadPercent = computed(() => {
  const raw = updateModalState.value?.progress?.percent ?? 0;
  return Math.max(0, Math.min(100, Math.round(raw)));
});

const versionLabel = computed(() =>
  normalizeVersionLabel(updateModalState.value?.updateInfo?.version),
);

const releaseTimeText = computed(() => {
  const raw =
    updateModalState.value?.updateTime?.trim() ||
    updateModalState.value?.updateInfo?.releaseDate?.trim() ||
    "";
  return raw;
});

const effectiveAppName = computed(
  () => updateModalState.value?.appName?.trim() || DEFAULT_APP_NAME,
);

const effectiveIconSrc = computed(() => {
  const url = updateModalState.value?.appIconUrl?.trim();
  if (!url || iconLoadFailed.value) return defaultAppIcon;
  return url;
});

const officialUrl = computed(
  () => updateModalState.value?.officialUrl?.trim() || DEFAULT_OFFICIAL_URL,
);

const showBackupButton = computed(
  () => Boolean(updateModalState.value?.backupDownloadAvailable) && !isDownloaded.value,
);
const showOfficialButton = computed(() => Boolean(officialUrl.value));

const isPrimaryDisabled = computed(
  () => Boolean(updateModalState.value?.simulated) || isDownloading.value,
);
const isBackupDisabled = computed(
  () =>
    Boolean(updateModalState.value?.simulated) ||
    (updateDownloadPending.value && updateDownloadRoute.value === "backup"),
);

function normalizeHexColor(raw?: string | null): string | null {
  const trimmed = typeof raw === "string" ? raw.trim() : "";
  if (!trimmed) return null;
  const hex = trimmed.startsWith("#") ? trimmed.slice(1) : trimmed;
  if (/^[0-9a-fA-F]{3}$/.test(hex)) {
    return `#${hex.split("").map((c) => c + c).join("").toUpperCase()}`;
  }
  if (/^[0-9a-fA-F]{6}$/.test(hex)) {
    return `#${hex.toUpperCase()}`;
  }
  return null;
}

function mixHexColor(hex: string, target: number, ratio: number): string {
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  const clamp = (n: number) => Math.max(0, Math.min(255, Math.round(n)));
  return `#${[
    clamp(r + (target - r) * ratio),
    clamp(g + (target - g) * ratio),
    clamp(b + (target - b) * ratio),
  ]
    .map((v) => v.toString(16).padStart(2, "0"))
    .join("")}`;
}

function buildGradientButtonStyle(rawColor?: string | null): Record<string, string> | undefined {
  const hex = normalizeHexColor(rawColor);
  if (!hex) return undefined;
  const start = mixHexColor(hex, 255, 0.24);
  const end = mixHexColor(hex, 0, 0.12);
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  const luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
  return {
    background: `linear-gradient(135deg, ${start} 0%, ${end} 100%)`,
    color: luminance > 0.72 ? "#111827" : "#FFFFFF",
    boxShadow: `0 4px 12px rgba(${r}, ${g}, ${b}, 0.28)`,
  };
}

const skipButtonLabel = computed(
  () => updateModalState.value?.skipButtonText?.trim() || "跳过更新",
);
const skipButtonStyle = computed(() =>
  buildGradientButtonStyle(updateModalState.value?.skipButtonColor),
);
const updateButtonStyle = computed(() =>
  buildGradientButtonStyle(updateModalState.value?.updateButtonColor),
);
const backupButtonLabel = computed(
  () => updateModalState.value?.backupButtonText?.trim() || "加速下载",
);
const backupButtonStyle = computed(() =>
  buildGradientButtonStyle(updateModalState.value?.backupButtonColor),
);

const primaryButtonLabel = computed(() => {
  if (isDownloaded.value) return "下载完成 · 立即重启安装";
  if (isDownloading.value) {
    const prefix =
      updateModalState.value?.downloadRoute === "backup" || updateDownloadRoute.value === "backup"
        ? "加速下载中"
        : "正在下载";
    return `${prefix} ${downloadPercent.value}%`;
  }
  return updateModalState.value?.updateButtonText?.trim() || "立即更新";
});

const changelogLines = computed(() => {
  const raw = normalizeReleaseNotes(updateModalState.value?.updateInfo?.releaseNotes, "");
  return raw
    .split(/[\n;；]+/)
    .map((line) => line.trim())
    .filter(Boolean);
});

const previewImages = computed(() =>
  Array.isArray(updateModalState.value?.previewImages)
    ? updateModalState.value.previewImages.map((item) => String(item ?? "").trim()).filter(Boolean)
    : [],
);

function handleModalShowChange(nextShow: boolean) {
  if (!nextShow) {
    if (isForceUpdate.value) {
      window.$message?.warning("当前版本不可跳过");
      return;
    }
    closeUpdateModal();
  }
}

function handleSkipClick() {
  if (isForceUpdate.value) {
    window.$message?.warning("当前版本不可跳过");
    return;
  }
  closeUpdateModal();
}

async function handlePrimaryAction() {
  if (isDownloaded.value) {
    await electronAPI.quitAndInstallUpdate?.();
    return;
  }
  if (isPrimaryDisabled.value) return;
  await requestUpdateDownload({ route: "primary" });
}

async function handleBackupDownload() {
  if (isBackupDisabled.value) return;
  await requestBackupUpdateDownload();
}

async function handleOpenOfficial() {
  const url = officialUrl.value;
  if (!url) return;
  try {
    await electronAPI.openUrl({ url, mode: "external" });
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  }
}
</script>

<style scoped lang="scss">
.update-header {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.header-left {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.header-title {
  font-size: 19px;
  font-weight: 800;
  color: var(--text-primary);
  line-height: 1.25;
}

.header-time {
  font-size: 12px;
  color: var(--text-secondary);
}

.btn-skip {
  flex-shrink: 0;
  height: 30px;
  padding: 0 14px;
  border-radius: 999px;
  border: none;
  font-size: 12.5px;
  font-weight: 700;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: transform 0.14s ease, filter 0.15s ease;

  &:active {
    transform: scale(0.96);
  }

  &.is-skippable {
    color: #ffffff;
    background: linear-gradient(135deg, #56ccf2 0%, #2f80ed 100%);
    box-shadow: 0 4px 12px rgba(47, 128, 237, 0.26);

    &:hover {
      filter: brightness(1.06);
    }
  }

  &.is-locked {
    color: var(--text-tertiary);
    background: var(--surface-input);
    border: 1px solid var(--border-subtle);
    cursor: not-allowed;
  }
}

.update-body {
  max-height: min(64vh, 560px);
  overflow-y: auto;
  padding-right: 2px;
}

.force-banner {
  margin-bottom: 14px;
  padding: 8px 12px;
  border-radius: 12px;
  background: rgba(245, 158, 11, 0.12);
  border: 1px solid rgba(245, 158, 11, 0.28);
  color: #d97706;
  font-size: 12px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 7px;
}

.app-store-head {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 2px 0 16px;
}

.app-icon-box {
  width: 60px;
  height: 60px;
  border-radius: 15px;
  overflow: hidden;
  flex-shrink: 0;
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);

  img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    display: block;
  }
}

.app-meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.app-name {
  font-size: 17.5px;
  font-weight: 800;
  color: var(--text-primary);
  line-height: 1.2;
}

.app-ver-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ver-pill {
  font-size: 12px;
  font-weight: 700;
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--surface-row-selected);
  color: var(--text-accent);
}

.ver-sub {
  font-size: 12px;
  color: var(--text-secondary);
}

.action-stack {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-bottom: 16px;
}

.btn-primary-pill {
  position: relative;
  width: 100%;
  height: 44px;
  border-radius: 999px;
  border: none;
  overflow: hidden;
  cursor: pointer;
  color: #ffffff;
  font-size: 14.5px;
  font-weight: 800;
  background: linear-gradient(135deg, #29b6f6 0%, #0077ff 56%, #2563eb 100%);
  box-shadow: 0 8px 20px rgba(0, 119, 255, 0.26);
  display: flex;
  align-items: center;
  justify-content: center;
  transition: transform 0.14s ease, filter 0.15s ease, opacity 0.15s ease;

  &:hover:not(:disabled) {
    filter: brightness(1.05);
  }

  &:active:not(:disabled) {
    transform: scale(0.99);
  }

  &:disabled:not(.is-downloading) {
    opacity: 0.56;
    cursor: not-allowed;
  }

  &.is-downloading {
    background: var(--surface-row-selected);
    color: var(--text-accent);
    box-shadow: inset 0 0 0 1px var(--border-row-selected);
    cursor: default;
  }

  &.is-high-fill {
    color: #ffffff;
  }
}

.btn-progress-fill {
  position: absolute;
  inset: 0 auto 0 0;
  background: linear-gradient(135deg, #38bdf8 0%, #0077ff 100%);
  transition: width 0.2s linear;
  z-index: 0;
}

.btn-label {
  position: relative;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  gap: 7px;
}

.secondary-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.btn-half-pill {
  flex: 1;
  min-width: 0;
  height: 38px;
  padding: 0 14px;
  border-radius: 999px;
  border: 1px solid transparent;
  font-size: 13px;
  font-weight: 700;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  transition: transform 0.14s ease, filter 0.15s ease, opacity 0.15s ease;

  &:hover:not(:disabled) {
    filter: brightness(0.97);
  }

  &:active:not(:disabled) {
    transform: scale(0.985);
  }

  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}

.btn-accel {
  color: #059669;
  background: rgba(16, 185, 129, 0.14);
  border-color: rgba(16, 185, 129, 0.28);
}

.btn-official {
  color: var(--text-primary);
  background: var(--surface-input);
  border-color: var(--border-subtle);
}

.section-block {
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--border-subtle);
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.section-title {
  font-size: 14.5px;
  font-weight: 800;
  color: var(--text-primary);
}

.section-badge {
  font-size: 12px;
  color: var(--text-tertiary);
}

.changelog-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.changelog-item {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  font-size: 13.5px;
  line-height: 1.56;
  color: var(--text-secondary);
}

.changelog-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  margin-top: 8px;
  flex-shrink: 0;
  background: linear-gradient(135deg, #38bdf8, #0077ff);
}
</style>
