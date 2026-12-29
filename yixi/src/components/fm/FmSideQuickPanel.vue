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

    <!-- K: Scene Band Grid aligned with PM -->
    <div v-else-if="fmStore.activeSource === 'K'" class="side-pane">
      <div class="sec-row">
        <h3><i class="sec-pip" />场景波段</h3>
      </div>
      <div class="side-k-grid">
        <button
          v-for="scene in fmStore.kScenes"
          :key="scene.sceneId"
          type="button"
          class="side-k-card"
          :class="{
            active: !fmStore.kActiveStation && fmStore.kSelectedSceneTagId === scene.tagId,
          }"
          :style="sceneCardStyle(scene)"
          :aria-label="scene.name"
          @click="fmStore.startKgScene(scene)"
        >
          <img
            v-if="getSceneArtUrl(scene)"
            :src="getSceneArtUrl(scene)"
            class="sr-art-probe"
            alt=""
            @load="markArtLoaded(getSceneArtUrl(scene))"
            @error="markArtFailed(getSceneArtUrl(scene))"
          />
          <template v-if="isArtReady(scene)">
            <span
              class="fm-scene-home-art"
              :style="{ backgroundImage: `url(&quot;${getSceneArtUrl(scene)}&quot;)` }"
              aria-hidden="true"
            />
            <span
              class="fm-scene-wave-art"
              :style="{ backgroundImage: `url(&quot;${getSceneArtUrl(scene)}&quot;)` }"
              aria-hidden="true"
            />
          </template>
          <span
            v-else
            class="fm-scene-title"
            :style="{ color: isDark ? '#ffffff' : getScenePalette(scene.sceneId).accent }"
          >
            {{ scene.name }}
          </span>
          <span class="fm-scene-icon" aria-hidden="true">
            <img
              v-if="scene.iconUrl && !failedIconUrls.has(scene.iconUrl)"
              :src="scene.iconUrl"
              alt=""
              class="fm-scene-icon-img"
              loading="lazy"
              @error="markIconFailed(scene.iconUrl)"
            />
            <component
              v-else
              :is="getSceneFallbackIcon(scene.sceneId)"
              :size="22"
              :style="{ color: getScenePalette(scene.sceneId).accent }"
            />
          </span>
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
import { computed, reactive, type Component } from "vue";
import {
  Car,
  Disc3,
  Flame,
  Focus,
  Heart,
  Home,
  Moon,
  Music2,
  Radio,
  RefreshCw,
  Sparkles,
  Zap,
} from "lucide-vue-next";
import { useFmStore, Y_SCENE_ITEMS } from "@/store/fm";
import { useThemeStore } from "@/store/theme";
import type { KgConceptSceneDto } from "@/types/fm";

const fmStore = useFmStore();
const themeStore = useThemeStore();

const isDark = computed(() => themeStore.runtimeProfile.surfaceScheme === "dark");

type ScenePalette = {
  light: string;
  accent: string;
  icon: Component;
};

const DEFAULT_SCENE_PALETTE: ScenePalette = {
  light: "#DCECFF",
  accent: "#4483CA",
  icon: Radio,
};

const SCENE_PALETTES: Record<string, ScenePalette> = {
  red_heart_radio: { light: "#F9E0E5", accent: "#C85977", icon: Heart },
  niche_radio: { light: "#EDE7FB", accent: "#8A66C7", icon: Sparkles },
  hot: { light: "#FFE9D9", accent: "#D97E39", icon: Flame },
  focus: { light: "#DCECFF", accent: "#4483CA", icon: Focus },
  sport: { light: "#D9F1E8", accent: "#398F75", icon: Zap },
  sleep: { light: "#E5E5FA", accent: "#7375C1", icon: Moon },
  travel: { light: "#D9EDF8", accent: "#4A98BF", icon: Car },
  home: { light: "#F9EDDA", accent: "#B58A49", icon: Home },
  party: { light: "#FCE4D8", accent: "#D47750", icon: Music2 },
};

const loadedArtUrls = reactive(new Set<string>());
const failedArtUrls = reactive(new Set<string>());
const failedIconUrls = reactive(new Set<string>());

function getScenePalette(sceneId: string): ScenePalette {
  return SCENE_PALETTES[sceneId] ?? DEFAULT_SCENE_PALETTE;
}

function getSceneFallbackIcon(sceneId: string): Component {
  return getScenePalette(sceneId).icon;
}

function hexToRgb(hex: string): [number, number, number] {
  const clean = hex.replace("#", "");
  const num = Number.parseInt(clean, 16);
  return [(num >> 16) & 255, (num >> 8) & 255, num & 255];
}

function blendHex(baseHex: string, mixHex: string, ratio: number): string {
  const [r1, g1, b1] = hexToRgb(baseHex);
  const [r2, g2, b2] = hexToRgb(mixHex);
  const r = Math.round(r1 + (r2 - r1) * ratio);
  const g = Math.round(g1 + (g2 - g1) * ratio);
  const b = Math.round(b1 + (b2 - b1) * ratio);
  return `rgb(${r}, ${g}, ${b})`;
}

function sceneCardStyle(scene: KgConceptSceneDto): Record<string, string> {
  const palette = getScenePalette(scene.sceneId);
  if (isDark.value) {
    const start = blendHex("#171B26", palette.accent, 0.24);
    return {
      background: `linear-gradient(135deg, ${start}, #1F2433)`,
    };
  }
  const end = blendHex(palette.light, "#FFFFFF", 0.14);
  return {
    background: `linear-gradient(135deg, ${palette.light}, ${end})`,
  };
}

function getSceneArtUrl(scene: KgConceptSceneDto): string {
  if (isDark.value) return scene.homeIconDarkUrl || scene.homeIconUrl || "";
  return scene.homeIconUrl || "";
}

function isArtReady(scene: KgConceptSceneDto): boolean {
  const url = getSceneArtUrl(scene);
  return Boolean(url) && loadedArtUrls.has(url) && !failedArtUrls.has(url);
}

function markArtLoaded(url: string): void {
  if (!url) return;
  loadedArtUrls.add(url);
  failedArtUrls.delete(url);
}

function markArtFailed(url: string): void {
  if (!url) return;
  failedArtUrls.add(url);
}

function markIconFailed(url: string): void {
  if (!url) return;
  failedIconUrls.add(url);
}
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

/* K: 3-column Scene Band Grid aligned with PM item_fm_k_scene */
.side-k-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  flex: 1;
  align-content: start;
}

.side-k-card {
  position: relative;
  height: 64px;
  padding: 0;
  border: 0;
  border-radius: 12px;
  overflow: hidden;
  cursor: pointer;
  background-clip: padding-box;
  transition: transform 0.15s ease, box-shadow 0.16s ease;

  &:hover {
    transform: translateY(-1px);
  }

  &.active {
    box-shadow: inset 0 0 0 1.8px var(--fm-primary), 0 4px 12px rgba(43, 140, 255, 0.18);
  }

  &:focus-visible {
    outline: 2px solid var(--fm-primary);
    outline-offset: 2px;
  }
}

.sr-art-probe {
  position: absolute;
  width: 0;
  height: 0;
  opacity: 0;
  pointer-events: none;
}

.fm-scene-home-art {
  position: absolute;
  inset: 0;
  background-repeat: no-repeat;
  background-position: left top;
  background-size: min(100%, 152px) auto;
  pointer-events: none;
}

.fm-scene-wave-art {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 2px;
  height: 10px;
  background-repeat: no-repeat;
  background-position: left bottom;
  background-size: min(100%, 152px) auto;
  pointer-events: none;
}

.fm-scene-title {
  position: absolute;
  top: 10px;
  left: 10px;
  right: 42px;
  font-size: 13px;
  font-weight: 700;
  line-height: 1.25;
  text-align: left;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  pointer-events: none;
}

.fm-scene-icon {
  position: absolute;
  right: 6px;
  bottom: 4px;
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  pointer-events: none;
}

.fm-scene-icon-img {
  width: 100%;
  height: 100%;
  object-fit: contain;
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
