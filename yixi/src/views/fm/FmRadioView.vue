<template>
  <div
    class="fm-radio-page"
    :class="[`source-${fmStore.activeSource}`, { 'is-dark-surface': isDark }]"
  >
    <div class="fm-page-head">
      <div class="fm-page-title">
        <h1>FM 电台</h1>
      </div>

      <div class="fm-head-controls">
        <button
          type="button"
          class="sound-toggle-btn"
          :class="{ active: fmStore.faderSoundEnabled }"
          :title="fmStore.faderSoundEnabled ? '关闭推杆棘轮音效' : '开启推杆棘轮音效'"
          @click="fmStore.faderSoundEnabled = !fmStore.faderSoundEnabled"
        >
          <Volume2 v-if="fmStore.faderSoundEnabled" :size="14" />
          <VolumeX v-else :size="14" />
          <span>棘轮声</span>
        </button>

        <div class="fm-source-seg" role="tablist" aria-label="FM 音源切换">
          <button
            v-for="src in SOURCES"
            :key="src"
            type="button"
            role="tab"
            :aria-selected="fmStore.activeSource === src"
            class="fm-seg-item"
            :class="{ active: fmStore.activeSource === src }"
            @click="fmStore.setActiveSource(src)"
          >
            <span class="src-dot" :class="src" />
            <span>{{ src }}</span>
          </button>
        </div>
      </div>
    </div>

    <div v-if="!fmStore.activeSourceAvailable" class="fm-unavailable-banner">
      <div class="unavail-text">
        当前环境暂未启用 {{ fmStore.activeSource }} 音源，请切换至其他可用音源收听。
      </div>
      <div class="unavail-actions">
        <button
          v-for="src in availableFallbackSources"
          :key="src"
          type="button"
          class="unavail-btn"
          @click="fmStore.setActiveSource(src)"
        >
          <Radio :size="13" />
          <span>切换至 {{ src }}</span>
        </button>
      </div>
    </div>

    <template v-else>
      <div v-if="fmStore.errorMessage" class="fm-error-tip">
        {{ fmStore.errorMessage }}
      </div>

      <!-- Top Hero Row: 596px Compact Hardware Radio + Right Quick Panel -->
      <div class="hero-row">
        <DesktopFmRadioCanvas />
        <FmSideQuickPanel />
      </div>

      <!-- Below-Radio Workspaces -->
      <div class="workspace-wrap">
        <FmWorkspaceY v-if="fmStore.activeSource === 'Y'" />
        <FmWorkspaceK v-else-if="fmStore.activeSource === 'K'" />
        <FmWorkspaceQ v-else />
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onActivated, onMounted } from "vue";
import { Radio, Volume2, VolumeX } from "lucide-vue-next";
import DesktopFmRadioCanvas from "@/components/fm/DesktopFmRadioCanvas.vue";
import FmSideQuickPanel from "@/components/fm/FmSideQuickPanel.vue";
import FmWorkspaceK from "@/components/fm/FmWorkspaceK.vue";
import FmWorkspaceQ from "@/components/fm/FmWorkspaceQ.vue";
import FmWorkspaceY from "@/components/fm/FmWorkspaceY.vue";
import { useFmStore } from "@/store/fm";
import { useThemeStore } from "@/store/theme";
import type { FmSource } from "@/types/fm";

defineOptions({
  name: "FmRadioView",
});

const SOURCES: FmSource[] = ["Y", "K", "Q"];

const fmStore = useFmStore();
const themeStore = useThemeStore();

const isDark = computed(() => themeStore.runtimeProfile.surfaceScheme === "dark");

const availableFallbackSources = computed(() =>
  SOURCES.filter((src) => src !== fmStore.activeSource && fmStore.isSourceAvailable(src)),
);

onMounted(() => {
  void fmStore.ensureSourceLoaded(fmStore.activeSource);
});

onActivated(() => {
  void fmStore.ensureSourceLoaded(fmStore.activeSource);
});
</script>

<style scoped lang="scss">
.fm-radio-page {
  width: 100%;
  max-width: 980px;
  margin: 0 auto;
  padding: 6px 4px 24px;
  color: var(--text-primary);

  /* Default Y: Clean Soft Red */
  --fm-primary: #ef6b7e;
  --fm-light: #fba8b5;
  --fm-grad: linear-gradient(135deg, #fca9b6 0%, #ef6b7e 100%);
  --fm-soft: rgba(239, 107, 126, 0.11);
  --fm-border: rgba(239, 107, 126, 0.3);
  --fm-shadow: 0 7px 18px rgba(239, 107, 126, 0.22);

  &.source-K {
    --fm-primary: #2b8cff;
    --fm-light: #7cc4ff;
    --fm-grad: linear-gradient(135deg, #86caff 0%, #2b8cff 100%);
    --fm-soft: rgba(43, 140, 255, 0.11);
    --fm-border: rgba(43, 140, 255, 0.3);
    --fm-shadow: 0 7px 18px rgba(43, 140, 255, 0.22);
  }

  &.source-Q {
    --fm-primary: #34be89;
    --fm-light: #80e2bb;
    --fm-grad: linear-gradient(135deg, #83e4bd 0%, #34be89 100%);
    --fm-soft: rgba(52, 190, 137, 0.11);
    --fm-border: rgba(52, 190, 137, 0.3);
    --fm-shadow: 0 7px 18px rgba(52, 190, 137, 0.22);
  }

  &.is-dark-surface {
    --fm-primary: #f47a8c;
    --fm-light: #fdb3be;
    --fm-grad: linear-gradient(135deg, #fba5b2 0%, #ec6579 100%);
    --fm-soft: rgba(244, 122, 140, 0.18);
    --fm-border: rgba(251, 165, 178, 0.34);
    --fm-shadow: 0 8px 20px rgba(239, 107, 126, 0.26);

    &.source-K {
      --fm-primary: #4da3ff;
      --fm-light: #96ccff;
      --fm-grad: linear-gradient(135deg, #7cc2ff 0%, #3b93ff 100%);
      --fm-soft: rgba(77, 163, 255, 0.18);
      --fm-border: rgba(124, 194, 255, 0.34);
      --fm-shadow: 0 8px 20px rgba(43, 140, 255, 0.28);
    }

    &.source-Q {
      --fm-primary: #4cd4a0;
      --fm-light: #96ebd0;
      --fm-grad: linear-gradient(135deg, #7ee5be 0%, #37c28d 100%);
      --fm-soft: rgba(76, 212, 160, 0.18);
      --fm-border: rgba(126, 229, 190, 0.34);
      --fm-shadow: 0 8px 20px rgba(52, 190, 137, 0.26);
    }
  }
}

.fm-page-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 14px;
  gap: 16px;
}

.fm-page-title h1 {
  margin: 0;
  font-size: 22px;
  font-weight: 800;
  letter-spacing: -0.015em;
  color: var(--text-primary);
}

.fm-head-controls {
  display: flex;
  align-items: center;
  gap: 10px;
}

.sound-toggle-btn {
  height: 32px;
  padding: 0 12px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  cursor: pointer;
  transition: all 0.16s ease;

  &:hover {
    color: var(--text-primary);
    border-color: var(--fm-border);
  }

  &.active {
    color: var(--fm-primary);
    border-color: var(--fm-border);
    background: var(--fm-soft);
  }
}

.fm-source-seg {
  display: grid;
  grid-template-columns: repeat(3, 72px);
  gap: 5px;
  padding: 4px;
  border-radius: 14px;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
}

.fm-seg-item {
  border: none;
  background: transparent;
  color: var(--text-secondary);
  height: 32px;
  border-radius: 10px;
  font-size: 13px;
  font-weight: 800;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  cursor: pointer;
  transition: all 0.2s cubic-bezier(0.22, 1, 0.36, 1);

  &.active {
    background: var(--surface-card);
    color: var(--text-primary);
    box-shadow: var(--shadow-elevated);
  }
}

.src-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;

  &.Y {
    background: linear-gradient(135deg, #fca9b6, #ef6b7e);
  }
  &.K {
    background: linear-gradient(135deg, #86caff, #2b8cff);
  }
  &.Q {
    background: linear-gradient(135deg, #83e4bd, #34be89);
  }
}

.hero-row {
  width: 100%;
  margin: 0 auto 18px;
  display: grid;
  grid-template-columns: 596px minmax(0, 1fr);
  gap: 16px;
  align-items: stretch;
}

@media (max-width: 1060px) {
  .hero-row {
    grid-template-columns: minmax(0, 1fr);
  }
}

.workspace-wrap {
  width: 100%;
}

.fm-error-tip {
  margin-bottom: 12px;
  padding: 9px 14px;
  border-radius: var(--radius-control);
  background: var(--fm-soft);
  border: 1px solid var(--fm-border);
  color: var(--fm-primary);
  font-size: 12.5px;
  font-weight: 600;
}

.fm-unavailable-banner {
  border-radius: 18px;
  padding: 28px 24px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-elevated);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  text-align: center;
}

.unavail-text {
  font-size: 13.5px;
  color: var(--text-secondary);
}

.unavail-actions {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}

.unavail-btn {
  height: 34px;
  padding: 0 15px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  font-size: 12.5px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  cursor: pointer;

  &:hover {
    border-color: var(--fm-border);
    color: var(--fm-primary);
  }
}
</style>
