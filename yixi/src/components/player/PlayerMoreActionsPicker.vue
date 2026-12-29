<template>
  <n-popover
    v-model:show="showPopover"
    :disabled="disabled"
    :placement="placement"
    :z-index="zIndex"
    trigger="click"
    show-arrow
    style="padding: 6px; border-radius: var(--radius-control); min-width: 140px; overflow: hidden;"
    class="player-more-actions-popover"
  >
    <template #trigger>
      <slot :active="hasActiveMode" />
    </template>
    <div
      class="more-actions-list"
      role="menu"
      @wheel.prevent.stop
    >
      <div
        v-for="option in options"
        :key="option.key"
        class="more-action-item"
        :class="{
          'is-active': option.active,
          'is-disabled': option.disabled,
        }"
        :role="option.key === 'listen-together' || option.key === 'lan-link' ? 'menuitemcheckbox' : 'menuitem'"
        :aria-checked="option.key === 'listen-together' || option.key === 'lan-link' ? option.active : undefined"
        :aria-disabled="option.disabled"
        :tabindex="option.disabled ? -1 : 0"
        @click="handleSelect(option.key)"
        @keydown.enter.prevent="handleSelect(option.key)"
        @keydown.space.prevent="handleSelect(option.key)"
      >
        <div class="option-content">
          <n-icon :component="option.icon" class="option-icon" :size="18" />
          <span class="option-label" :title="option.label">{{ option.label }}</span>
        </div>
        <n-icon
          v-if="option.active"
          :component="Check"
          class="option-check"
          :size="16"
        />
      </div>
    </div>
  </n-popover>
  <DownloadSongDialog :ref="songDownload.downloadDialogRef" />
  <ShareDialog ref="shareDialog" />
  <SongCommentsDialog v-if="showComments" :song="commentSong" @close="commentSong = null" />
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch, type Component } from "vue";
import { NIcon, NPopover } from "naive-ui";
import { Check, Download, Headphones, MessageSquareText, Radio, Share2 } from "lucide-vue-next";
import { useActionDialogs } from "@/action/actionDialogs";
import { useLanLinkStore, useListenTogetherStore, useRuntimeConfigStore } from "@/store";
import { refreshLocalSongOrigin } from "@/composables/useLocalSongOrigin";
import { useSongDownload } from "@/composables/useSongDownload";
import ShareDialog from "@/components/common/ShareDialog.vue";
import DownloadSongDialog from "./DownloadSongDialog.vue";
import SongCommentsDialog from "./SongCommentsDialog.vue";
import type { LocalSongOrigin } from "@/types/localSongOrigin";
import type { Song } from "@/types/song";
import { isSongCommentSource } from "@/types/songComments";

type MoreActionKey = "download" | "comments" | "share" | "listen-together" | "lan-link";

interface MoreActionOption {
  key: MoreActionKey;
  label: string;
  icon: Component;
  active: boolean;
  disabled: boolean;
}

const props = withDefaults(
  defineProps<{
    song?: Song | null;
    origin?: LocalSongOrigin | null;
    showComments?: boolean;
    placement?: "top" | "bottom" | "top-start" | "top-end" | "bottom-start" | "bottom-end";
    disabled?: boolean;
    zIndex?: number;
  }>(),
  {
    placement: "top",
    disabled: false,
    zIndex: 3500,
  },
);

const showPopover = ref(false);
const actionDialogs = useActionDialogs();
const listenTogether = useListenTogetherStore();
const lanLink = useLanLinkStore();
const runtime = useRuntimeConfigStore();
const songDownload = useSongDownload();
const shareDialog = ref<InstanceType<typeof ShareDialog> | null>(null);
const commentSong = ref<Song | null>(null);
const canDownload = computed(() => songDownload.canDownloadSong(props.origin?.song ?? props.song));
let songGeneration = 0;
watch([() => props.song?.id, () => props.song?.source, () => runtime.localMode], () => {
  songGeneration++;
  commentSong.value = null;
  showPopover.value = false;
}, { flush: "sync" });
onBeforeUnmount(() => { songGeneration++; });

const listenTogetherUnavailable = computed(
  () => !listenTogether.onlineServiceAvailable && !listenTogether.enabled,
);

const hasActiveMode = computed(() => listenTogether.enabled || lanLink.isActive);

const options = computed<MoreActionOption[]>(() => [
  {
    key: "download",
    label: props.origin ? "下载其他音质" : "下载",
    icon: Download,
    active: false,
    disabled: !canDownload.value,
  },
  ...(props.origin && runtime.canShareSong(props.origin.song.source, props.origin.song.id)
    ? [{ key: "share" as const, label: "分享原曲", icon: Share2, active: false, disabled: false }] : []),
  ...(props.showComments && !runtime.localMode && isSongCommentSource(props.origin?.song.source)
    ? [{ key: "comments" as const, label: "查看原曲评论", icon: MessageSquareText, active: false, disabled: false }] : []),
  {
    key: "listen-together",
    label: "一起听",
    icon: Headphones,
    active: listenTogether.enabled,
    disabled: listenTogetherUnavailable.value,
  },
  {
    key: "lan-link",
    label: "内网组播",
    icon: Radio,
    active: lanLink.isActive,
    disabled: false,
  },
]);

async function handleSelect(key: MoreActionKey) {
  const song = props.song;
  const origin = props.origin;
  const generation = songGeneration;
  const isCurrent = () => generation === songGeneration;
  if (key === "download") {
    if (!canDownload.value || !song) return;
    showPopover.value = false;
    songDownload.openDownloadDialog(origin?.song ?? song, origin ? { localSong: song, origin, isCurrent } : undefined);
    return;
  }
  if (key === "share" || key === "comments") {
    if (!song || !origin) return;
    showPopover.value = false;
    const original = await refreshLocalSongOrigin(song, origin, isCurrent);
    if (!original) return;
    if (key === "share" && runtime.canShareSong(original.song.source, original.song.id)) {
      shareDialog.value?.openForSong(original.song);
    } else if (key === "comments" && isSongCommentSource(original.song.source)) {
      commentSong.value = original.song;
    }
    return;
  }
  if (key === "listen-together") {
    if (listenTogetherUnavailable.value) {
      window.$message?.warning?.("在线服务不可用，一起听暂不可用");
      return;
    }
    showPopover.value = false;
    actionDialogs.openListenTogether();
    return;
  }
  showPopover.value = false;
  actionDialogs.openLanLink();
}
</script>

<style scoped lang="scss">
.more-actions-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  user-select: none;
  overflow: hidden;
  overscroll-behavior: contain;
}

.more-action-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 12px;
  border-radius: var(--radius-control);
  font-size: 13px;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    color 0.18s ease;
  color: var(--color-text-default);

  &:hover:not(.is-disabled) {
    background-color: var(--color-bg-hover, rgba(0, 0, 0, 0.06));
  }

  &.is-active {
    color: var(--color-primary);
    font-weight: 700;
  }

  &.is-disabled {
    opacity: 0.45;
    cursor: not-allowed;
  }

  .option-content {
    display: flex;
    align-items: center;
    gap: 8px;
    min-width: 0;
  }

  .option-icon {
    flex-shrink: 0;
    font-size: 18px;
  }

  .option-label {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .option-check {
    flex-shrink: 0;
    color: var(--color-primary);
  }
}
</style>

<style lang="scss">
.player-more-actions-popover {
  overflow: hidden !important;
  scrollbar-width: none !important;
  -ms-overflow-style: none !important;

  &::-webkit-scrollbar {
    display: none !important;
    width: 0 !important;
    height: 0 !important;
  }
}
</style>
