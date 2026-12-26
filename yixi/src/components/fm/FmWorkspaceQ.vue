<template>
  <section class="fm-workspace-q">
    <div class="sec-row">
      <h3>
        <i class="sec-pip" />
        <span>{{ fmStore.qSimilarBundle?.reasonTitle || "相似漫游推荐" }}</span>
      </h3>
    </div>

    <div v-if="fmStore.qSimilarBundle?.tags.length" class="qq-tags">
      <span
        v-for="tag in fmStore.qSimilarBundle.tags"
        :key="tag"
        class="qq-tag"
      >
        {{ tag }}
      </span>
    </div>

    <div v-if="fmStore.qSimilarBundle?.songs.length" class="song-grid-2">
      <div
        v-for="song in fmStore.qSimilarBundle.songs"
        :key="song.id"
        class="song-row"
        :class="{ playing: fmStore.displayTrack?.id === song.id && fmStore.fmSessionActive }"
        @click="fmStore.playQqSimilarTrack(song)"
      >
        <img
          v-if="song.cover"
          :src="song.cover"
          :alt="song.name"
          class="song-thumb"
          loading="lazy"
        />
        <span v-else class="song-thumb song-thumb-fallback">Q</span>

        <div class="song-meta">
          <div class="song-name">{{ song.name }}</div>
          <div class="song-artist">{{ song.singer }}</div>
        </div>

        <button
          type="button"
          class="lock-btn"
          @click.stop="fmStore.loadQqSimilarForSeed(song, true)"
        >
          <Compass :size="12" />
          <span>漫游</span>
        </button>
      </div>
    </div>

    <div v-else class="empty-tip">
      {{ fmStore.qLoadingSimilar ? "正在匹配相似曲目…" : "选择右上角「猜你喜欢」种子开启相似漫游" }}
    </div>
  </section>
</template>

<script setup lang="ts">
import { Compass } from "lucide-vue-next";
import { useFmStore } from "@/store/fm";

const fmStore = useFmStore();
</script>

<style scoped lang="scss">
.sec-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 0 2px 10px;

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

.qq-tags {
  display: flex;
  gap: 7px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.qq-tag {
  font-size: 11px;
  font-weight: 700;
  padding: 4px 11px;
  border-radius: var(--radius-pill);
  background: var(--fm-soft);
  border: 1px solid var(--fm-border);
  color: var(--fm-primary);
}

.song-grid-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 9px;
}

@media (max-width: 820px) {
  .song-grid-2 {
    grid-template-columns: minmax(0, 1fr);
  }
}

.song-row {
  display: flex;
  align-items: center;
  gap: 11px;
  min-width: 0;
  overflow: hidden;
  padding: 9px 11px;
  border-radius: 14px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  box-shadow: var(--shadow-elevated);
  cursor: pointer;
  transition: border-color 0.15s ease, background-color 0.15s ease;

  &:hover {
    border-color: var(--fm-border, var(--border-strong));
  }

  &.playing {
    border-color: var(--fm-border);

    .song-name {
      color: var(--fm-primary);
    }
  }
}

.song-thumb {
  width: 42px;
  height: 42px;
  border-radius: var(--radius-control);
  object-fit: cover;
  flex-shrink: 0;
}

.song-thumb-fallback {
  display: grid;
  place-items: center;
  font-size: 14px;
  font-weight: 800;
  background: var(--fm-soft);
  color: var(--fm-primary);
}

.song-meta {
  flex: 1;
  min-width: 0;
}

.song-name {
  font-size: 13.5px;
  font-weight: 800;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.song-artist {
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.lock-btn {
  border: none;
  background: var(--fm-soft);
  color: var(--fm-primary);
  border-radius: var(--radius-pill);
  padding: 5px 12px;
  font-size: 11.5px;
  font-weight: 700;
  cursor: pointer;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  transition: all 0.16s ease;

  &:hover {
    background: var(--fm-grad);
    color: #ffffff;
  }
}

.empty-tip {
  padding: 24px;
  text-align: center;
  font-size: 12px;
  color: var(--text-tertiary);
}
</style>
