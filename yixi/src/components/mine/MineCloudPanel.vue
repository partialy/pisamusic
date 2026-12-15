<template>
  <div class="mine-cloud-panel">
    <div class="toolbar">
      <n-button round :type="source==='kg'?'primary':'default'" :disabled="!accounts.kg.loggedIn||cloudAction" @click="source='kg'">酷狗云盘</n-button>
      <n-button round :type="source==='wy'?'primary':'default'" :disabled="!accounts.wy.loggedIn||cloudAction" @click="source='wy'">网易云盘</n-button>
      <n-button round :loading="loading" :disabled="cloudAction" @click="load(1)"><template #icon><RefreshCw :size="18"/></template>刷新</n-button>
      <n-button round :disabled="!filtered.length||listenTogether.enabled" @click="commands.playAll(filtered)"><template #icon><Play :size="18"/></template>播放本页</n-button>
      <n-button round :disabled="!filtered.length||cloudAction" @click="toggleBatch"><template #icon><SquarePen :size="18"/></template>{{batchMode?'退出多选':'多选'}}</n-button>
      <n-button v-if="uploadEnabled" round :loading="uploading" :disabled="cloudAction" @click="openUploadQueue"><template #icon><Upload :size="18"/></template>上传队列</n-button>
      <n-select v-model:value="sort" :options="sortOptions" size="small" class="cloud-sort" placeholder="本页排序" />
      <ExpandableSearchInput v-model:value="searchKey" placeholder="搜索本页云盘歌曲"/>
    </div>
    <div v-if="pageData" class="capacity">
      <div class="capacity-info"><span>共 {{pageData.total}} 首</span><span>{{size(pageData.usedBytes)}} / {{pageData.maxBytes?size(pageData.maxBytes):"未知容量"}}</span></div>
      <n-progress v-if="pageData.maxBytes" type="line" :percentage="Math.min(100,Math.round(pageData.usedBytes/pageData.maxBytes*100))"/>
    </div>
    <div v-if="listenTogether.enabled" class="secondary">个人云盘歌曲仅可本机播放，一起听期间暂不可播放。</div>
    <div v-if="batchMode" class="toolbar batch-toolbar">
      <span class="secondary">已选 {{selected.size}} 首</span>
      <n-button round size="small" :disabled="cloudAction" @click="selectAll"><template #icon><CheckCheck :size="16"/></template>全选</n-button>
      <n-button round size="small" :disabled="cloudAction" @click="invert"><template #icon><FlipHorizontal2 :size="16"/></template>反选</n-button>
      <n-button round type="error" secondary size="small" :disabled="!selected.size||cloudAction" @click="removeCloud(selectedSongs)"><template #icon><Trash2 :size="16"/></template>批量删除</n-button>
    </div>
    <div class="panel-content" @wheel.passive="emit('wheel',$event)">
      <SongList v-if="loading||filtered.length" :songs="filtered" :loading="loading" show-header show-footer removable private-cloud-actions
        :selectable="batchMode" :selected-keys="selected" @toggle-select="toggleSelected" @select-all="toggleAll"
        @remove-song="removeCloud([$event])" @personal-cloud-download="saveCloud($event)"
        @scroll="emit('scroll',$event)" @scroll-to-top="emit('scrollToTop',$event)" />
      <n-empty v-else class="empty-state" :description="error||'暂无云盘歌曲'"/>
    </div>
    <div class="toolbar pager">
      <n-button round :disabled="loading||cloudAction||page<=1" @click="load(page-1)">上一页</n-button>
      <span class="secondary">第 {{page}} 页</span>
      <n-button round :disabled="loading||cloudAction||!pageData?.hasMore" @click="load(page+1)">下一页</n-button>
    </div>
    <AppModal v-model:show="uploadQueueShow" title="个人云盘上传队列" :icon="Upload" :width="680">
      <div class="upload-body">
        <div class="toolbar">
          <n-button type="primary" round :loading="uploading" :disabled="uploadQueue?.state==='running'||uploadQueue?.state==='paused'||uploadQueue?.draining" @click="upload"><template #icon><Upload :size="18"/></template>选择文件上传</n-button>
          <n-button v-if="uploadQueue?.state==='running'" round @click="controlUpload('pause')"><template #icon><Pause :size="18"/></template>暂停后续</n-button>
          <n-button v-if="uploadQueue?.state==='paused'" round :disabled="uploadQueue.draining" @click="controlUpload('resume')"><template #icon><Play :size="18"/></template>继续</n-button>
          <n-button v-if="uploadQueue?.state==='running'||uploadQueue?.state==='paused'" round @click="cancelUpload"><template #icon><Square :size="18"/></template>取消后续</n-button>
          <n-button v-if="uploadQueue&&uploadCounts.failed&&uploadQueue.state!=='running'&&uploadQueue.state!=='paused'" round :disabled="uploadQueue.draining" @click="controlUpload('retry')"><template #icon><RefreshCw :size="18"/></template>重试失败</n-button>
        </div>
        <template v-if="uploadQueue">
          <div class="capacity-info"><strong>{{uploadState[uploadQueue.state]}}</strong><span class="secondary">{{uploadDone}} / {{uploadQueue.items.length}}</span></div>
          <n-progress type="line" :percentage="uploadQueue.items.length?Math.round(uploadDone/uploadQueue.items.length*100):0"/>
          <p class="secondary">成功 {{uploadCounts.uploaded}} · 失败 {{uploadCounts.failed}} · 待上传 {{uploadCounts.pending}} · 已取消 {{uploadCounts.cancelled}}</p>
          <span v-if="uploadQueue.draining" class="secondary">正在完成已发出的文件上传。</span>
          <div class="upload-list"><div v-for="item in uploadQueue.items" :key="item.id" class="upload-row">
            <div class="upload-name"><strong>{{item.name}}</strong><small>{{size(item.size)}}{{item.message?' · '+item.message:''}}</small></div>
            <n-tag size="small" :type="item.state==='failed'?'error':item.state==='uploaded'?'success':'default'">{{itemState[item.state]}}</n-tag>
          </div></div>
        </template>
        <n-empty v-else description="暂无上传任务"/>
      </div>
    </AppModal>
  </div>
</template>
<script setup lang="ts">
import { computed,ref,watch,onMounted,onBeforeUnmount } from "vue";
import { NButton,NEmpty,NProgress,NSelect,NTag } from "naive-ui";
import { RefreshCw,Play,SquarePen,Upload,CheckCheck,FlipHorizontal2,Trash2,Pause,Square } from "lucide-vue-next";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { useListenTogetherStore } from "@/store/listenTogether";
import { useCookieAccountStatus } from "@/composables/useCookieAccountStatus";
import { onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import ExpandableSearchInput from "@/components/common/ExpandableSearchInput.vue";
import SongList from "@/components/list/SongList.vue";
import AppModal from "@/components/common/AppModal.vue";
import type { Song } from "@/types/song";
import type { PersonalCloudSource,PersonalCloudPage,PersonalCloudUploadQueue,PersonalCloudUploadAction } from "@/types/personalCloud";
const emit=defineEmits<{scroll:[event:Event];scrollToTop:[event:Event];wheel:[event:WheelEvent];expandHeader:[]}>();
const {accounts}=useCookieAccountStatus(),listenTogether=useListenTogetherStore();
const source=ref<PersonalCloudSource>(accounts.kg.loggedIn?"kg":"wy"),page=ref(1),pageData=ref<PersonalCloudPage|null>(null),loading=ref(false),error=ref(""),searchKey=ref(""),uploadEnabled=ref(false),uploading=ref(false);
const commands=usePlaybackCommands();let revision=0,identityGeneration=0;
const cloudAction=ref(false),batchMode=ref(false),selected=ref(new Set<string>()),sort=ref("default");
const sortOptions=[{label:"本页默认顺序",value:"default"},{label:"歌名升序",value:"name"},{label:"歌手升序",value:"singer"},{label:"专辑升序",value:"album"},{label:"时长升序",value:"duration"},{label:"时长降序",value:"duration-desc"}];
const key=(song:Song)=>song.source+":"+song.id;
const filtered=computed(()=>{
 const query=searchKey.value.trim().toLowerCase(),songs=(pageData.value?.songs??[]).filter(s=>[s.name,s.singer,s.album].join(" ").toLowerCase().includes(query));
 if(sort.value==="default")return songs;
 const field=sort.value;
 return songs.sort((a,b)=>field==="duration"?a.duration-b.duration:field==="duration-desc"?b.duration-a.duration:String(a[field as "name"|"singer"|"album"]).localeCompare(String(b[field as "name"|"singer"|"album"]),"zh-CN"));
});
const selectedSongs=computed(()=>filtered.value.filter(s=>selected.value.has(key(s))));
function toggleBatch(){batchMode.value=!batchMode.value;selected.value=new Set();}
function toggleSelected(song:Song){if(cloudAction.value||!batchMode.value)return;const next=new Set(selected.value);if(next.has(key(song)))next.delete(key(song));else next.add(key(song));selected.value=next;}
function selectAll(){selected.value=new Set(filtered.value.map(key));}
function toggleAll(){if(selectedSongs.value.length===filtered.value.length)selected.value=new Set();else selectAll();}
function invert(){selected.value=new Set(filtered.value.filter(s=>!selected.value.has(key(s))).map(key));}
function report(e:unknown){window.$message.error(e instanceof Error?e.message:"云盘操作失败");}
async function saveCloud(song:Song){
 if(cloudAction.value||song.source!==source.value)return;
 const gen=identityGeneration,target=source.value;cloudAction.value=true;
 try{if(await window.electronAPI.downloadPersonalCloud(target,song.id)&&gen===identityGeneration)window.$message.success("云盘文件下载完成");}catch(e){if(gen===identityGeneration)report(e);}finally{cloudAction.value=false;}
}
async function removeCloud(songs:Song[]){
 if(cloudAction.value||!songs.length||songs.some(s=>s.source!==source.value))return;
 const gen=identityGeneration,target=source.value;cloudAction.value=true;
 try{const result=await window.electronAPI.deletePersonalCloudMany(target,songs.map(s=>s.id));if(gen!==identityGeneration||result.cancelled)return;
  window.$message.info("删除成功 "+result.deleted+" 首，失败 "+result.failed+" 首，未执行 "+result.notExecuted+" 首");selected.value=new Set();await load(page.value);
 }catch(e){if(gen===identityGeneration)report(e);}finally{cloudAction.value=false;}
}
const size=(bytes:number)=>bytes>=1024**3?(bytes/1024**3).toFixed(2)+" GB":(bytes/1024**2).toFixed(1)+" MB";
async function load(p:number){
 const version=++revision,target=source.value;pageData.value=null;page.value=p;error.value="";loading.value=true;selected.value=new Set();
 try{const result=await window.electronAPI.listPersonalCloud(target,p);if(version===revision){if(!result.songs.length&&p>1){await load(result.total>0?p-1:1);return;}pageData.value=result;}}
 catch(e){if(version===revision)error.value=e instanceof Error?e.message:"加载失败";}finally{if(version===revision)loading.value=false;}
}
const uploadQueueShow=ref(false),uploadQueue=ref<PersonalCloudUploadQueue|null>(null);
const uploadCounts=computed(()=>{const result={pending:0,uploading:0,uploaded:0,failed:0,cancelled:0};for(const item of uploadQueue.value?.items||[])result[item.state]++;return result;});
const uploadDone=computed(()=>uploadCounts.value.uploaded+uploadCounts.value.failed+uploadCounts.value.cancelled);
const uploadState={running:"上传中",paused:"已暂停",completed:"已完成",cancelled:"已取消"},itemState={pending:"等待上传",uploading:"上传中",uploaded:"已上传",failed:"失败",cancelled:"已取消"};
let uploadPolling=false,uploadTimer:ReturnType<typeof setInterval>|undefined,uploadRevision=0;
const isUploadActive=(queue:PersonalCloudUploadQueue|null|undefined)=>Boolean(queue&&(queue.state==="running"||queue.draining));
function stopUploadPolling(){if(uploadTimer){clearInterval(uploadTimer);uploadTimer=undefined;}}
function syncUploadPolling(){
 if(disposed||!uploadEnabled.value||!isUploadActive(uploadQueue.value)){stopUploadPolling();return;}
 if(!uploadTimer)uploadTimer=setInterval(()=>void loadUploadQueue(),1000);
}
async function loadUploadQueue(){
 if(!uploadEnabled.value||uploadPolling||uploading.value)return;
 const gen=identityGeneration,target=source.value,rev=++uploadRevision;uploadPolling=true;
 try{
  const previous=uploadQueue.value,result=await window.electronAPI.getPersonalCloudUploadQueue(target);
  if(gen!==identityGeneration||rev!==uploadRevision)return;
  uploadQueue.value=result;
  syncUploadPolling();
  if(result&&previous?.id===result.id&&result.state!=="running"&&!result.draining&&result.items.some(i=>i.state==="uploaded")&&(previous.state==="running"||previous.draining||result.items.filter(i=>i.state==="uploaded").length>previous.items.filter(i=>i.state==="uploaded").length))void load(1);
 }catch{}finally{uploadPolling=false;}
}
function openUploadQueue(){uploadQueueShow.value=true;void loadUploadQueue();}
async function upload(){
 if(uploading.value)return;
 const gen=identityGeneration,target=source.value;uploading.value=true;uploadRevision++;
 try{const result=await window.electronAPI.uploadPersonalCloud(target);if(gen===identityGeneration&&result){uploadQueue.value=result;syncUploadPolling();}}catch(e){if(gen===identityGeneration)report(e);}finally{uploading.value=false;}
}
async function controlUpload(action:PersonalCloudUploadAction){
 if(!uploadQueue.value||uploading.value)return;const gen=identityGeneration,target=source.value;uploading.value=true;uploadRevision++;
 try{const result=await window.electronAPI.controlPersonalCloudUpload(target,uploadQueue.value.id,action);if(gen===identityGeneration){uploadQueue.value=result;syncUploadPolling();}}catch(e){if(gen===identityGeneration)report(e);}finally{uploading.value=false;}
}
function cancelUpload(){window.$dialog.warning({title:"取消后续上传？",content:"正在上传的文件会完成，未开始的文件将取消。",positiveText:"确认取消",negativeText:"继续",onPositiveClick:()=>controlUpload("cancel")});}
function resetSource(){identityGeneration++;uploadRevision++;stopUploadPolling();batchMode.value=false;uploadQueueShow.value=false;uploadQueue.value=null;void load(1);void loadUploadQueue();}
watch([()=>source.value,()=>accounts.kg.userId,()=>accounts.wy.userId,()=>accounts.kg.loggedIn,()=>accounts.wy.loggedIn],()=>{
 if(!accounts[source.value].loggedIn){
  const available=accounts.kg.loggedIn?"kg":accounts.wy.loggedIn?"wy":null;
  if(available){source.value=available;return;}
 }
 resetSource();
});
watch(searchKey,()=>{selected.value=new Set();emit("expandHeader");});
const stop=onLibraryIdentityChanged(resetSource);
let disposed=false;
onMounted(()=>{void load(1);void window.electronAPI.personalCloudUploadEnabled().then(v=>{if(disposed)return;uploadEnabled.value=v;if(v)void loadUploadQueue();}).catch(()=>{if(!disposed)uploadEnabled.value=false;});});
onBeforeUnmount(()=>{disposed=true;revision++;identityGeneration++;uploadRevision++;stopUploadPolling();stop();});
</script>
<style scoped>
.mine-cloud-panel{display:flex;flex-direction:column;height:100%;gap:14px;min-height:0}.toolbar{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.capacity{display:flex;flex-direction:column;gap:8px;background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:var(--radius-control);padding:12px}.capacity-info{display:flex;align-items:center;justify-content:space-between;gap:12px;color:var(--text-primary)}.panel-content{flex:1;min-height:0;overflow:hidden}.cloud-sort{width:150px}.secondary{color:var(--text-secondary);font-size:13px}.pager{justify-content:center}.empty-state{padding:48px 0}.upload-body{display:flex;flex-direction:column;gap:12px;max-height:65vh;overflow:auto}.upload-list{display:flex;flex-direction:column;gap:6px;overflow:auto;max-height:45vh}.upload-row{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:10px;background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:var(--radius-control)}.upload-name{display:flex;flex-direction:column;gap:4px;min-width:0;overflow-wrap:anywhere;color:var(--text-primary)}.upload-name small{color:var(--text-secondary)}
</style>
