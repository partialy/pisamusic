<template>
  <AppModal
    :show="show"
    title="歌手榜"
    :icon="Mic2"
    :width="640"
    :mask-closable="true"
    @update:show="emit('update:show', $event)"
  >
    <div class="artist-modal-body">
      <div v-if="loading" class="artist-loading">
        <n-spin size="medium" />
        <span>正在加载歌手榜…</span>
      </div>
      <div v-else-if="artists.length" class="artist-list">
        <button
          v-for="(artist, index) in artists"
          :key="artist.id"
          type="button"
          class="artist-row"
          @click="handleSelect(artist)"
        >
          <span class="artist-rank" :class="{ 'is-top': (artist.rank || index + 1) <= 3 }">
            {{ artist.rank || index + 1 }}
          </span>
          <div class="artist-avatar-wrap">
            <img
              v-if="artist.picUrl && !brokenAvatarIds.has(artist.id)"
              :src="artist.picUrl"
              :alt="artist.name"
              class="artist-avatar"
              loading="lazy"
              @error="markAvatarBroken(artist.id)"
            />
            <span v-else class="artist-avatar-fallback">
              {{ artist.name.slice(0, 1) || "歌" }}
            </span>
          </div>
          <div class="artist-info">
            <span class="artist-name" :title="artist.name">{{ artist.name }}</span>
            <span v-if="artist.scoreText" class="artist-score">{{ artist.scoreText }}</span>
          </div>
          <n-icon :component="ChevronRight" :size="16" class="artist-arrow" />
        </button>
      </div>
      <n-empty v-else description="暂无歌手榜数据" class="artist-empty" />
    </div>

    <template #footer>
      <n-button secondary round @click="emit('update:show', false)">
        <template #icon>
          <n-icon :component="X" />
        </template>
        关闭
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { NButton, NEmpty, NIcon, NSpin } from "naive-ui";
import { ChevronRight, Mic2, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import type { RankingArtistItem } from "@/types/ranking";

withDefaults(
  defineProps<{
    show: boolean;
    loading?: boolean;
    artists: RankingArtistItem[];
  }>(),
  {
    loading: false,
  },
);

const emit = defineEmits<{
  (e: "update:show", value: boolean): void;
  (e: "select", artist: RankingArtistItem): void;
}>();

const brokenAvatarIds = ref(new Set<string>());

function markAvatarBroken(id: string) {
  const next = new Set(brokenAvatarIds.value);
  next.add(id);
  brokenAvatarIds.value = next;
}

function handleSelect(artist: RankingArtistItem) {
  emit("select", artist);
  emit("update:show", false);
}
</script>

<style scoped lang="scss">
.artist-modal-body {
  min-height: 180px;
  max-height: min(460px, 64vh);
  overflow-y: auto;
  padding-right: 2px;
}

.artist-loading {
  min-height: 180px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--text-secondary);
  font-size: 13px;
}

.artist-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: 10px;
}

.artist-row {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-row-hover);
    border-color: var(--border-strong);

    .artist-arrow {
      color: var(--text-accent);
      transform: translateX(2px);
    }
  }
}

.artist-rank {
  flex: 0 0 22px;
  font-size: 14px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  text-align: center;
  color: var(--text-tertiary);

  &.is-top {
    color: var(--text-accent);
  }
}

.artist-avatar-wrap {
  flex: 0 0 42px;
  width: 42px;
  height: 42px;
  border-radius: 50%;
  overflow: hidden;
  background: var(--surface-control-hover);
  display: flex;
  align-items: center;
  justify-content: center;
}

.artist-avatar {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.artist-avatar-fallback {
  font-size: 15px;
  font-weight: 700;
  color: var(--text-secondary);
}

.artist-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.artist-name {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.3;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.artist-score {
  font-size: 12px;
  line-height: 1.2;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.artist-arrow {
  flex: 0 0 auto;
  color: var(--text-tertiary);
  transition: color 0.18s ease, transform 0.18s ease;
}

.artist-empty {
  padding: 32px 0;
}
</style>
