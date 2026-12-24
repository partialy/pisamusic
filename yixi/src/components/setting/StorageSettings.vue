<template>
  <SettingSection title="分项存储统计" description="下列合计含磁盘及部分内存占用，分项为估算时会标注；清理不会删除已下载歌曲或账号数据。">
    <template #actions>
      <div class="storage-actions">
        <n-popconfirm @positive-click="clearAllCaches">
          <template #trigger>
            <n-button secondary type="warning" :disabled="busy || !snapshot || !hasCacheBytes">一键清理</n-button>
          </template>
          将清理播放媒体、请求、图片与封面、歌词与词图缓存；诊断日志、已下载歌曲和账号数据将保留。
        </n-popconfirm>
        <n-button :loading="busy" @click="load">刷新</n-button>
      </div>
    </template>
    <p v-if="error" role="alert">{{error}}</p>
    <template v-if="snapshot">
      <h3>合计约 {{formatStorageBytes(chart.total)}}</h3>
      <div class="storage-track" role="img" :aria-label="'存储合计约 '+formatStorageBytes(chart.total)">
        <div v-for="(item,i) in snapshot.items" :key="item.id" class="storage-segment" :style="{flexBasis:chart.percentages[i]+'%',opacity:1-i*.12}" :title="labels[item.id]+' '+formatStorageBytes(item.bytes)" />
      </div>
      <SettingRow v-for="(item,i) in snapshot.items" :key="item.id" :title="labels[item.id]+' · '+formatStorageBytes(item.bytes)" :description="item.description+(item.estimated?'（估算）':'')+' · '+(chart.percentages[i]??0).toFixed(1)+'%'">
        <n-button v-if="item.id==='media'" secondary @click="showCache=true">查看缓存歌曲</n-button>
        <n-popconfirm v-if="item.clearable" @positive-click="clear(item.id)">
          <template #trigger><n-button secondary :disabled="busy">清理</n-button></template>
          确定清理{{labels[item.id]}}？已下载歌曲和账号数据将保留。
        </n-popconfirm>
        <span v-else>受保护</span>
      </SettingRow>
    </template>
    <MediaCacheSongsModal v-model:show="showCache"/>
  </SettingSection>
</template>
<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref} from "vue";
import {NButton,NPopconfirm,useMessage} from "naive-ui";
import SettingSection from "./SettingSection.vue";
import SettingRow from "./SettingRow.vue";
import MediaCacheSongsModal from "./basic/MediaCacheSongsModal.vue";
const showCache=ref(false);
import {formatStorageBytes,storagePercentages} from "@/settings/storageMath";
import type {StorageCategory,StorageSnapshot} from "@/settings/dataManagementTypes";
import electronAPI from "@/utils/electron";
const api=electronAPI,message=useMessage(),snapshot=ref<StorageSnapshot|null>(null),busy=ref(false),error=ref("");
const labels:Record<StorageCategory,string>={media:"播放媒体缓存",request:"请求缓存",image:"图片与封面缓存",lyric:"歌词与词图缓存",logs:"诊断日志库",database:"本地数据库"};
const CACHE_CATEGORIES:ReadonlySet<StorageCategory>=new Set(["media","request","image","lyric"]);
const chart=computed(()=>storagePercentages(snapshot.value?.items.map(item=>item.bytes)??[]));
const hasCacheBytes=computed(()=>(snapshot.value?.items??[]).some(item=>CACHE_CATEGORIES.has(item.id)&&item.bytes>0));
let generation=0,stop:(()=>void)|undefined;
async function load(){const g=++generation;busy.value=true;error.value="";try{const next=await api.getStorageBreakdown();if(g===generation)snapshot.value=next;}catch{if(g===generation)error.value="读取存储统计失败，请刷新重试。";}finally{if(g===generation)busy.value=false;}}
async function clear(id:StorageCategory){if(busy.value||!snapshot.value)return;const g=++generation;busy.value=true;error.value="";try{const next=await api.clearStorageCategory(id,snapshot.value.identityRevision);if(g===generation){snapshot.value=next;message.success("清理完成");}}catch{if(g===generation){error.value="清理失败，请确认当前没有活动词图任务后重试。";}}finally{if(g===generation)busy.value=false;}}
async function clearAllCaches(){if(busy.value||!snapshot.value)return;const g=++generation;busy.value=true;error.value="";try{const next=await api.clearAllStorageCaches(snapshot.value.identityRevision);if(g===generation){snapshot.value=next;message.success("已一键清理缓存");}}catch{if(g===generation){error.value="一键清理失败，请确认当前没有活动词图任务后重试。";}}finally{if(g===generation)busy.value=false;}}
onMounted(()=>{stop=api.onAccountIdentityChanged(()=>{snapshot.value=null;void load();});void load();});
onUnmounted(()=>{++generation;stop?.();});
</script>
<style scoped>
.storage-actions{display:flex;align-items:center;gap:8px;}
.storage-track{display:flex;overflow:hidden;height:18px;border-radius:var(--radius-control);background:var(--surface-input);margin:12px 0 18px;}
.storage-segment{flex-shrink:0;background:var(--text-accent);box-shadow:inset -1px 0 var(--surface-card);}
h3{color:var(--text-primary);margin:0;}p{color:var(--text-secondary);}
</style>
