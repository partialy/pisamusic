<template>
    <div class="sequence-item" :class="{ 'active': active }" @dblclick="!sorting && playSong()">
        <div class="index">
            {{ index + 1 }}
        </div>
        <div class="cover">
            <n-image class="cover-img" :src="cover" :fallback-src="defaultSongCover" preview-disabled />
        </div>
        <div class="info">
            <div class="name" :title="name"><SongTitle :name="name" :song="item" /></div>
            <div class="artist" :title="item.singer">{{ item.singer }}</div>
        </div>
        <button v-if="sorting" type="button" class="sort-handle" title="按住拖动排序" aria-label="拖动排序" @click.stop @dblclick.stop>
            <GripVertical :size="20" />
        </button>
        <div v-else class="duration">
            <span class="duration-text">{{ formatDuration(item.duration) }}</span>
            <n-button v-if="!item.id.startsWith('pc:')" text circle class="collect-btn" @click="collector.collectSong(props.item)"
                :aria-pressed="collector.containsSong(item)" :title="collector.containsSong(item) ? '取消收藏' : '收藏'">
                <n-icon size="22" :color="collector.containsSong(item) ? '#ff5d6c' : undefined" :component="CollectIcon"></n-icon>
            </n-button>
            <n-button text circle @click="deleteSong" title="删除" class="delete-btn">
                <n-icon size="24" class="icon" :component="CloseIcon"></n-icon>
            </n-button>

        </div>
    </div>
</template>

<script setup lang="ts">
import { GripVertical } from 'lucide-vue-next';
import SongTitle from "@/components/common/SongTitle.vue";
import { CloseIcon, CollectIcon } from '@/icons';
import { NImage, NIcon } from 'naive-ui';
import { computed } from 'vue';
import { defaultSongCover, formatDuration, getSongCover } from '@/utils/common';
import { useCollectStore } from '@/store';
import type { Song } from '@/types/song';
import { usePlaybackCommands } from '@/listenTogether/playbackCommands';

const collector = useCollectStore()
const playbackCommands = usePlaybackCommands()
const props = defineProps<{
    item: Song,
    index: number,
    active: boolean,
    queueItemId?: string | null
    playNext?: boolean
    sorting?: boolean
}>()

const cover = computed(() => {
    return getSongCover(props.item, 240)
})

const name = computed(() => {
    if (props.item.name && props.item.name.includes(' - ')) {
        return props.item.name.split(' - ')[1]
    }
    return props.item.name || '未知'
})

const playSong = () => {
    if(props.playNext)void playbackCommands.playNextItem(props.item);
    else void playbackCommands.playQueueItem(props.queueItemId ?? null, props.item)
}

const deleteSong = () => {
    if(props.playNext)playbackCommands.removePlayNext(props.item);
    else playbackCommands.removeQueueItem(props.queueItemId ?? null, props.item)
}

</script>

<style scoped lang="scss">
.sequence-item {
    width: 100%;
    padding: 0 4px;
    height: 50px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    border: 1px solid transparent;
    border-radius: var(--radius-control);
    color: var(--queue-text-primary, var(--text-primary));
    transition:
        background-color 0.18s ease,
        border-color 0.18s ease,
        color 0.18s ease;

    &:hover {
        background: var(--queue-row-hover, var(--surface-row-hover));

        .delete-btn,
        .collect-btn {
            cursor: pointer;
            display: block !important;
            color: var(--queue-text-secondary, var(--text-secondary));

            &:hover {
                color: #ef4444;
            }
        }

        .duration-text {
            display: none !important;
        }

        .delete-btn {
            color: var(--queue-text-secondary, var(--text-secondary));
        }
    }

    &.active {
        background: var(--queue-row-playing, var(--surface-row-playing)) !important;
        border-color: var(--queue-row-playing-border, transparent) !important;

        &:hover {
            border-color: var(--queue-row-playing-border, transparent) !important;
        }

        .index,
        .name {
            color: var(--queue-accent, var(--text-accent)) !important;
        }

        .artist,
        .duration {
            color: var(--queue-accent, var(--text-accent)) !important;
        }
    }

    .index {
        width: 40px;
        text-align: center;
        color: var(--queue-text-secondary, var(--text-secondary));
    }

    .cover {
        width: 40px;
        height: 40px;
        overflow: hidden;
        border-radius: var(--radius-control);

        .cover-img {
            width: 100%;
            height: 100%;
        }
    }

    .info {
        width: calc(100% - 150px);
        margin-left: 10px;

        .name {
            font-size: 14px;
            color: var(--queue-text-primary, var(--text-primary));
            overflow: hidden;
            text-overflow: ellipsis;
            white-space: nowrap;
        }

        .artist {
            font-size: 12px;
            color: var(--queue-text-secondary, var(--text-secondary));
            overflow: hidden;
            text-overflow: ellipsis;
            white-space: nowrap;
        }
    }

    .sort-handle {
        flex: 0 0 50px;
        display: grid;
        place-items: center;
        border: 0;
        background: transparent;
        color: var(--queue-text-secondary, var(--text-secondary));
        cursor: grab;
        touch-action: none;
        -webkit-app-region: no-drag;
        &:hover { color: var(--queue-accent, var(--text-accent)); }
        &:active { cursor: grabbing; }
    }

    .duration {
        font-size: 12px;
        text-align: center;
        margin-right: 10px;
        width: 50px;
        color: var(--queue-text-secondary, var(--text-secondary));
        display: flex;
        align-items: center;
        justify-content: center;
        gap: 6px;

        .delete-btn,
        .collect-btn {
            display: none;
        }

        .duration-text {
            display: block;
        }
    }
}
</style>
