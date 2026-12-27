<template>
  <article
    class="ranking-wide-card"
    role="button"
    tabindex="0"
    :aria-label="item.name"
    @click="emit('open', item)"
    @keydown.enter.prevent="emit('open', item)"
  >
    <div class="wide-card-head">
      <h3 class="wide-card-title" :title="item.name">{{ item.name }}</h3>
      <span v-if="item.updateText" class="wide-card-update" :title="item.updateText">
        {{ item.updateText }}
      </span>
    </div>

    <div class="wide-card-body">
      <div class="cover-stack">
        <div class="cover-stack-back" aria-hidden="true" />
        <div class="cover-frame">
          <img
            v-if="displayCover && !coverBroken"
            :src="displayCover"
            :alt="item.name"
            class="cover-img"
            loading="lazy"
            @error="coverBroken = true"
          />
          <div v-else class="cover-fallback" aria-hidden="true">
            <n-icon :component="Music2" :size="30" />
          </div>

          <span v-if="item.playCountText" class="cover-play-count">
            {{ item.playCountText }}
          </span>

          <button
            type="button"
            class="cover-play-btn"
            :aria-label="`播放 ${item.name}`"
            title="播放"
            @click.stop="emit('play', item)"
          >
            <n-icon :component="Play" :size="15" />
          </button>
        </div>
      </div>

      <ol v-if="previewList.length" class="preview-tracks">
        <li
          v-for="(track, index) in previewList"
          :key="`${track.rank}-${track.title}-${track.artist}-${index}`"
          class="preview-track-row"
        >
          <span class="preview-rank" :class="{ 'is-top': (track.rank || index + 1) <= 3 }">
            {{ track.rank || index + 1 }}
          </span>
          <span class="preview-text" :title="formatPreviewLine(track)">
            <span class="preview-song">{{ track.title }}</span>
            <span v-if="track.artist" class="preview-artist"> - {{ track.artist }}</span>
          </span>
        </li>
      </ol>
      <div v-else class="preview-empty">
        <span class="preview-empty-text">{{ item.intro || "点击查看完整榜单曲目" }}</span>
      </div>
    </div>
  </article>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NIcon } from "naive-ui";
import { Music2, Play } from "lucide-vue-next";
import type { RankingPreviewTrack, RankingSummaryItem } from "@/types/ranking";

const props = defineProps<{
  item: RankingSummaryItem;
}>();

const emit = defineEmits<{
  (e: "open", item: RankingSummaryItem): void;
  (e: "play", item: RankingSummaryItem): void;
}>();

const coverBroken = ref(false);
const displayCover = computed(() => props.item.coverUrl || props.item.cardCoverUrl || "");

watch(
  displayCover,
  () => {
    coverBroken.value = false;
  },
);

const previewList = computed<RankingPreviewTrack[]>(() =>
  Array.isArray(props.item.previewTracks) ? props.item.previewTracks.slice(0, 3) : [],
);

function formatPreviewLine(track: RankingPreviewTrack): string {
  return track.artist ? `${track.title} - ${track.artist}` : track.title;
}
</script>

<style scoped lang="scss">
.ranking-wide-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
  padding: 16px 18px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  cursor: pointer;
  user-select: none;
  transition:
    background-color 0.2s ease,
    border-color 0.2s ease,
    box-shadow 0.2s ease,
    transform 0.2s ease;

  &:hover {
    background: var(--surface-elevated);
    border-color: var(--border-strong);
    box-shadow: var(--shadow-elevated);
    transform: translateY(-2px);

    .cover-play-btn {
      opacity: 1;
      transform: scale(1);
    }
  }

  &:focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: 2px;
  }
}

.wide-card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
}

.wide-card-title {
  margin: 0;
  min-width: 0;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.25;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wide-card-update {
  flex: 0 0 auto;
  max-width: 44%;
  font-size: 12px;
  line-height: 1.2;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wide-card-body {
  display: flex;
  align-items: center;
  gap: 18px;
  min-width: 0;
}

.cover-stack {
  position: relative;
  flex: 0 0 104px;
  width: 104px;
  height: 104px;
}

.cover-stack-back {
  position: absolute;
  inset: 6px -6px 6px 10px;
  border-radius: var(--radius-control);
  background: var(--surface-control-active);
  border: 1px solid var(--border-subtle);
  opacity: 0.72;
  pointer-events: none;
}

.cover-frame {
  position: relative;
  z-index: 1;
  width: 100%;
  height: 100%;
  overflow: hidden;
  border-radius: var(--radius-control);
  background: var(--surface-control-hover);
}

.cover-img {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
}

.cover-fallback {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
}

.cover-play-count {
  position: absolute;
  left: 6px;
  bottom: 6px;
  max-width: calc(100% - 46px);
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: rgba(0, 0, 0, 0.56);
  color: #ffffff;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  backdrop-filter: blur(6px);
}

.cover-play-btn {
  position: absolute;
  right: 5px;
  bottom: 5px;
  width: 26px;
  height: 26px;
  border: none;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: transparent;
  color: #ffffff;
  box-shadow: none;
  filter: drop-shadow(0 1px 4px rgba(0, 0, 0, 0.55));
  cursor: pointer;
  opacity: 0.94;
  transform: scale(0.96);
  transition:
    opacity 0.18s ease,
    transform 0.18s ease;

  &:hover {
    opacity: 1;
    transform: scale(1.1);
  }
}

.preview-tracks {
  list-style: none;
  margin: 0;
  padding: 0;
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.preview-track-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 13px;
  line-height: 1.35;
}

.preview-rank {
  flex: 0 0 16px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--text-tertiary);
  text-align: center;

  &.is-top {
    color: var(--text-accent);
  }
}

.preview-text {
  min-width: 0;
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.preview-song {
  color: var(--text-primary);
  font-weight: 500;
}

.preview-artist {
  color: var(--text-secondary);
}

.preview-empty {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
}

.preview-empty-text {
  font-size: 13px;
  line-height: 1.5;
  color: var(--text-tertiary);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}
</style>
