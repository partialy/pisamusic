<template>
    <div class="play-sequence" :class="{ 'is-player-glass': variant === 'player' }">
        <div class="sequence-header">
            <span class="header-text">{{ listenTogether.enabled ? "一起听队列" : "播放队列" }}</span>
            <n-button :title="listenTogether.enabled ? '一起听中不能清空队列' : '清空列表'" text circle
                :disabled="listenTogether.enabled" @click="clearSequence">
                <n-icon class="delete-icon" :component="DeleteIcon"></n-icon>
            </n-button>

        </div>
        <div class="sequence-toolbar">
            <div class="toolbar-left">
                <span>共{{ currentList.length }}首</span>
                <n-spin size="mini" spinning v-if="isLoading"></n-spin>
            </div>
            <div class="toolbar-right">
                <n-button text :disabled="listenTogether.enabled" @click="openHistory">历史队列</n-button>
                <n-button text circle title="搜索歌曲" @click="search">
                    <n-icon class="search-icon" :component="SearchIcon"></n-icon>
                </n-button>
            </div>
        </div>

        <AppModal v-model:show="historyVisible" title="历史播放队列" :width="620" :close-disabled="restoring">
          <div class="history-toolbar">
            <span>共 {{ history.length }} 条 · 最多保留 100 条</span>
            <n-button size="small" :disabled="!history.length || restoring" @click="confirmClearHistory">清空全部</n-button>
          </div>
          <div class="history-list">
            <div v-for="item in history" :key="item.id" class="history-entry">
              <div class="history-summary">
                <button type="button" class="history-expand" :aria-expanded="expandedHistory === item.id" @click="expandedHistory = expandedHistory === item.id ? '' : item.id">
                  <strong>{{ item.queue[item.currentIndex]?.name || item.queue[0]?.name || '播放队列' }}</strong>
                  <span>{{ item.queue.length }} 首 · 插播 {{ item.playNextQueue?.length ?? 0 }} 首 · {{ formatPosition(item.positionSeconds ?? 0) }}</span>
                  <span>{{ new Date(item.updatedAt).toLocaleString() }} · {{ expandedHistory === item.id ? '收起' : '展开明细' }}</span>
                </button>
                <n-button size="small" :disabled="restoring" @click="confirmDeleteHistory(item.id)">删除</n-button>
                <n-button size="small" type="primary" :disabled="listenTogether.enabled || restoring" @click="restoreHistory(item)">恢复播放</n-button>
              </div>
              <div v-if="expandedHistory === item.id" class="history-details">
                <div v-if="item.playNextQueue?.length" class="history-section-title">插播队列</div>
                <div v-for="(song,i) in item.playNextQueue" :key="'next:'+i" class="history-track">{{ i+1 }}. {{ song.name }} · {{ song.singer }}</div>
                <div class="history-section-title">主队列</div>
                <div v-for="(song,i) in item.queue" :key="'main:'+i" class="history-track" :class="{ 'history-current': i === item.currentIndex }">{{ i+1 }}. {{ song.name }} · {{ song.singer }}{{ i===item.currentIndex ? ' · 上次播放' : '' }}</div>
              </div>
            </div>
            <n-empty v-if="!history.length" description="暂无历史队列"/>
          </div>
        </AppModal>
        <div v-if="!listenTogether.enabled" class="queue-tabs">
            <button type="button" :class="{ 'queue-tab-active': section === 'main' }" @click="section='main'">主队列 {{ playlist.length }}</button>
            <button type="button" :class="{ 'queue-tab-active': section === 'next' }" @click="section='next'">插播队列 {{ playNextQueue.length }}</button>
            <n-button v-if="section === 'next'" text size="small" :disabled="!playNextQueue.length" @click="playbackCommands.clearPlayNext()">清空插播</n-button>
        </div>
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
            <VirtList ref="virtListRef" :buffer="2" :start="startIndex" :min-size="64" :list="currentList"
                :style="{ height: height + 'px' }" item-key="key">
                <template #default="{ itemData, index }">
                    <div :draggable="!listenTogether.enabled && !searchValue" @dragstart="startDrag($event,index)" @dragover.prevent @drop.prevent="dropQueue(index)" @dragend="dragIndex=-1">
                    <SequenceItem :item="itemData.song" :queue-item-id="itemData.queueItemId"
                        :index="index" :active="itemData.key === activeItemKey" :play-next="!listenTogether.enabled && section === 'next'" />
                    </div>
                </template>
                <template #empty>
                    <div class="sequence-empty">
                        <span>{{ searchValue ? '没有找到相关歌曲' : '当前列表为空' }}</span>
                    </div>
                </template>
            </VirtList>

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
import { ref, computed, nextTick, onMounted, h, useTemplateRef, onUnmounted, watch } from 'vue';
import { NInput, NFloatButton, NButton, NIcon, NEmpty } from 'naive-ui';
import { SequenceItem } from '.';
import AppModal from '@/components/common/AppModal.vue';
import { VirtList } from 'vue-virt-list'
import { useAudioStore, useListenTogetherStore } from '@/store';
import { storeToRefs } from 'pinia';
import type { Song } from '@/types/song';
import { fromListenTogetherSong } from '@/listenTogether/listenTogetherSong';
import { usePlaybackCommands } from '@/listenTogether/playbackCommands';
import {captureLibraryRevision,isCurrentLibraryRevision,onLibraryIdentityChanged} from '@/utils/libraryIdentity';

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
const historyVisible=ref(false),history=ref<Awaited<ReturnType<typeof window.electronAPI.listQueueHistory>>>([]),dragIndex=ref(-1);
const expandedHistory=ref(''), restoring=ref(false)
let dragQueue:Song[]=[];
let dragSection:'main'|'next'='main';
const localList=computed(()=>section.value==='next'?playNextQueue.value:playlist.value);
function startDrag(e:DragEvent,index:number){
    if(listenTogether.enabled||searchValue.value){e.preventDefault();return;}
    dragIndex.value=index;dragSection=section.value;dragQueue=localList.value.slice();
    e.dataTransfer?.setData('text/plain','pisa-queue');
}
function dropQueue(index:number){
    if(!listenTogether.enabled&&!searchValue.value&&dragSection===section.value&&dragIndex.value>=0&&dragQueue.length===localList.value.length&&dragQueue.every((song,i)=>song===localList.value[i])){
        if(section.value==='next')playbackCommands.reorderPlayNext(dragIndex.value,index);
        else playbackCommands.reorderQueue(dragIndex.value,index);
    }
    dragIndex.value=-1;
}
watch(()=>listenTogether.enabled,enabled=>{if(enabled){section.value='main';dragIndex.value=-1;}});
watch(section,()=>{dragIndex.value=-1;});
let historyRevision=-1;
const stopHistoryIdentity=onLibraryIdentityChanged(()=>{history.value=[];historyVisible.value=false;historyRevision=-1;expandedHistory.value='';});
onUnmounted(stopHistoryIdentity);
async function openHistory(){
    try {
        const rev=await captureLibraryRevision();
        const list=await window.electronAPI.listQueueHistory(rev);
        if(!isCurrentLibraryRevision(rev))return;
        historyRevision=rev;history.value=list;historyVisible.value=true;expandedHistory.value='';
    } catch {window.$message?.warning?.('加载历史队列失败，请重试');}
}
function confirmClearHistory(){
    window.$dialog.create({title:'清空历史队列',content:'确定清空全部历史队列吗？',positiveText:'确定',negativeText:'取消',onPositiveClick:clearHistory});
}
async function clearHistory(){
    const rev=historyRevision;if(!isCurrentLibraryRevision(rev))return;
    try {await window.electronAPI.clearQueueHistory(rev);if(isCurrentLibraryRevision(rev))history.value=[];}
    catch{window.$message?.warning?.('清空历史失败，请重试');}
}
function confirmDeleteHistory(id:string){
    window.$dialog.create({title:'删除历史队列',content:'确定删除此历史队列吗？',positiveText:'确定',negativeText:'取消',onPositiveClick:()=>deleteHistory(id)});
}
async function deleteHistory(id:string){
    const rev=historyRevision;if(!isCurrentLibraryRevision(rev))return;
    try{await window.electronAPI.deleteQueueHistory(id,rev);if(isCurrentLibraryRevision(rev))history.value=history.value.filter(item=>item.id!==id);}
    catch{window.$message?.warning?.('删除历史失败，请重试');}
}
function formatPosition(seconds:number){
    const value=Math.max(0,Math.floor(seconds)||0);
    return Math.floor(value/60)+':'+String(value%60).padStart(2,'0');
}
async function restoreHistory(item:(typeof history.value)[number]){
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

const observer = new ResizeObserver(entries => {
    if (entries[0]) {
        height.value = entries[0].contentRect.height
    }
})

const renderCurrentWindow = () => {
    const list = virtListRef.value
    if (!list || currentList.value.length === 0) return

    const index = startIndex.value
    const clientSize = list.slotSize?.clientSize || height.value
    const visibleCount = Math.max(Math.ceil(clientSize / 64), 1)
    const renderBegin = Math.max(index - 2, 0)
    const renderEnd = Math.min(index + visibleCount + 2, currentList.value.length - 1)

    list.manualRender(renderBegin, renderEnd)
    list.forceUpdate()
}

const locate = async () => {
    if (!currentSong.value) return
    section.value='main'
    await nextTick()
    requestAnimationFrame(() => {
        virtListRef.value?.scrollToIndex(startIndex.value)
        requestAnimationFrame(() => {
            renderCurrentWindow()
        })
    })
}

const isLoading = ref(false)

onMounted(async () => {
    sequenceList.value && observer.observe(sequenceList.value)
    await locate()
})

onUnmounted(() => observer.disconnect())
</script>

<style scoped lang="scss">
.queue-tabs { display:flex; align-items:center; gap:8px; padding:0 15px 8px; flex-shrink:0; }
.queue-tabs button { border:0; border-radius:var(--radius-pill); background:var(--surface-control-hover); color:var(--text-secondary); font:inherit; padding:6px 10px; cursor:pointer; }
.queue-tabs .queue-tab-active { color:var(--text-accent); background:var(--surface-row-selected); }
.history-toolbar { display:flex; justify-content:space-between; align-items:center; gap:10px; color:var(--text-secondary); margin-bottom:12px; }
.history-list { max-height:60vh; overflow:auto; }
.history-entry { border-bottom:1px solid var(--border-subtle); padding:12px 0; }
.history-summary { display:flex; align-items:center; gap:8px; }
.history-expand { flex:1; min-width:0; display:flex; flex-direction:column; text-align:left; gap:4px; border:0; background:transparent; color:var(--text-primary); cursor:pointer; }
.history-expand span { color:var(--text-secondary); font-size:12px; }
.history-details { margin-top:8px; max-height:300px; overflow:auto; border-radius:var(--radius-control); background:var(--surface-card); padding:8px; }
.history-section-title { color:var(--text-secondary); padding:6px; font-weight:600; }
.history-track { padding:5px 8px; color:var(--text-primary); overflow-wrap:anywhere; }
.history-current { color:var(--text-accent); background:var(--surface-row-playing); border-radius:var(--radius-control); }

.sequence-search-panel { flex: 0 0 auto; height: 44px; overflow: hidden; }
.queue-search-enter-active, .queue-search-leave-active { transition: height 300ms ease, opacity 300ms ease, transform 300ms ease; }
.queue-search-enter-from, .queue-search-leave-to { height: 0; opacity: 0; transform: translateY(-8px); }
@media (prefers-reduced-motion: reduce) { .queue-search-enter-active, .queue-search-leave-active { transition: none; } }

.play-sequence {
    width: 100%;
    height: 100%;
    display: flex;
    flex-direction: column;
    color: var(--text-primary);
    background: transparent;

    .sequence-header {
        padding: 15px;
        width: 100%;
        height: 50px;
        flex-shrink: 0;
        display: flex;
        align-items: center;
        justify-content: space-between;

        .header-text {
            font-weight: 600;
            display: flex;
            align-items: center;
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
        height: 40px;
        flex-shrink: 0;
        display: flex;
        align-items: center;
        justify-content: space-between;

        .toolbar-left {
            font-size: 14px;
            gap: 8px;
            display: flex;
            flex-direction: row;
        }

        .toolbar-right {
            display: flex;
            align-items: center;
            cursor: pointer;
            -webkit-app-region: no-drag;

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

        .delete-icon {
            color: var(--queue-text-secondary);
        }
    }

    .sequence-toolbar {
        color: var(--queue-text-secondary);

        .toolbar-right .search-icon {
            color: var(--queue-text-secondary);

            &:hover {
                color: var(--queue-text-primary);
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
