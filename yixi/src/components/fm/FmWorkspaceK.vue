<template>
  <section class="fm-workspace-k">
    <div class="sec-row">
      <h3><i class="sec-pip" />精选频道</h3>
    </div>
    <div v-if="featuredStations.length" class="kg-gallery">
      <button
        v-for="(station, idx) in featuredStations"
        :key="station.fmId"
        type="button"
        class="kg-poster-card"
        :class="{ active: fmStore.kActiveStation?.fmId === station.fmId }"
        @click="fmStore.startKgStation(station)"
      >
        <div
          class="kg-poster-art"
          :style="posterBgStyle(station, idx)"
        >
          <div class="poster-top">
            <span class="poster-ch">FM {{ station.fmId }}</span>
            <span class="poster-play">
              <Play :size="10" fill="currentColor" />
            </span>
          </div>
        </div>
        <div class="poster-name">{{ station.name }}</div>
        <div class="poster-sub">{{ station.previewSongName || station.className }}</div>
      </button>
    </div>
    <div v-else class="empty-tip">
      {{ fmStore.loadingSource ? "正在加载精选频道…" : "暂无精选频道" }}
    </div>

    <div class="sec-row mt">
      <h3><i class="sec-pip" />分类电台</h3>
    </div>
    <div v-if="fmStore.kCatalog.categories.length" class="hw-chip-rail">
      <button
        v-for="cat in fmStore.kCatalog.categories"
        :key="cat.className"
        type="button"
        class="hw-chip"
        :class="{ active: activeCategoryName === cat.className }"
        @click="fmStore.kSelectedCategory = cat.className"
      >
        {{ cat.className }}
      </button>
    </div>

    <div v-if="activeCategoryStations.length" class="kg-dir-grid">
      <button
        v-for="(station, idx) in activeCategoryStations"
        :key="`${station.className}-${station.fmId}`"
        type="button"
        class="kg-dir-item"
        :class="{ active: fmStore.kActiveStation?.fmId === station.fmId }"
        @click="fmStore.startKgStation(station)"
      >
        <img
          v-if="station.coverUrl"
          :src="station.coverUrl"
          :alt="station.name"
          class="kg-dir-cover"
          loading="lazy"
        />
        <span v-else class="kg-dir-art" :style="dirFallbackStyle(idx)">FM</span>
        <span class="kg-dir-meta">
          <span class="kg-dir-title">{{ station.name }}</span>
          <span class="kg-dir-sub">{{ station.previewSongName || station.className }}</span>
        </span>
      </button>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { Play } from "lucide-vue-next";
import { useFmStore } from "@/store/fm";
import type { KgFmStationDto } from "@/types/fm";

const fmStore = useFmStore();

const BLUE_GRADIENTS: [string, string][] = [
  ["#7ec4ff", "#2b8cff"],
  ["#93cfff", "#3b95ff"],
  ["#a6d8ff", "#4aa1ff"],
  ["#b8e0ff", "#56a8ff"],
  ["#88cbff", "#2684f5"],
];

const featuredStations = computed(() => fmStore.kCatalog.recommended.slice(0, 10));

const activeCategoryName = computed(
  () => fmStore.kSelectedCategory || fmStore.kCatalog.categories[0]?.className || "",
);

const activeCategoryStations = computed(() => {
  const cat = fmStore.kCatalog.categories.find(
    (item) => item.className === activeCategoryName.value,
  );
  return cat?.stations.slice(0, 24) ?? [];
});

function posterBgStyle(station: KgFmStationDto, idx: number): Record<string, string> {
  const [c1, c2] = BLUE_GRADIENTS[idx % BLUE_GRADIENTS.length];
  if (station.coverUrl) {
    return {
      backgroundImage: `linear-gradient(180deg, rgba(16, 32, 60, 0.25), rgba(16, 32, 60, 0.45)), url("${station.coverUrl}")`,
      backgroundSize: "cover",
      backgroundPosition: "center",
    };
  }
  return {
    background: `linear-gradient(135deg, ${c1}, ${c2})`,
  };
}

function dirFallbackStyle(idx: number): Record<string, string> {
  const [c1, c2] = BLUE_GRADIENTS[idx % BLUE_GRADIENTS.length];
  return {
    background: `linear-gradient(135deg, ${c1}, ${c2})`,
  };
}
</script>

<style scoped lang="scss">
.sec-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 2px 10px;

  &.mt {
    margin-top: 18px;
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

.kg-gallery {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 11px;
}

@media (max-width: 960px) {
  .kg-gallery {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

.kg-poster-card {
  width: 100%;
  min-width: 0;
  text-align: left;
  border-radius: 16px;
  padding: 7px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-elevated);
  color: var(--text-primary);
  cursor: pointer;
  transition: transform 0.15s ease, border-color 0.2s ease;

  &:hover {
    transform: translateY(-2px);
    border-color: var(--fm-border, var(--border-strong));
  }

  &.active {
    border-color: var(--fm-border, var(--border-row-playing));
  }
}

.kg-poster-art {
  width: 100%;
  height: 82px;
  border-radius: 11px;
  padding: 8px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  color: #ffffff;
  position: relative;
  overflow: hidden;
}

.poster-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  position: relative;
  z-index: 1;
}

.poster-ch {
  font-size: 9.5px;
  font-weight: 800;
  padding: 2px 7px;
  border-radius: 99px;
  background: rgba(0, 0, 0, 0.28);
}

.poster-play {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.92);
  color: #141820;
  display: grid;
  place-items: center;
}

.poster-name {
  font-size: 13px;
  font-weight: 800;
  margin: 7px 2px 1px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.poster-sub {
  font-size: 11px;
  color: var(--text-secondary);
  margin: 0 2px 2px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.hw-chip-rail {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.hw-chip {
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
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

.kg-dir-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

@media (max-width: 960px) {
  .kg-dir-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.kg-dir-item {
  width: 100%;
  min-width: 0;
  overflow: hidden;
  text-align: left;
  border-radius: 14px;
  padding: 10px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-elevated);
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--text-primary);
  cursor: pointer;
  transition: all 0.15s ease;

  &:hover {
    border-color: var(--fm-border, var(--border-strong));
  }

  &.active {
    border-color: var(--fm-border);
    background: var(--fm-soft);
  }
}

.kg-dir-cover,
.kg-dir-art {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  flex-shrink: 0;
}

.kg-dir-cover {
  object-fit: cover;
}

.kg-dir-art {
  display: grid;
  place-items: center;
  color: #ffffff;
  font-size: 11px;
  font-weight: 800;
}

.kg-dir-meta {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
}

.kg-dir-title {
  font-size: 13px;
  font-weight: 800;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kg-dir-sub {
  font-size: 11px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.empty-tip {
  padding: 20px;
  text-align: center;
  font-size: 12px;
  color: var(--text-tertiary);
}
</style>
