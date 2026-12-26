<template>
  <section class="fm-workspace-y">
    <div class="grid-2col">
      <!-- Left: BPM Fader + Recent Single-Track History -->
      <div>
        <div class="hw-fader-module">
          <div class="fader-head">
            <div class="fader-title">
              <span class="fader-dot" :style="{ animationDuration: pulseDuration }" />
              <span>跑步步频调谐</span>
            </div>
            <div class="fader-readout">
              <b>{{ fmStore.yBpm }}</b>
              <small>BPM</small>
            </div>
          </div>

          <div class="fader-body">
            <div class="fader-track-wrap">
              <input
                v-model.number="fmStore.yBpm"
                type="range"
                class="tactile-range"
                min="100"
                max="180"
                step="5"
              />
              <div class="fader-ticks">
                <span>100</span>
                <span>120</span>
                <span>140</span>
                <span>160</span>
                <span>180</span>
              </div>
            </div>
            <button
              type="button"
              class="fader-launch-btn"
              @click="fmStore.startWySportBpm(fmStore.yBpm)"
            >
              <Play :size="13" fill="currentColor" />
              <span>开启步频</span>
            </button>
          </div>
        </div>

        <div class="sec-row mt">
          <h3><i class="sec-pip" />本次单曲 FM 历史（点按回听）</h3>
        </div>
        <div class="hw-panel-box">
          <div v-if="fmStore.fmHistory.length" class="history-strip">
            <button
              v-for="song in fmStore.fmHistory.slice(0, 8)"
              :key="`${song.source}:${song.id}`"
              type="button"
              class="history-mini"
              @click="fmStore.playHistorySong(song)"
            >
              <img
                v-if="song.cover"
                :src="song.cover"
                :alt="song.name"
                class="hm-cover"
                loading="lazy"
              />
              <span v-else class="hm-cover hm-cover-fallback">Y</span>
              <span class="hm-meta">
                <span class="hm-t">{{ song.name }}</span>
                <span class="hm-a">{{ song.singer }}</span>
              </span>
            </button>
          </div>
          <div v-else class="empty-tip">切歌后将自动记录最近播放的单曲，方便随时回听</div>
        </div>
      </div>

      <!-- Right: 5-Dimension Daily Style Tags -->
      <div>
        <div class="sec-row">
          <h3><i class="sec-pip" />每日风格</h3>
        </div>
        <div class="hw-panel-box">
          <div v-if="fmStore.yStyleDims.length">
            <div class="hw-chip-rail">
              <button
                v-for="dim in fmStore.yStyleDims"
                :key="dim.categoryId"
                type="button"
                class="hw-chip"
                :class="{ active: fmStore.ySelectedDimId === dim.categoryId }"
                @click="fmStore.ySelectedDimId = dim.categoryId"
              >
                {{ dim.categoryName }}
              </button>
            </div>
            <div class="hw-tag-grid">
              <button
                v-for="tag in activeDimTags"
                :key="tag.tagId"
                type="button"
                class="hw-tag-key"
                :class="{ active: fmStore.ySelectedTagId === tag.tagId }"
                @click="fmStore.startWyStyleTag(activeDimCategoryId, tag.tagId, tag.tagName)"
              >
                {{ tag.tagName }}
              </button>
            </div>
          </div>
          <div v-else class="empty-tip">
            {{ fmStore.loadingSource ? "正在加载每日风格标签…" : "暂无每日风格标签" }}
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { Play } from "lucide-vue-next";
import { useFmStore } from "@/store/fm";

const fmStore = useFmStore();

const pulseDuration = computed(() => `${((60 / Math.max(100, fmStore.yBpm)) * 2).toFixed(2)}s`);

const activeDim = computed(
  () =>
    fmStore.yStyleDims.find((d) => d.categoryId === fmStore.ySelectedDimId) ??
    fmStore.yStyleDims[0],
);

const activeDimCategoryId = computed(() => activeDim.value?.categoryId ?? 0);

const activeDimTags = computed(() => activeDim.value?.tags ?? []);
</script>

<style scoped lang="scss">
.grid-2col {
  display: grid;
  grid-template-columns: minmax(0, 1.05fr) minmax(0, 0.95fr);
  gap: 18px;
  align-items: start;
}

@media (max-width: 960px) {
  .grid-2col {
    grid-template-columns: minmax(0, 1fr);
  }
}

.sec-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 2px 10px;

  &.mt {
    margin-top: 16px;
  }

  h3 {
    margin: 0;
    font-size: 14px;
    font-weight: 800;
    color: var(--text-primary);
    display: inline-flex;
    align-items: center;
    gap: 7px;
  }
}

.sec-pip {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--fm-primary, var(--text-accent));
  display: inline-block;
}

.hw-fader-module {
  border-radius: 18px;
  padding: 14px 16px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-elevated);
  position: relative;
  overflow: hidden;

  &::after {
    content: "";
    position: absolute;
    left: 0;
    right: 0;
    top: 0;
    height: 2px;
    background: var(--fm-grad, var(--text-accent));
    opacity: 0.72;
  }
}

.fader-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.fader-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 800;
  color: var(--text-primary);
}

.fader-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--fm-primary, var(--text-accent));
  box-shadow: 0 0 8px var(--fm-primary, var(--text-accent));
  animation: bpmBeat 0.96s infinite ease-in-out;
}

@keyframes bpmBeat {
  0%,
  100% {
    transform: scale(0.88);
    opacity: 0.7;
  }
  35% {
    transform: scale(1.22);
    opacity: 1;
  }
}

.fader-readout {
  display: inline-flex;
  align-items: baseline;
  gap: 3px;
  padding: 3px 10px;
  border-radius: var(--radius-pill);
  background: var(--surface-input);
  font-variant-numeric: tabular-nums;

  b {
    font-size: 16px;
    font-weight: 800;
    color: var(--fm-primary, var(--text-accent));
  }

  small {
    font-size: 10px;
    font-weight: 700;
    color: var(--text-secondary);
  }
}

.fader-body {
  display: flex;
  align-items: center;
  gap: 14px;
}

.fader-track-wrap {
  flex: 1;
  position: relative;
  padding: 6px 0 15px;
}

.fader-ticks {
  position: absolute;
  left: 4px;
  right: 4px;
  bottom: 0;
  display: flex;
  justify-content: space-between;
  font-size: 10px;
  font-weight: 700;
  color: var(--text-tertiary);
  font-variant-numeric: tabular-nums;
}

.tactile-range {
  -webkit-appearance: none;
  appearance: none;
  width: 100%;
  height: 7px;
  border-radius: 99px;
  background: var(--slider-rail);
  outline: none;
  cursor: pointer;

  &::-webkit-slider-thumb {
    -webkit-appearance: none;
    appearance: none;
    width: 20px;
    height: 20px;
    border-radius: 50%;
    background: var(--surface-card);
    border: 2.5px solid var(--fm-primary, var(--text-accent));
    box-shadow: 0 3px 10px rgba(15, 23, 42, 0.18);
    cursor: grab;
  }
}

.fader-launch-btn {
  height: 36px;
  padding: 0 16px;
  border-radius: var(--radius-pill);
  border: none;
  background: var(--fm-grad, var(--text-accent));
  color: #ffffff;
  font-size: 12.5px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  cursor: pointer;
  box-shadow: var(--fm-shadow);
  flex-shrink: 0;
  transition: transform 0.14s ease;

  &:active {
    transform: scale(0.96);
  }
}

.hw-panel-box {
  border-radius: 18px;
  padding: 14px 15px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-elevated);
}

.hw-chip-rail {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.hw-chip {
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-secondary);
  border-radius: var(--radius-pill);
  padding: 5px 13px;
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
  transition: all 0.16s ease;

  &:hover {
    color: var(--text-primary);
    border-color: var(--fm-border, var(--border-strong));
  }

  &.active {
    background: var(--fm-grad, var(--text-accent));
    border-color: transparent;
    color: #ffffff;
    box-shadow: var(--fm-shadow);
  }
}

.hw-tag-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.hw-tag-key {
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  border-radius: 10px;
  padding: 6px 12px;
  font-size: 12px;
  font-weight: 700;
  cursor: pointer;
  transition: all 0.15s ease;

  &:hover {
    border-color: var(--fm-border, var(--border-strong));
  }

  &.active {
    background: var(--fm-soft);
    border-color: var(--fm-border);
    color: var(--fm-primary);
  }
}

.history-strip {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.history-mini {
  width: 100%;
  min-width: 0;
  overflow: hidden;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 7px 9px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid transparent;
  cursor: pointer;
  text-align: left;
  color: var(--text-primary);
  transition: all 0.15s ease;

  &:hover {
    border-color: var(--fm-border, var(--border-strong));
    background: var(--surface-control-hover);
  }
}

.hm-cover {
  width: 32px;
  height: 32px;
  border-radius: 8px;
  object-fit: cover;
  flex-shrink: 0;
}

.hm-cover-fallback {
  display: grid;
  place-items: center;
  font-size: 12px;
  font-weight: 800;
  background: var(--fm-soft);
  color: var(--fm-primary);
}

.hm-meta {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
}

.hm-t {
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.hm-a {
  font-size: 10.5px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.empty-tip {
  padding: 18px 8px;
  text-align: center;
  font-size: 12px;
  color: var(--text-tertiary);
}
</style>
