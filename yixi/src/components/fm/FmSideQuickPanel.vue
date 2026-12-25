<template>
  <aside
    class="fm-side-panel"
    :class="{ 'is-dark-surface': isDark }"
    :data-fm-src="fmStore.activeSource"
  >
    <!-- Y: 3 Vertical Colorful Scene Keys -->
    <div v-if="fmStore.activeSource === 'Y'" class="side-pane">
      <div class="sec-row">
        <h3><i class="sec-pip" />场景电台</h3>
      </div>
      <div class="side-y-list">
        <button
          v-for="item in Y_SCENE_ITEMS"
          :key="item.key"
          type="button"
          class="side-y-key"
          :class="{ active: fmStore.yScene === item.key }"
          :data-scene="item.key"
          @click="fmStore.startWyScene(item.key)"
        >
          <span class="key-well">
            <Zap v-if="item.key === 'EXERCISE'" :size="15" />
            <Disc3 v-else-if="item.key === 'FOCUS'" :size="15" />
            <Moon v-else :size="15" />
          </span>
          <span class="sy-meta">
            <span class="key-title">{{ item.title }}</span>
            <span class="key-sub">{{ item.sub }}</span>
          </span>
          <span class="key-led" />
        </button>
      </div>
    </div>

    <!-- K: 3x3 Colorful Pastel Scene Band Grid -->
    <div v-else-if="fmStore.activeSource === 'K'" class="side-pane">
      <div class="sec-row">
        <h3><i class="sec-pip" />场景波段</h3>
      </div>
      <div class="side-k-grid">
        <button
          v-for="scene in fmStore.kScenes.slice(0, 9)"
          :key="scene.sceneId"
          type="button"
          class="side-k-btn"
          :class="{
            active: !fmStore.kActiveStation && fmStore.kSelectedSceneTagId === scene.tagId,
          }"
          :data-tone="scene.tone"
          @click="fmStore.startKgScene(scene)"
        >
          <span>{{ scene.name }}</span>
          <small>{{ scene.freqMHz.toFixed(1) }}</small>
        </button>
      </div>
    </div>

    <!-- Q: 5 Guess Seeds Compact List -->
    <div v-else class="side-pane">
      <div class="sec-row">
        <h3><i class="sec-pip" />猜你喜欢</h3>
        <button
          type="button"
          class="sec-action-btn"
          :disabled="fmStore.qLoadingSeeds"
          @click="fmStore.refreshQqGuessSeeds(true)"
        >
          <RefreshCw :size="12" :class="{ spinning: fmStore.qLoadingSeeds }" />
          <span>换 5 首</span>
        </button>
      </div>
      <div v-if="fmStore.qGuessSeeds.length" class="side-q-list">
        <button
          v-for="seed in fmStore.qGuessSeeds"
          :key="seed.id"
          type="button"
          class="side-q-item"
          :class="{ active: fmStore.qSelectedSeedId === seed.id }"
          @click="fmStore.loadQqSimilarForSeed(seed, true)"
        >
          <img
            v-if="seed.cover"
            :src="seed.cover"
            :alt="seed.name"
            class="sq-cover"
            loading="lazy"
          />
          <span v-else class="sq-cover sq-cover-fallback">Q</span>
          <span class="sq-t">{{ seed.name }}</span>
          <span class="sq-a">{{ seed.singer }}</span>
        </button>
      </div>
      <div v-else class="side-empty">
        {{ fmStore.qLoadingSeeds ? "正在拉取推荐种子…" : "点击「换 5 首」获取推荐" }}
      </div>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { Disc3, Moon, RefreshCw, Zap } from "lucide-vue-next";
import { useFmStore, Y_SCENE_ITEMS } from "@/store/fm";
import { useThemeStore } from "@/store/theme";

const fmStore = useFmStore();
const themeStore = useThemeStore();

const isDark = computed(() => themeStore.runtimeProfile.surfaceScheme === "dark");
</script>

<style scoped lang="scss">
.fm-side-panel {
  margin-top: 20px;
  margin-bottom: 16px;
  border-radius: 20px;
  padding: 14px 15px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-elevated);
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.side-pane {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.sec-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 2px 10px;
}

.sec-row h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 800;
  color: var(--text-primary);
  display: inline-flex;
  align-items: center;
  gap: 7px;
}

.sec-pip {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--fm-primary, var(--text-accent));
  display: inline-block;
}

.sec-action-btn {
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  font-size: 11px;
  font-weight: 700;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  transition: all 0.16s ease;

  &:hover:not(:disabled) {
    border-color: var(--fm-border, var(--border-strong));
    color: var(--fm-primary, var(--text-accent));
  }

  &:disabled {
    opacity: 0.6;
    cursor: default;
  }
}

.spinning {
  animation: fmSpin 0.9s linear infinite;
}

@keyframes fmSpin {
  from {
    transform: rotate(0deg);
  }
  to {
    transform: rotate(360deg);
  }
}

/* Y: 3 Vertical Colorful Hardware Keys */
.side-y-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex: 1;
  justify-content: space-between;
}

.side-y-key {
  width: 100%;
  text-align: left;
  position: relative;
  border-radius: 13px;
  padding: 9px 12px;
  background: var(--sy-bg);
  border: 1px solid var(--sy-border);
  display: flex;
  align-items: center;
  gap: 11px;
  cursor: pointer;
  transition: transform 0.16s ease, border-color 0.18s ease, box-shadow 0.18s ease;

  &[data-scene="EXERCISE"] {
    --sy-bg: linear-gradient(135deg, #fff6e5 0%, #fffbf2 100%);
    --sy-border: rgba(245, 158, 11, 0.24);
    --sy-accent: #f59e0b;
    --sy-grad: linear-gradient(135deg, #fbbf24 0%, #f59e0b 100%);
    --sy-well: rgba(245, 158, 11, 0.14);
    --sy-shadow: 0 6px 16px rgba(245, 158, 11, 0.24);
  }

  &[data-scene="FOCUS"] {
    --sy-bg: linear-gradient(135deg, #e8f5ff 0%, #f5faff 100%);
    --sy-border: rgba(14, 165, 233, 0.24);
    --sy-accent: #0ea5e9;
    --sy-grad: linear-gradient(135deg, #38bdf8 0%, #0284c7 100%);
    --sy-well: rgba(14, 165, 233, 0.14);
    --sy-shadow: 0 6px 16px rgba(14, 165, 233, 0.24);
  }

  &[data-scene="NIGHT_EMO"] {
    --sy-bg: linear-gradient(135deg, #f3edff 0%, #faf7ff 100%);
    --sy-border: rgba(139, 92, 246, 0.24);
    --sy-accent: #8b5cf6;
    --sy-grad: linear-gradient(135deg, #a78bfa 0%, #7c3aed 100%);
    --sy-well: rgba(139, 92, 246, 0.14);
    --sy-shadow: 0 6px 16px rgba(139, 92, 246, 0.24);
  }

  &:hover {
    transform: translateY(-1px);
    border-color: var(--sy-accent);
  }

  &.active {
    border-color: var(--sy-accent);
    box-shadow: var(--sy-shadow);
  }
}

.is-dark-surface {
  .side-y-key[data-scene="EXERCISE"] {
    --sy-bg: linear-gradient(135deg, rgba(245, 158, 11, 0.2) 0%, rgba(28, 30, 40, 0.85) 100%);
    --sy-border: rgba(251, 191, 36, 0.28);
    --sy-accent: #fbbf24;
    --sy-well: rgba(245, 158, 11, 0.22);
  }

  .side-y-key[data-scene="FOCUS"] {
    --sy-bg: linear-gradient(135deg, rgba(14, 165, 233, 0.2) 0%, rgba(28, 30, 40, 0.85) 100%);
    --sy-border: rgba(56, 189, 248, 0.28);
    --sy-accent: #38bdf8;
    --sy-well: rgba(14, 165, 233, 0.22);
  }

  .side-y-key[data-scene="NIGHT_EMO"] {
    --sy-bg: linear-gradient(135deg, rgba(139, 92, 246, 0.22) 0%, rgba(28, 30, 40, 0.85) 100%);
    --sy-border: rgba(167, 139, 250, 0.28);
    --sy-accent: #a78bfa;
    --sy-well: rgba(139, 92, 246, 0.22);
  }
}

.key-well {
  width: 30px;
  height: 30px;
  border-radius: 9px;
  flex-shrink: 0;
  background: var(--sy-well);
  color: var(--sy-accent);
  display: grid;
  place-items: center;
}

.side-y-key.active .key-well {
  background: var(--sy-grad);
  color: #ffffff;
  box-shadow: var(--sy-shadow);
}

.sy-meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.key-title {
  font-size: 13px;
  font-weight: 800;
  line-height: 1.25;
  color: var(--text-primary);
}

.key-sub {
  font-size: 11px;
  color: var(--text-secondary);
  margin-top: 1px;
}

.key-led {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--sy-accent);
  opacity: 0.35;
}

.side-y-key.active .key-led {
  opacity: 1;
  box-shadow: 0 0 8px var(--sy-accent);
}

/* K: 3x3 Colorful Pastel Scene Band Grid */
.side-k-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
  flex: 1;
  align-content: space-between;
}

.side-k-btn {
  border: 1px solid var(--sk-border);
  background: var(--sk-bg);
  color: var(--sk-text);
  border-radius: 12px;
  padding: 10px 6px;
  font-size: 12.5px;
  font-weight: 800;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  transition: transform 0.16s ease, filter 0.16s ease, box-shadow 0.16s ease;

  small {
    font-size: 9.5px;
    font-weight: 700;
    opacity: 0.72;
    font-variant-numeric: tabular-nums;
  }

  &:hover {
    transform: translateY(-1px);
    filter: brightness(0.98);
  }

  &.active {
    background: var(--sk-grad);
    border-color: transparent;
    color: #ffffff;
    box-shadow: var(--sk-sh);

    small {
      color: rgba(255, 255, 255, 0.88);
      opacity: 1;
    }
  }

  &[data-tone="rose"] {
    --sk-bg: linear-gradient(135deg, #fff0f3, #fff8fa);
    --sk-border: rgba(244, 63, 94, 0.22);
    --sk-text: #be123c;
    --sk-grad: linear-gradient(135deg, #fb7185, #e11d48);
    --sk-sh: 0 6px 14px rgba(244, 63, 94, 0.26);
  }
  &[data-tone="violet"] {
    --sk-bg: linear-gradient(135deg, #f4f0ff, #faf8ff);
    --sk-border: rgba(139, 92, 246, 0.22);
    --sk-text: #6d28d9;
    --sk-grad: linear-gradient(135deg, #a78bfa, #7c3aed);
    --sk-sh: 0 6px 14px rgba(139, 92, 246, 0.26);
  }
  &[data-tone="amber"] {
    --sk-bg: linear-gradient(135deg, #fff6e5, #fffbf2);
    --sk-border: rgba(245, 158, 11, 0.24);
    --sk-text: #b45309;
    --sk-grad: linear-gradient(135deg, #fbbf24, #f59e0b);
    --sk-sh: 0 6px 14px rgba(245, 158, 11, 0.26);
  }
  &[data-tone="sky"] {
    --sk-bg: linear-gradient(135deg, #eaf5ff, #f6fbff);
    --sk-border: rgba(14, 165, 233, 0.24);
    --sk-text: #0369a1;
    --sk-grad: linear-gradient(135deg, #38bdf8, #0284c7);
    --sk-sh: 0 6px 14px rgba(14, 165, 233, 0.26);
  }
  &[data-tone="emerald"] {
    --sk-bg: linear-gradient(135deg, #eafcf4, #f6fefa);
    --sk-border: rgba(16, 185, 129, 0.24);
    --sk-text: #047857;
    --sk-grad: linear-gradient(135deg, #34d399, #059669);
    --sk-sh: 0 6px 14px rgba(16, 185, 129, 0.26);
  }
  &[data-tone="indigo"] {
    --sk-bg: linear-gradient(135deg, #eef2ff, #f8f9ff);
    --sk-border: rgba(99, 102, 241, 0.22);
    --sk-text: #4338ca;
    --sk-grad: linear-gradient(135deg, #818cf8, #4f46e5);
    --sk-sh: 0 6px 14px rgba(99, 102, 241, 0.26);
  }
  &[data-tone="cyan"] {
    --sk-bg: linear-gradient(135deg, #e8fafe, #f5fdff);
    --sk-border: rgba(6, 182, 212, 0.24);
    --sk-text: #0e7490;
    --sk-grad: linear-gradient(135deg, #22d3ee, #0891b2);
    --sk-sh: 0 6px 14px rgba(6, 182, 212, 0.26);
  }
  &[data-tone="orange"] {
    --sk-bg: linear-gradient(135deg, #fff2e8, #fff9f5);
    --sk-border: rgba(249, 115, 22, 0.24);
    --sk-text: #c2410c;
    --sk-grad: linear-gradient(135deg, #fb923c, #ea580c);
    --sk-sh: 0 6px 14px rgba(249, 115, 22, 0.26);
  }
  &[data-tone="pink"] {
    --sk-bg: linear-gradient(135deg, #fdf0f8, #fef8fc);
    --sk-border: rgba(236, 72, 153, 0.22);
    --sk-text: #be185d;
    --sk-grad: linear-gradient(135deg, #f472b6, #db2777);
    --sk-sh: 0 6px 14px rgba(236, 72, 153, 0.26);
  }
}

.is-dark-surface {
  .side-k-btn[data-tone="rose"] {
    --sk-bg: rgba(244, 63, 94, 0.16);
    --sk-border: rgba(251, 113, 133, 0.28);
    --sk-text: #fda4af;
  }
  .side-k-btn[data-tone="violet"] {
    --sk-bg: rgba(139, 92, 246, 0.18);
    --sk-border: rgba(167, 139, 250, 0.28);
    --sk-text: #c4b5fd;
  }
  .side-k-btn[data-tone="amber"] {
    --sk-bg: rgba(245, 158, 11, 0.16);
    --sk-border: rgba(251, 191, 36, 0.28);
    --sk-text: #fcd34d;
  }
  .side-k-btn[data-tone="sky"] {
    --sk-bg: rgba(14, 165, 233, 0.16);
    --sk-border: rgba(56, 189, 248, 0.28);
    --sk-text: #7dd3fc;
  }
  .side-k-btn[data-tone="emerald"] {
    --sk-bg: rgba(16, 185, 129, 0.16);
    --sk-border: rgba(52, 211, 153, 0.28);
    --sk-text: #6ee7b7;
  }
  .side-k-btn[data-tone="indigo"] {
    --sk-bg: rgba(99, 102, 241, 0.18);
    --sk-border: rgba(129, 140, 248, 0.28);
    --sk-text: #a5b4fc;
  }
  .side-k-btn[data-tone="cyan"] {
    --sk-bg: rgba(6, 182, 212, 0.16);
    --sk-border: rgba(34, 211, 238, 0.28);
    --sk-text: #67e8f9;
  }
  .side-k-btn[data-tone="orange"] {
    --sk-bg: rgba(249, 115, 22, 0.16);
    --sk-border: rgba(251, 146, 60, 0.28);
    --sk-text: #fdba74;
  }
  .side-k-btn[data-tone="pink"] {
    --sk-bg: rgba(236, 72, 153, 0.16);
    --sk-border: rgba(244, 114, 182, 0.28);
    --sk-text: #f9a8d4;
  }
}

/* Q: 5 Guess Seeds List */
.side-q-list {
  display: flex;
  flex-direction: column;
  gap: 5px;
  flex: 1;
  justify-content: space-between;
}

.side-q-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 5px 8px;
  border-radius: 11px;
  background: var(--surface-input);
  border: 1px solid transparent;
  cursor: pointer;
  color: var(--text-primary);
  text-align: left;
  transition: all 0.15s ease;

  &:hover {
    border-color: var(--fm-border, var(--border-strong));
    background: var(--surface-control-hover);
  }

  &.active {
    background: var(--fm-soft, var(--surface-row-playing));
    border-color: var(--fm-border, var(--border-row-playing));

    .sq-t {
      color: var(--fm-primary, var(--text-accent));
    }
  }
}

.sq-cover {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
}

.sq-cover-fallback {
  display: grid;
  place-items: center;
  font-size: 11px;
  font-weight: 800;
  background: var(--fm-soft, var(--surface-control-hover));
  color: var(--fm-primary, var(--text-accent));
}

.sq-t {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.sq-a {
  font-size: 11px;
  color: var(--text-secondary);
  flex-shrink: 0;
  max-width: 90px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.side-empty {
  flex: 1;
  display: grid;
  place-items: center;
  color: var(--text-tertiary);
  font-size: 12px;
}
</style>
