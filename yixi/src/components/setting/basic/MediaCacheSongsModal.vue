<template>
  <AppModal :show="show" @update:show="emit('update:show',$event)" title="本地播放缓存" :width="820">
    <div class="cache-toolbar">
      <n-input v-model:value="keyword" clearable placeholder="搜索歌曲、歌手、专辑、音源或 ID" @keyup.enter="search"/>
      <n-button :loading="busy" @click="search">查询</n-button>
      <n-button :disabled="busy" @click="load">刷新</n-button>
    </div>
    <p class="cache-summary">共 {{total}} 条缓存记录 · 完整缓存可直接复用，部分缓存仍可能需要联网</p>
    <div v-if="error" role="alert">{{error}}</div>
    <div class="cache-list">
      <div v-for="row in rows" :key="row.cacheKey" class="cache-row">
        <div class="song-info"><strong>{{row.name||row.songId}}</strong><small>{{[row.singer,row.album].filter(Boolean).join(' · ')||'暂无歌曲元数据'}}</small><small>ID：{{row.songId}} · 缓存键 {{row.cacheKey.slice(0,16)}}</small></div>
        <div class="cache-meta"><n-tag size="small">{{getSourceTagLabel(row.source)||row.source.toUpperCase()}}</n-tag><n-tag size="small">{{row.qualityKey}}</n-tag><n-tag size="small" :type="row.status==='ready'?'success':'warning'">{{row.status==='ready'?'完整':'部分'}}</n-tag>
          <small>{{formatStorageBytes(row.cachedBytes)}} / {{formatStorageBytes(row.totalBytes)}} · 命中 {{row.hitCount}} 次</small>
          <small>最近访问 {{new Date(row.lastAccessedAt).toLocaleString()}}</small>
        </div>
      </div>
      <p v-if="!busy&&!rows.length&&!error">没有符合条件的缓存记录。</p>
    </div>
    <n-pagination v-if="total>20" :page="page" :page-size="20" :item-count="total" @update:page="changePage"/>
    <template #footer><n-button @click="emit('update:show',false)">关闭</n-button></template>
  </AppModal>
</template>
<script setup lang="ts">
import {ref,watch} from "vue";
import {NButton,NInput,NTag,NPagination} from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import {formatStorageBytes} from "@/settings/storageMath";
import {getSourceTagLabel} from "@/musicQuality/musicSourceRuntime";
import electronAPI from "@/utils/electron";
const props=defineProps<{show:boolean}>();
const emit=defineEmits<{(e:"update:show",v:boolean):void}>();
type Result=Awaited<ReturnType<typeof window.electronAPI.listMediaCacheSongs>>;
const rows=ref<Result["list"]>([]),keyword=ref(""),activeKeyword=ref(""),total=ref(0),page=ref(1),busy=ref(false),error=ref("");
let generation=0;
async function load(){const g=++generation;busy.value=true;error.value="";try{const result=await electronAPI.listMediaCacheSongs(activeKeyword.value,(page.value-1)*20,20);if(g===generation){rows.value=result.list;total.value=result.total;}}catch{if(g===generation)error.value="读取缓存列表失败";}finally{if(g===generation)busy.value=false;}}
function search(){page.value=1;activeKeyword.value=keyword.value;void load();}
function changePage(p:number){page.value=p;void load();}
watch(()=>props.show,v=>{if(v)search();else{generation++;busy.value=false;}});
</script>
<style scoped>
.cache-toolbar{display:flex;gap:8px}.cache-summary{font-size:12px;color:var(--text-secondary);margin:12px 0}.cache-list{max-height:50vh;overflow:auto;margin-bottom:12px}.cache-row{display:flex;flex-wrap:wrap;gap:12px;justify-content:space-between;padding:12px 4px;border-bottom:1px solid var(--surface-input)}.song-info{display:flex;flex-direction:column;gap:5px;min-width:0;flex:1;overflow-wrap:anywhere}.cache-meta{display:flex;flex-wrap:wrap;align-content:flex-start;gap:6px;max-width:100%}.cache-meta small{flex-basis:100%;text-align:right}small{color:var(--text-secondary)}
</style>
