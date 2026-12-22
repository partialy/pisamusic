<template>
    <div class="play-sequence" :class="{ 'is-player-glass': variant === 'player' }">
        <div class="sequence-header">
            <div class="header-left">
                <span class="header-text">{{ listenTogether.enabled ? "一起听队列" : "播放队列" }}</span>
                <n-button
                    text
                    circle
                    class="history-icon-btn"
                    :title="listenTogether.enabled ? '一起听中不可查看历史播放队列' : '历史播放队列'"
                    :aria-label="listenTogether.enabled ? '一起听中不可查看历史播放队列' : '历史播放队列'"
                    :disabled="listenTogether.enabled"
                    @click="openHistory"
                >
                    <n-icon :size="18" class="history-icon" :component="History" />
                </n-button>
            </div>
            <n-button :title="listenTogether.enabled ? '一起听中不能清空队列' : '清空列表'" text circle
                :disabled="listenTogether.enabled" @click="clearSequence">
                <n-icon class="delete-icon" :component="DeleteIcon"></n-icon>
            </n-button>
        </div>

        <div v-if="!listenTogether.enabled" class="queue-tabs">
            <AppSegmentedControl
                v-model="section"
                label="播放队列视图切换"
                :options="queueSectionOptions"
                block
                size="compact"
                class="queue-segmented"
            />
        </div>

        <div class="sequence-toolbar">
            <div class="toolbar-left">
                <span>共 {{ currentList.length }} 首</span>
                <n-spin :size="14" v-if="isLoading"></n-spin>
            </div>
            <div class="toolbar-right">
                <n-button
                    v-if="!listenTogether.enabled && section === 'next'"
                    text
                    size="small"
                    class="clear-next-btn"
                    :disabled="!playNextQueue.length"
                    @click="playbackCommands.clearPlayNext()"
                >
                    <template #icon><n-icon :size="14" :component="Trash2" /></template>
                    清空插播
                </n-button>
                <n-button v-if="!listenTogether.enabled" text size="small" class="queue-sort-btn"
                    :disabled="!sorting && (!!searchValue || localList.length < 2)"
                    :aria-pressed="sorting" :title="sorting ? '完成排序' : '拖动歌曲排序'"
                    @click="toggleSorting">
                    <template #icon><n-icon :size="16" :component="sorting ? Check : ArrowDownUp" /></template>
                    {{ sorting ? '完成' : '排序' }}
                </n-button>
                <n-button text circle title="搜索歌曲" @click="search">
                    <n-icon class="search-icon" :component="SearchIcon"></n-icon>
                </n-button>
            </div>
        </div>

        <AppModal v-model:show="historyVisible" title="历史播放队列" :icon="History" :width="660" :close-disabled="restoring">
            <div class="history-modal-body">
                <div class="history-toolbar">
                    <div class="history-summary-meta">
                        <span class="history-count-badge">共 {{ history.length }} 条</span>
                        <span class="history-limit-tip">最多保留最近 100 个播放队列</span>
                    </div>
                    <n-button
                        round
                        size="small"
                        type="error"
                        secondary
                        :disabled="!history.length || restoring"
                        @click="confirmClearHistory"
                    >
                        <template #icon><Trash2 :size="14" /></template>
                        清空全部
                    </n-button>
                </div>

                <div v-if="history.length" class="history-list">
                    <div
                        v-for="item in history"
                        :key="item.id"
                        class="history-card"
                        :class="{ 'is-expanded': expandedHistory === item.id }"
                    >
                        <div class="history-card-head">
                            <button
                                type="button"
                                class="history-card-main"
                                :aria-expanded="expandedHistory === item.id"
                                @click="toggleHistoryExpand(item.id)"
                            >
                                <img
                                    class="history-cover"
                                    :src="getHistoryCover(item)"
                                    alt=""
                                    @error="onCoverError"
                                />
                                <div class="history-info">
                                    <div class="history-title-row">
                                        <strong class="history-title">{{ getHistoryPrimarySong(item)?.name || '播放队列' }}</strong>
                                        <span v-if="getHistoryPrimarySong(item)?.singer" class="history-singer">
                                            {{ getHistoryPrimarySong(item)?.singer }}
                                        </span>
                                    </div>
                                    <div class="history-meta-row">
                                        <span class="history-chip">共 {{ item.queue.length }} 首</span>
                                        <span v-if="item.playNextQueue?.length" class="history-chip is-accent">
                                            插播 {{ item.playNextQueue.length }} 首
                                        </span>
                                        <span class="history-meta-text">
                                            <Clock3 :size="12" aria-hidden="true" />
                                            {{ formatPosition(item.positionSeconds ?? 0) }}
                                        </span>
                                        <span class="history-meta-dot">·</span>
                                        <span class="history-meta-text">{{ formatHistoryTime(item.updatedAt) }}</span>
                                    </div>
                                </div>
                            </button>

                            <div class="history-card-actions">
                                <n-button
                                    round
                                    size="small"
                                    type="primary"
                                    :disabled="listenTogether.enabled || restoring"
                                    @click="restoreHistory(item)"
                                >
                                    <template #icon><Play :size="14" /></template>
                                    恢复
                                </n-button>
                                <n-button
                                    circle
                                    size="small"
                                    quaternary
                                    type="error"
                                    title="删除此历史队列"
                                    aria-label="删除此历史队列"
                                    :disabled="restoring"
                                    @click="confirmDeleteHistory(item.id)"
                                >
                                    <template #icon><Trash2 :size="15" /></template>
                                </n-button>
                                <n-button
                                    circle
                                    size="small"
                                    quaternary
                                    :title="expandedHistory === item.id ? '收起明细' : '展开明细'"
                                    :aria-label="expandedHistory === item.id ? '收起明细' : '展开明细'"
                                    @click="toggleHistoryExpand(item.id)"
                                >
                                    <template #icon>
                                        <ChevronDown
                                            :size="16"
                                            class="expand-chevron"
                                            :class="{ 'is-open': expandedHistory === item.id }"
                                        />
                                    </template>
                                </n-button>
                            </div>
                        </div>

                        <div v-if="expandedHistory === item.id" class="history-details">
                            <template v-if="item.playNextQueue?.length">
                                <div class="history-section-title">
                                    <span>插播列表</span>
                                    <span class="history-section-count">{{ item.playNextQueue.length }} 首</span>
                                </div>
                                <div class="history-track-list">
                                    <div v-for="(song, i) in item.playNextQueue" :key="'next:' + i" class="history-track">
                                        <span class="history-track-index">{{ i + 1 }}</span>
                                        <span class="history-track-name">{{ song.name }}</span>
                                        <span class="history-track-singer">{{ song.singer }}</span>
                                    </div>
                                </div>
                            </template>

                            <div class="history-section-title">
                                <span>当前队列</span>
                                <span class="history-section-count">{{ item.queue.length }} 首</span>
                            </div>
                            <div class="history-track-list">
                                <div
                                    v-for="(song, i) in item.queue"
                                    :key="'main:' + i"
                                    class="history-track"
                                    :class="{ 'history-current': isHistoryCurrentTrack(item, song, i) }"
                                >
                                    <span class="history-track-index">{{ i + 1 }}</span>
                                    <span class="history-track-name">{{ song.name }}</span>
                                    <span class="history-track-singer">{{ song.singer }}</span>
                                    <span v-if="isHistoryCurrentTrack(item, song, i)" class="history-current-badge">
                                        上次播放
                                    </span>
                                </div>
                            </div>
                        </div>
                    </div>
                </div>
                <n-empty v-else class="history-empty" description="暂无历史播放队列" />
            </div>
        </AppModal>

        <Transition name="queue-search">
          <div v-show="showSearch" class="sequence-search-panel" :inert="!showSearch" :aria-hidden="!showSearch">
            <div class="sequence-search">
              <n-input
                round
                clearable
                v-model:value="searchValue"
                placeholder="搜索歌曲"
                :theme-overrides="searchInputThemeOverrides"
              >
                <template #prefix><n-icon :component="SearchIcon" class="search-icon" /></template>
              </n-input>
              <button type="button" class="clear-search" @click="clearSearch">取消</button>
            </div>
          </div>
        </Transition>
        <div class="sequence-list" ref="sequenceList">
            <AnimatedSortableList v-if="height > 0" ref="virtListRef" :start="locateStartIndex" :min-size="50" :list="currentList"
                :animated="sorting" :enabled="sorting && !listenTogether.enabled && !searchValue"
                :style="{ height: height + 'px' }" item-key="key" @reorder="reorderQueue">
                <template #default="{ itemData, index }">
                    <SequenceItem :item="itemData.song" :queue-item-id="itemData.queueItemId"
                        :index="index" :active="itemData.key === activeItemKey" :play-next="!listenTogether.enabled && section === 'next'"
                        :sorting="sorting" />
                </template>
                <template #empty>
                    <div class="sequence-empty">
                        <span>{{ searchValue ? '没有找到相关歌曲' : '当前列表为空' }}</span>
                    </div>
                </template>
            </AnimatedSortableList>

            <n-float-button :right="10" :bottom="20" @click="locate">
                <n-button text circle @click="locate">
                    <n-icon size="24" :component="LocateIcon"></n-icon>
                </n-button>
            </n-float-button>
        </div>
    </div>
</template>

<script setup lang="ts">
import { SearchIcon, DeleteIcon, LocateIcon } from '@/icons';
import { ArrowDownUp, Check, ChevronDown, Clock3, History, Play, Trash2 } from 'lucide-vue-next';
import { ref, computed, nextTick, onMounted, h, useTemplateRef, onUnmounted, watch } from 'vue';
import { NInput, NFloatButton, NButton, NIcon, NEmpty, NSpin } from 'naive-ui';
import { SequenceItem } from '.';
import AppModal from '@/components/common/AppModal.vue';
import AppSegmentedControl from '@/components/common/AppSegmentedControl.vue';
import AnimatedSortableList from '@/components/list/AnimatedSortableList.vue';
import { useAudioStore, useListenTogetherStore } from '@/store';
import { storeToRefs } from 'pinia';
import type { Song } from '@/types/song';
import { defaultSongCover, getSongCover } from '@/utils/common';
import { fromListenTogetherSong } from '@/listenTogether/listenTogetherSong';
import { usePlaybackCommands } from '@/listenTogether/playbackCommands';
import {captureLibraryRevision,isCurrentLibraryRevision,onLibraryIdentityChanged} from '@/utils/libraryIdentity';
import electronAPI from "@/utils/electron";

const props = withDefaults(defineProps<{
    variant?: 'default' | 'player'
}>(), {
    variant: 'default'
})

const searchInputThemeOverrides = computed(() =>
    props.variant === 'player'
        ? {
              color: 'rgba(255, 255, 255, 0.1)',
              colorFocus: 'rgba(255, 255, 255, 0.15)',
              border: '1px solid rgba(255, 255, 255, 0.16)',
              borderHover: '1px solid rgba(255, 255, 255, 0.3)',
              borderFocus: '1px solid rgba(255, 255, 255, 0.45)',
              boxShadowFocus: 'none',
              textColor: 'rgba(255, 255, 255, 0.94)',
              placeholderColor: 'rgba(255, 255, 255, 0.48)',
              caretColor: '#ffffff',
              clearColor: 'rgba(255, 255, 255, 0.56)',
              clearColorHover: 'rgba(255, 255, 255, 0.92)',
              iconColor: 'rgba(255, 255, 255, 0.68)',
          }
        : undefined
)

const player = useAudioStore()
const listenTogether = useListenTogetherStore()
const playbackCommands = usePlaybackCommands()
const { playlist, currentSong, playNextQueue } = storeToRefs(player)
const section=ref<'main'|'next'>('main')
const queueSectionOptions = computed(() => [
    { value: 'main' as const, label: '当前队列', badge: playlist.value.length },
    { value: 'next' as const, label: '插播列表', badge: playNextQueue.value.length },
])
type QueueHistoryEntry = Awaited<ReturnType<typeof window.electronAPI.listQueueHistory>>[number];
const historyVisible=ref(false),history=ref<QueueHistoryEntry[]>([]),sorting=ref(false);
const expandedHistory=ref(''), restoring=ref(false)
const localList=computed(()=>section.value==='next'?playNextQueue.value:playlist.value);
function toggleSorting(){
    if(sorting.value){sorting.value=false;return;}
    if(listenTogether.enabled||searchValue.value||localList.value.length<2)return;
    clearSearch();
    sorting.value=true;
}
function reorderQueue(_rows:SequenceDisplayItem[],from:number,to:number){
    if(!sorting.value||listenTogether.enabled||searchValue.value)return;
    if(section.value==='next')playbackCommands.reorderPlayNext(from,to);
    else playbackCommands.reorderQueue(from,to);
}
watch(()=>listenTogether.enabled,enabled=>{if(enabled){section.value='main';sorting.value=false;}});
watch(section,()=>{sorting.value=false;},{flush:'sync'});
watch(()=>localList.value.length,length=>{if(length<2)sorting.value=false;});
let historyRevision=-1;
const stopHistoryIdentity=onLibraryIdentityChanged(()=>{sorting.value=false;history.value=[];historyVisible.value=false;historyRevision=-1;expandedHistory.value='';});
onUnmounted(stopHistoryIdentity);
async function openHistory(){
    if(listenTogether.enabled)return;
    try {
        const rev=await captureLibraryRevision();
        const list=await electronAPI.listQueueHistory(rev);
        if(!isCurrentLibraryRevision(rev))return;
        historyRevision=rev;history.value=list;historyVisible.value=true;expandedHistory.value='';
    } catch {window.$message?.warning?.('加载历史队列失败，请重试');}
}
function toggleHistoryExpand(id:string){
    expandedHistory.value = expandedHistory.value === id ? '' : id;
}
function getHistoryPrimarySong(item:QueueHistoryEntry){
    if(item.currentSong){
        const matched = item.queue.find(song => song.source === item.currentSong?.source && song.id === item.currentSong?.id);
        if(matched) return matched;
    }
    return item.queue[item.currentIndex] || item.queue[0];
}
function getHistoryCover(item:QueueHistoryEntry){
    const primary = getHistoryPrimarySong(item);
    return primary ? getSongCover(primary as Song, 240) : defaultSongCover;
}
function onCoverError(event:Event){
    const img = event.target as HTMLImageElement | null;
    if(img && img.src !== defaultSongCover){
        img.src = defaultSongCover;
    }
}
function isHistoryCurrentTrack(item:QueueHistoryEntry, song:QueueHistoryEntry['queue'][number], index:number){
    if(item.currentSong){
        return song.source === item.currentSong.source && song.id === item.currentSong.id;
    }
    return index === item.currentIndex;
}
function formatHistoryTime(ts:number | string){
    const date = new Date(ts);
    const pad = (n:number) => String(n).padStart(2, '0');
    const now = new Date();
    const isSameYear = date.getFullYear() === now.getFullYear();
    const datePart = isSameYear
        ? `${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
        : `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
    return `${datePart} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
function confirmClearHistory(){
    window.$dialog.create({title:'清空历史队列',content:'确定清空全部历史队列吗？',positiveText:'确定',negativeText:'取消',onPositiveClick:clearHistory});
}
async function clearHistory(){
    const rev=historyRevision;if(!isCurrentLibraryRevision(rev))return;
    try {await electronAPI.clearQueueHistory(rev);if(isCurrentLibraryRevision(rev))history.value=[];}
    catch{window.$message?.warning?.('清空历史失败，请重试');}
}
function confirmDeleteHistory(id:string){
    window.$dialog.create({title:'删除历史队列',content:'确定删除此历史队列吗？',positiveText:'确定',negativeText:'取消',onPositiveClick:()=>deleteHistory(id)});
}
async function deleteHistory(id:string){
    const rev=historyRevision;if(!isCurrentLibraryRevision(rev))return;
    try{await electronAPI.deleteQueueHistory(id,rev);if(isCurrentLibraryRevision(rev))history.value=history.value.filter(item=>item.id!==id);}
    catch{window.$message?.warning?.('删除历史失败，请重试');}
}
function formatPosition(seconds:number){
    const value=Math.max(0,Math.floor(seconds)||0);
    return Math.floor(value/60)+':'+String(value%60).padStart(2,'0');
}
async function restoreHistory(item:QueueHistoryEntry){
    if(restoring.value||listenTogether.enabled||!isCurrentLibraryRevision(historyRevision))return;
    const revision=historyRevision;
    const songs=item.queue as Song[];
    const current=item.currentSong?songs.find(song=>song.source===item.currentSong?.source&&song.id===item.currentSong?.id):songs[item.currentIndex];
    if(!current)return;
    restoring.value=true;
    try {
        const ok=await playbackCommands.restoreQueueHistory(songs,current,item.positionSeconds??0,(item.playNextQueue??[]) as Song[],()=>isCurrentLibraryRevision(revision));
        if(ok&&isCurrentLibraryRevision(revision))historyVisible.value=false;
        else window.$message?.warning?.('无法恢复历史队列');
    } catch {window.$message?.warning?.('恢复历史队列失败，请重试');}
    finally{restoring.value=false;}
}

type SequenceDisplayItem = {
    key: string;
    queueItemId: string | null;
    song: Song;
}

const sourceList = computed<SequenceDisplayItem[]>(() => {
    if (listenTogether.enabled) {
        return listenTogether.queue.items.map((item) => ({
            key: item.queueItemId,
            queueItemId: item.queueItemId,
            song: fromListenTogetherSong(item.song),
        }))
    }
    return localList.value.map((song, index) => ({
        key: `${song.source}:${song.id}:${index}`,
        queueItemId: null,
        song,
    }))
})

const currentList = computed(() => {
    return searchValue.value ? filterList.value : sourceList.value
})

const sequenceList = useTemplateRef('sequenceList')
const virtListRef = useTemplateRef('virtListRef')
const searchValue = ref('')
const showSearch = ref(false)
const activeItemKey = computed(() => {
    if (listenTogether.enabled) return listenTogether.queue.currentItemId
    if(section.value==='next')return null
    const index = playlist.value.findIndex((song) =>
        song.source === currentSong.value?.source && song.id === currentSong.value?.id
    )
    return index >= 0 ? `${playlist.value[index].source}:${playlist.value[index].id}:${index}` : null
})
const startIndex = computed(() => {
    const index = currentList.value.findIndex((item) => item.key === activeItemKey.value)
    return Math.max(index, 0)
})

const clearSequence = () => {
    window.$dialog.create({
        style: { borderRadius: "var(--radius-control)" },
        title: '清空播放列表',
        type: 'error',
        icon: () => h(DeleteIcon),
        content: '确定要清空播放列表吗？',
        // @ts-ignore
        positiveButtonProps: { style: { borderRadius: "var(--radius-pill)" } },
        // @ts-ignore
        negativeButtonProps: { style: { borderRadius: "var(--radius-pill)" } },
        positiveText: '确定',
        negativeText: '取消',
        onPositiveClick: () => {
            playbackCommands.clearPlaylist()
        }
    })
}

const search = () => {
    sorting.value = false
    showSearch.value = !showSearch.value
    searchValue.value = ''
}

const filterList = computed(() => {
    return sourceList.value.filter(item =>
        item.song.name.includes(searchValue.value) || item.song.singer.includes(searchValue.value)
    )
})

const clearSearch = () => {
    searchValue.value = ''
    showSearch.value = false
}

const height = ref(0)

const locateStartIndex = computed(() => {
    const viewportHeight = height.value || sequenceList.value?.clientHeight || 0
    const maxScrollTop = Math.max(currentList.value.length * 50 - viewportHeight, 0)
    const maxStart = Math.floor(maxScrollTop / 50)
    return Math.min(startIndex.value, maxStart)
})

const observer = new ResizeObserver(entries => {
    if (entries[0]) {
        height.value = entries[0].contentRect.height
    }
})

const renderCurrentWindow = () => {
    const list = virtListRef.value
    if (!list || currentList.value.length === 0) return

    const viewportHeight = sequenceList.value?.clientHeight || height.value
    const visibleCount = Math.max(Math.ceil(viewportHeight / 50), 1)
    const windowStart = locateStartIndex.value
    const renderBegin = Math.max(windowStart - 2, 0)
    const renderEnd = Math.min(windowStart + visibleCount + 2, currentList.value.length - 1)

    list.renderWindow(renderBegin, renderEnd)
}

const locate = async () => {
    if (!currentSong.value) return
    section.value='main'
    await nextTick()
    requestAnimationFrame(() => {
        const list = virtListRef.value
        if (!list) return
        const viewportHeight = sequenceList.value?.clientHeight || height.value
        const maxScrollTop = Math.max(currentList.value.length * 50 - viewportHeight, 0)
        list.scrollToOffset(Math.min(startIndex.value * 50, maxScrollTop))
        requestAnimationFrame(() => {
            renderCurrentWindow()
        })
    })
}

const isLoading = ref(false)

onMounted(async () => {
    if (sequenceList.value) {
        height.value = sequenceList.value.clientHeight
        observer.observe(sequenceList.value)
    }
    await locate()
})

onUnmounted(() => observer.disconnect())
</script>

<style scoped lang="scss">
.queue-tabs {
    padding: 0 15px 6px;
    flex-shrink: 0;
}

.history-modal-body {
    display: flex;
    flex-direction: column;
    gap: 12px;
    color: var(--text-primary);
}

.history-toolbar {
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
}

.history-summary-meta {
    display: flex;
    align-items: center;
    gap: 8px;
}

.history-count-badge {
    display: inline-flex;
    align-items: center;
    padding: 3px 10px;
    border-radius: var(--radius-pill);
    background: var(--surface-input);
    border: 1px solid var(--border-subtle);
    color: var(--text-primary);
    font-size: 12px;
    font-weight: 600;
    font-variant-numeric: tabular-nums;
}

.history-limit-tip {
    font-size: 12px;
    color: var(--text-secondary);
}

.history-list {
    display: flex;
    flex-direction: column;
    gap: 10px;
    max-height: 60vh;
    overflow-y: auto;
    padding-right: 2px;
}

.history-card {
    border-radius: var(--radius-control);
    background: var(--surface-card);
    border: 1px solid var(--border-subtle);
    transition: border-color 180ms ease, background-color 180ms ease;

    &:hover {
        border-color: var(--border-strong);
    }

    &.is-expanded {
        border-color: var(--border-row-selected);
    }
}

.history-card-head {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 10px 12px;
}

.history-card-main {
    flex: 1;
    min-width: 0;
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 0;
    border: 0;
    background: transparent;
    color: inherit;
    text-align: left;
    cursor: pointer;
    font: inherit;
}

.history-cover {
    width: 44px;
    height: 44px;
    border-radius: 10px;
    object-fit: cover;
    flex-shrink: 0;
    background: var(--surface-input);
    border: 1px solid var(--border-subtle);
}

.history-info {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 5px;
}

.history-title-row {
    display: flex;
    align-items: baseline;
    gap: 8px;
    min-width: 0;
}

.history-title {
    font-size: 13.5px;
    font-weight: 600;
    color: var(--text-primary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.history-singer {
    font-size: 12px;
    color: var(--text-secondary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    flex-shrink: 1;
}

.history-meta-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
    font-size: 11.5px;
    color: var(--text-secondary);
    font-variant-numeric: tabular-nums;
}

.history-chip {
    display: inline-flex;
    align-items: center;
    padding: 1px 7px;
    border-radius: var(--radius-pill);
    background: var(--surface-input);
    border: 1px solid var(--border-subtle);
    color: var(--text-secondary);
    font-size: 11px;
    font-weight: 500;

    &.is-accent {
        background: var(--surface-row-selected);
        border-color: var(--border-row-selected);
        color: var(--text-accent);
        font-weight: 600;
    }
}

.history-meta-text {
    display: inline-flex;
    align-items: center;
    gap: 3px;
    color: var(--text-secondary);
}

.history-meta-dot {
    color: var(--text-tertiary);
}

.history-card-actions {
    display: flex;
    align-items: center;
    gap: 4px;
    flex-shrink: 0;
}

.expand-chevron {
    transition: transform 200ms ease;

    &.is-open {
        transform: rotate(180deg);
    }
}

.history-details {
    margin: 0 12px 12px;
    padding: 8px 10px;
    max-height: 260px;
    overflow-y: auto;
    border-radius: calc(var(--radius-control) - 2px);
    background: var(--surface-input);
    border: 1px solid var(--border-subtle);
    display: flex;
    flex-direction: column;
    gap: 6px;
}

.history-section-title {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 4px 6px 2px;
    font-size: 12px;
    font-weight: 600;
    color: var(--text-secondary);
}

.history-section-count {
    font-weight: 500;
    font-size: 11.5px;
    color: var(--text-tertiary);
}

.history-track-list {
    display: flex;
    flex-direction: column;
    gap: 2px;
}

.history-track {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 5px 8px;
    border-radius: 8px;
    font-size: 12.5px;
    color: var(--text-primary);

    &:hover {
        background: var(--surface-row-hover);
    }
}

.history-track-index {
    width: 22px;
    flex-shrink: 0;
    font-size: 11.5px;
    color: var(--text-tertiary);
    text-align: right;
    font-variant-numeric: tabular-nums;
}

.history-track-name {
    font-weight: 500;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.history-track-singer {
    font-size: 12px;
    color: var(--text-secondary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    flex-shrink: 1;
}

.history-current {
    color: var(--text-accent);
    background: var(--surface-row-playing);

    .history-track-index,
    .history-track-name {
        color: var(--text-accent);
        font-weight: 600;
    }
}

.history-current-badge {
    margin-left: auto;
    flex-shrink: 0;
    padding: 1px 7px;
    border-radius: var(--radius-pill);
    background: var(--surface-row-selected);
    color: var(--text-accent);
    font-size: 11px;
    font-weight: 600;
}

.history-empty {
    padding: 32px 0;
}

.sequence-search-panel { flex: 0 0 auto; height: 44px; overflow: hidden; }
.queue-search-enter-active, .queue-search-leave-active { transition: height 300ms ease, opacity 300ms ease, transform 300ms ease; }
.queue-search-enter-from, .queue-search-leave-to { height: 0; opacity: 0; transform: translateY(-8px); }
@media (prefers-reduced-motion: reduce) {
    .queue-search-enter-active, .queue-search-leave-active, .expand-chevron { transition: none; }
}

.play-sequence {
    width: 100%;
    height: 100%;
    display: flex;
    flex-direction: column;
    color: var(--text-primary);
    background: transparent;

    .sequence-header {
        padding: 15px 15px 10px;
        width: 100%;
        height: 48px;
        flex-shrink: 0;
        display: flex;
        align-items: center;
        justify-content: space-between;

        .header-left {
            display: flex;
            align-items: center;
            gap: 6px;
            min-width: 0;
        }

        .header-text {
            font-weight: 600;
            font-size: 15px;
            display: flex;
            align-items: center;
        }

        .history-icon-btn {
            width: 28px;
            height: 28px;
            border-radius: 50%;
            color: var(--text-secondary);
            transition: background-color 180ms ease, color 180ms ease;

            &:hover:not(:disabled) {
                background: var(--surface-control-hover);
                color: var(--text-accent);
            }
        }

        .history-icon {
            color: inherit;
        }

        .delete-icon {
            color: var(--text-secondary);
            font-size: 24px;

            &:hover {
                color: red !important;
            }
        }   
    }

    .sequence-toolbar {
        padding: 0 15px;
        width: 100%;
        height: 36px;
        flex-shrink: 0;
        display: flex;
        align-items: center;
        justify-content: space-between;

        .toolbar-left {
            font-size: 13px;
            color: var(--text-secondary);
            gap: 8px;
            display: flex;
            flex-direction: row;
            align-items: center;
        }

        .toolbar-right {
            display: flex;
            align-items: center;
            gap: 10px;
            cursor: pointer;
            -webkit-app-region: no-drag;

            .queue-sort-btn {
                color: var(--queue-text-secondary, var(--text-secondary));
                &[aria-pressed="true"] { color: var(--queue-accent, var(--text-accent)); }
            }

            .clear-next-btn {
                font-size: 12px;
                color: var(--text-secondary);

                &:hover:not(:disabled) {
                    color: var(--text-accent);
                }
            }

            .search-icon {
                color: var(--text-secondary);
                font-size: 20px;

                &:hover {
                    color: var(--text-primary);
                }
            }
        }
    }

    .sequence-search {
        padding: 0 15px;
        width: 100%;
        height: 40px;
        flex-shrink: 0;
        background: transparent;
        display: flex;
        align-items: center;

        .clear-search {
            border: 0;
            background: transparent;
            color: var(--text-secondary);
            font: inherit;
            flex-shrink: 0;
            cursor: pointer;
            width: 40px;
            margin-left: 10px;
            opacity: 0.7;

            &:hover {
                color: var(--text-accent);
                opacity: 1;
            }
        }
    }

    .sequence-list {
        flex: 1;
        width: 100%;
        min-height: 0;
        overflow-y: auto;
        scroll-behavior: smooth;

        .sequence-empty {
            width: 100%;
            height: 100%;
            display: flex;
            align-items: center;
            justify-content: center;
        }
    }
}

:deep(.n-input__placeholder) {
    color: var(--text-tertiary);
}

:deep(.n-input .n-input__input-el, .n-input .n-input__textarea-el) {
    color: var(--text-primary);
}

.play-sequence.is-player-glass {
    --queue-text-primary: rgba(255, 255, 255, 0.94);
    --queue-text-secondary: rgba(255, 255, 255, 0.68);
    --queue-text-tertiary: rgba(255, 255, 255, 0.46);
    --queue-row-hover: rgba(255, 255, 255, 0.09);
    --queue-row-playing: var(--queue-accent-bg, rgba(255, 255, 255, 0.16));
    --queue-row-playing-border: var(--queue-accent-border, rgba(255, 255, 255, 0.28));
    --queue-accent: var(--queue-accent-color, #ffffff);

    background: transparent;
    color: var(--queue-text-primary);

    .sequence-header {
        border-bottom: 1px solid rgba(255, 255, 255, 0.08);
        margin-bottom: 8px;

        .history-icon-btn {
            color: var(--queue-text-secondary);

            &:hover:not(:disabled) {
                background: rgba(255, 255, 255, 0.14);
                color: var(--queue-text-primary);
            }
        }

        .delete-icon {
            color: var(--queue-text-secondary);
        }
    }

    .queue-segmented {
        background: rgba(255, 255, 255, 0.08);
        border-color: rgba(255, 255, 255, 0.14);

        :deep(.app-segmented-btn) {
            color: var(--queue-text-secondary);

            &:hover:not(:disabled):not(.selected) {
                background: rgba(255, 255, 255, 0.09);
                color: var(--queue-text-primary);
            }

            &.selected {
                background: rgba(255, 255, 255, 0.2);
                color: var(--queue-text-primary);
                box-shadow: 0 2px 8px rgba(0, 0, 0, 0.18);
            }
        }

        :deep(.app-segmented-badge) {
            background: rgba(255, 255, 255, 0.12);
            color: var(--queue-text-secondary);
        }

        :deep(.app-segmented-btn.selected .app-segmented-badge) {
            background: rgba(255, 255, 255, 0.22);
            color: var(--queue-text-primary);
        }
    }

    .sequence-toolbar {
        color: var(--queue-text-secondary);

        .toolbar-left {
            color: var(--queue-text-secondary);
        }

        .toolbar-right {
            .clear-next-btn {
                color: var(--queue-text-secondary);

                &:hover:not(:disabled) {
                    color: var(--queue-text-primary);
                }
            }

            .search-icon {
                color: var(--queue-text-secondary);

                &:hover {
                    color: var(--queue-text-primary);
                }
            }
        }
    }

    .sequence-search {
        background: transparent;

        .clear-search {
            color: var(--queue-text-secondary);
            opacity: 0.85;

            &:hover {
                color: var(--queue-accent);
                opacity: 1;
            }
        }

        :deep(.n-input .search-icon) {
            color: var(--queue-text-secondary);
        }

        :deep(.n-input .n-input__input-el) {
            color: var(--queue-text-primary);
        }

        :deep(.n-input__placeholder) {
            color: var(--queue-text-tertiary);
        }
    }

    .sequence-list {
        .sequence-empty {
            color: var(--queue-text-secondary);
        }

        &::-webkit-scrollbar {
            width: 5px;
        }

        &::-webkit-scrollbar-thumb {
            background: rgba(255, 255, 255, 0.18);
            border-radius: 999px;

            &:hover {
                background: rgba(255, 255, 255, 0.32);
            }
        }

        :deep(.n-float-button) {
            background: rgba(255, 255, 255, 0.14);
            border: 1px solid rgba(255, 255, 255, 0.22);
            backdrop-filter: blur(12px);
            -webkit-backdrop-filter: blur(12px);
            box-shadow: 0 6px 20px rgba(0, 0, 0, 0.35);
            color: rgba(255, 255, 255, 0.92);

            .n-button,
            .n-icon {
                color: rgba(255, 255, 255, 0.92);
            }

            &:hover {
                background: rgba(255, 255, 255, 0.24);
                border-color: rgba(255, 255, 255, 0.36);
            }
        }
    }
}
</style>
