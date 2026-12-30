<template>
  <div class="ranking-square-grid">
    <article
      v-for="item in items"
      :key="`${item.source}:${item.id}:${item.secondaryId ?? ''}`"
      class="square-card"
      role="button"
      tabindex="0"
      :aria-label="item.name"
      @click="emit('open', item)"
      @keydown.enter.prevent="emit('open', item)"
    >
      <div class="square-cover-wrap">
        <img
          v-if="itemCover(item) && !brokenCoverKeys.has(cardKey(item))"
          :src="itemCover(item)"
          :alt="item.name"
          class="square-cover"
          loading="lazy"
          @error="markCoverBroken(cardKey(item))"
        />
        <div v-else class="square-cover-fallback" aria-hidden="true">
          <n-icon :component="Music2" :size="32" />
        </div>

        <span v-if="item.playCountText" class="square-badge">
          {{ item.playCountText }}
        </span>

        <button
          type="button"
          class="square-play-btn"
          :aria-label="`播放 ${item.name}`"
          title="播放"
          @click.stop="emit('play', item)"
        >
          <n-icon :component="Play" :size="16" />
        </button>
      </div>

      <div class="square-meta">
        <div class="square-title" :title="item.name">{{ item.name }}</div>
        <div v-if="item.updateText" class="square-subtitle" :title="item.updateText">
          {{ item.updateText }}
        </div>
      </div>
    </article>
  </div>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { NIcon } from "naive-ui";
import { Music2, Play } from "lucide-vue-next";
import type { RankingSummaryItem } from "@/types/ranking";

defineProps<{
  items: RankingSummaryItem[];
}>();

const emit = defineEmits<{
  (e: "open", item: RankingSummaryItem): void;
  (e: "play", item: RankingSummaryItem): void;
}>();

const brokenCoverKeys = ref(new Set<string>());

function itemCover(item: RankingSummaryItem): string {
  return item.cardCoverUrl || item.coverUrl || "";
}

function cardKey(item: RankingSummaryItem): string {
  return `${item.source}:${item.id}:${item.secondaryId ?? ""}:${itemCover(item)}`;
}

function markCoverBroken(key: string) {
  const next = new Set(brokenCoverKeys.value);
  next.add(key);
  brokenCoverKeys.value = next;
}
</script>

<style scoped lang="scss">
.ranking-square-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(156px, 1fr));
  gap: 16px;
  min-width: 0;
}

.square-card {
  display: flex;
  flex-direction: column;
  gap: 9px;
  min-width: 0;
  cursor: pointer;
  user-select: none;
  border-radius: var(--radius-control);
  transition: transform 0.2s ease;

  &:hover {
    transform: translateY(-2px);

    .square-play-btn {
      opacity: 1;
      transform: translateY(0) scale(1);
    }

    .square-cover {
      transform: scale(1.04);
    }
  }

  &:focus-visible {
    outline: 2px solid var(--color-primary);
    outline-offset: 3px;
  }
}

.square-cover-wrap {
  position: relative;
  width: 100%;
  aspect-ratio: 1 / 1;
  overflow: hidden;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.square-cover {
  width: 100%;
  height: 100%;
  display: block;
  object-fit: cover;
  transition: transform 0.28s ease;
}

.square-cover-fallback {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-tertiary);
}

.square-badge {
  position: absolute;
  left: 8px;
  bottom: 8px;
  max-width: calc(100% - 54px);
  padding: 2px 8px;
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

.square-play-btn {
  position: absolute;
  right: 6px;
  bottom: 6px;
  width: 28px;
  height: 28px;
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
  opacity: 0.92;
  transform: scale(0.96);
  transition:
    opacity 0.2s ease,
    transform 0.2s ease;

  &:hover {
    opacity: 1;
    transform: scale(1.1);
  }
}

.square-meta {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  padding: 0 2px;
}

.square-title {
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  color: var(--text-primary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.square-subtitle {
  min-width: 0;
  font-size: 12px;
  line-height: 1.3;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
