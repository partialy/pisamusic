<template>
  <AppModal
    :show="state.show"
    :title="state.title"
    :icon="Users"
    :width="420"
    mask-closable
    @update:show="handleShowChange"
  >
    <div class="artist-picker-list">
      <button
        v-for="item in state.options"
        :key="`${item.ref.source}:${item.ref.id}`"
        type="button"
        class="artist-picker-row"
        :class="{ active: isCurrent(item.ref) }"
        @click="handleSelect(item.ref)"
      >
        <img
          class="artist-picker-avatar"
          :src="resolveArtistImageUrl(item.ref.avatarUrl, 240) || defaultArtistImg"
          :alt="item.ref.name"
          @error="handleAvatarError"
        />
        <div class="artist-picker-meta">
          <div class="artist-picker-name-line">
            <span class="artist-picker-name">{{ item.ref.name }}</span>
            <span
              class="artist-source-badge"
              :style="{
                color: getSourceTagColor(item.ref.source),
                borderColor: getSourceTagColor(item.ref.source),
              }"
            >
              {{ getSourceTagLabel(item.ref.source) }}
            </span>
          </div>
          <div v-if="item.subtitle" class="artist-picker-sub">{{ item.subtitle }}</div>
        </div>
        <span v-if="isCurrent(item.ref)" class="artist-picker-current">当前</span>
        <ChevronRight v-else class="artist-picker-arrow" :size="16" />
      </button>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { ChevronRight, Users } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import defaultArtistImg from "@/assets/images/artist.jpg";
import { artistKey, type ArtistRef } from "@/types/artist";
import { getSourceTagColor, getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";
import {
  closeArtistPicker,
  resolveArtistImageUrl,
  useArtistPickerState,
} from "@/composables/useArtistNavigation";

const state = useArtistPickerState();

function isCurrent(ref: ArtistRef): boolean {
  return state.currentKey === artistKey(ref.source, ref.id);
}

function handleShowChange(visible: boolean) {
  if (!visible) closeArtistPicker();
}

function handleSelect(ref: ArtistRef) {
  const cb = state.onSelect;
  closeArtistPicker();
  cb?.(ref);
}

function handleAvatarError(event: Event) {
  const target = event.target as HTMLImageElement | null;
  if (target && target.src !== defaultArtistImg) {
    target.src = defaultArtistImg;
  }
}
</script>

<style scoped lang="scss">
.artist-picker-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 360px;
  overflow-y: auto;
  padding: 2px 0;
}

.artist-picker-row {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-card);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease;

  &:hover {
    background: var(--surface-card-hover);
    border-color: var(--border-default);
  }

  &.active {
    background: var(--surface-row-selected);
    border-color: var(--border-row-selected);
  }
}

.artist-picker-avatar {
  width: 44px;
  height: 44px;
  border-radius: 50%;
  object-fit: cover;
  flex-shrink: 0;
  background: var(--surface-skeleton);
}

.artist-picker-meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.artist-picker-name-line {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.artist-picker-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.artist-source-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 5px;
  border-radius: 4px;
  border: 1px solid currentColor;
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
  flex-shrink: 0;
}

.artist-picker-sub {
  font-size: 12px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.artist-picker-current {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-accent);
  flex-shrink: 0;
}

.artist-picker-arrow {
  color: var(--text-tertiary);
  flex-shrink: 0;
}
</style>
