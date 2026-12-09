<template>
  <AppModal :show="show" title="本地词图任务中心" :icon="Search" :width="900" @update:show="emit('update:show',$event)">
    <div class="task-body">
      <section v-if="!task || task.state==='completed'||task.state==='cancelled'" class="task-section">
        <strong>新建词图任务</strong>
        <n-radio-group v-model:value="scope">
          <n-space><n-radio value="all">当前列表（{{allSongs.length}}）</n-radio><n-radio value="search">搜索结果（{{searchSongs.length}}）</n-radio><n-radio value="selected" :disabled="!selectedSongs.length">多选曲目（{{selectedSongs.length}}）</n-radio></n-space>
        </n-radio-group>
        <n-space align="center"><n-checkbox v-model:checked="lyrics">歌词</n-checkbox><n-checkbox v-model:checked="cover">封面</n-checkbox><n-checkbox v-model:checked="replaceAuto">重新匹配已有自动资源</n-checkbox>
          <span>并发</span><n-select v-model:value="concurrency" :options="concurrencyOptions" style="width:90px"/>
        </n-space>
        <n-button type="primary" round :disabled="busy||snapshot?.busy||!count||(!lyrics&&!cover)" @click="start"><template #icon><Play :size="18"/></template>开始匹配 {{count}} 首</n-button>
      </section>
      <section v-if="task" class="task-section">
        <div class="task-heading"><strong>当前任务 · {{stateLabel[task.state]}}</strong><span>{{done}} / {{task.items.length}}</span></div>
        <n-progress type="line" :percentage="task.items.length?Math.round(done/task.items.length*100):0"/>
        <div class="task-counts"><span>成功 {{counts.matched}}</span><span>跳过 {{counts.skipped}}</span><span>待确认 {{counts.review}}</span><span>失败 {{counts.failed}}</span><span>待执行 {{counts.pending+counts.running}}</span></div>
        <n-space>
          <n-button v-if="task.state==='running'" round :disabled="busy" @click="control('pause')"><template #icon><Pause :size="18"/></template>暂停</n-button>
          <n-button v-if="task.state==='paused'" round :disabled="busy||snapshot?.draining||snapshot?.busy" @click="control('resume')"><template #icon><Play :size="18"/></template>继续</n-button>
          <n-button v-if="task.state==='running'||task.state==='paused'" round :disabled="busy" @click="cancel"><template #icon><Square :size="18"/></template>取消</n-button>
          <n-button v-if="counts.failed&&task.state!=='running'&&task.state!=='paused'" round :disabled="busy||snapshot?.draining||snapshot?.busy" @click="control('retry')"><template #icon><RefreshCw :size="18"/></template>重试失败项</n-button>
        </n-space>
        <span v-if="snapshot?.draining" class="secondary">正在收尾已发出的请求，检查点已保存。</span>
        <div v-if="task.items.some(i=>i.state==='review'||i.state==='failed')" class="exception-list">
          <div v-for="item in exceptions" :key="item.id" class="exception-row">
            <div class="exception-name"><strong>{{item.name}}</strong><small>{{item.singer}} · {{item.message}}</small></div>
            <n-button v-if="item.state==='review'" round size="small" :disabled="task.state==='running'||busy||snapshot?.draining||snapshot?.busy" @click="openReview(item)">人工确认</n-button>
            <span v-else class="secondary">失败</span>
          </div>
          <n-button v-if="exceptionCount>exceptionLimit" round @click="exceptionLimit+=50">查看更多</n-button>
        </div>
      </section>
      <section class="task-section">
        <div class="task-heading"><strong>匹配资源存储</strong><n-button round size="small" :disabled="busy" @click="loadStorage"><template #icon><RefreshCw :size="16"/></template>刷新统计</n-button></div>
        <div v-if="storage" class="task-counts"><span>自动歌词 {{storage.autoLyrics}}</span><span>自动封面 {{storage.autoCovers}}</span><span>手动歌词 {{storage.manualLyrics}}</span><span>手动封面 {{storage.manualCovers}}</span><span>自动资源 {{(storage.autoBytes/1024/1024).toFixed(2)}} MiB</span></div>
        <n-button round type="error" secondary :disabled="busy||snapshot?.busy||snapshot?.draining||(task?.state==='running'||task?.state==='paused')" @click="clearStorage"><template #icon><Trash2 :size="18"/></template>仅清理自动词图</n-button>
      </section>
      <section v-if="snapshot?.history.length" class="task-section">
        <strong>历史任务</strong>
        <div v-for="history in snapshot.history" :key="history.id" class="history-row"><span>{{new Date(history.createdAt).toLocaleString()}} · {{stateLabel[history.state]}}</span><span>共 {{history.total}} 首 · 成功 {{history.matched}} · 待确认 {{history.review}} · 失败 {{history.failed}}</span></div>
      </section>
    </div>
  </AppModal>
  <AppModal v-model:show="reviewShow" title="确认词图候选" :width="860" :close-disabled="reviewBusy">
    <div v-if="reviewItem" class="task-body">
      <strong>{{reviewItem.name}} · {{reviewItem.singer}}</strong>
      <div class="task-heading"><n-input v-model:value="reviewKeyword" placeholder="重新搜索候选" :disabled="reviewBusy" @keyup.enter="research"/><n-button round :loading="reviewBusy" @click="research"><template #icon><Search :size="18"/></template>重搜</n-button></div>
      <div v-if="!reviewRows.length" class="secondary">暂无候选，可修改关键词重新搜索。</div>
      <div v-for="candidate in reviewRows" :key="candidate.source+candidate.id" class="exception-row">
        <div class="exception-name"><strong>{{candidate.name}} · {{candidate.singer}}</strong><small>{{candidate.source.toUpperCase()}} · {{Math.round(candidate.durationMs/1000)}}s · 置信度 {{candidate.score}}</small></div>
        <n-button round size="small" :loading="reviewBusy&&selectedCandidate===candidate" :disabled="reviewBusy" @click="preview(candidate)">预览</n-button>
      </div>
      <section v-if="selectedCandidate&&previewData" class="task-section">
        <strong>{{selectedCandidate.name}}</strong>
        <div class="review-preview">
          <img v-if="previewData.cover" :src="previewData.cover" alt="候选封面"/>
          <div class="preview-lyric">{{previewText||'暂无歌词'}}</div>
        </div>
        <n-space><n-checkbox v-if="previewData.lyrics" v-model:checked="useLyrics">使用歌词</n-checkbox><n-checkbox v-if="previewData.cover" v-model:checked="useCover">使用封面</n-checkbox></n-space>
        <n-button round type="primary" :disabled="reviewBusy||(!useLyrics&&!useCover)" @click="confirmReview">确认使用</n-button>
      </section>
    </div>
  </AppModal>
</template>
<script setup lang="ts">
import { computed,ref,watch,onBeforeUnmount } from "vue";
import { NButton,NCheckbox,NRadioGroup,NRadio,NSpace,NSelect,NProgress,NInput } from "naive-ui";
import { Search,Play,Pause,Square,RefreshCw,Trash2 } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { lyricPreview,hasDurationMismatch } from "@/lyricMatch/lyricMatchPolicy";
import type { Song } from "@/types/song";
import type { MediaMatchAction,MediaMatchTask,MediaMatchTaskSnapshot,MediaMatchStorageStats,MediaMatchItem,MediaMatchCandidate,MediaMatchCandidatePreview } from "@/types/localMediaMatch";
const props=defineProps<{show:boolean;allSongs:Song[];searchSongs:Song[];selectedSongs:Song[]}>();
const emit=defineEmits<{"update:show":[boolean];changed:[]}>();
const snapshot=ref<MediaMatchTaskSnapshot|null>(null),storage=ref<MediaMatchStorageStats|null>(null),busy=ref(false);
const task=computed(()=>snapshot.value?.task),scope=ref<MediaMatchTask["scope"]>("all"),lyrics=ref(true),cover=ref(true),replaceAuto=ref(false),concurrency=ref(3);
const concurrencyOptions=[1,2,3].map(value=>({label:String(value),value}));
const targets=computed(()=>scope.value==="all"?props.allSongs:scope.value==="search"?props.searchSongs:props.selectedSongs),count=computed(()=>targets.value.filter(s=>s.source==="local").length);
const stateLabel={running:"进行中",paused:"已暂停",cancelled:"已取消",completed:"已完成"};
const counts=computed(()=>{const out={pending:0,running:0,matched:0,skipped:0,review:0,failed:0,cancelled:0};for(const item of task.value?.items||[])out[item.state]++;return out;});
const done=computed(()=>task.value?task.value.items.length-counts.value.pending-counts.value.running:0);
const exceptionLimit=ref(50),exceptionCount=computed(()=>counts.value.review+counts.value.failed),exceptions=computed(()=>(task.value?.items||[]).filter(i=>i.state==="review"||i.state==="failed").slice(0,exceptionLimit.value));
let poll:ReturnType<typeof setInterval>|undefined,revision=0,polling=false,lastDone="";
function report(error:unknown){window.$message.error(error instanceof Error?error.message:"词图操作失败");}
async function load(){
  if(polling||!props.show||busy.value||reviewBusy.value)return;
  const rev=revision;polling=true;
  try{const result=await window.electronAPI.getMediaMatchTask();if(rev!==revision)return;
    snapshot.value=result;const next=result.task?result.task.id+":"+result.task.state+":"+result.task.items.filter(i=>i.state==="matched").length:"";
    if(lastDone&&lastDone!==next&&result.task?.state!=="running"){emit("changed");void loadStorage();}
    lastDone=next;
  }catch(error){if(rev===revision&&!snapshot.value)report(error);}finally{polling=false;}
}
async function loadStorage(){try{storage.value=await window.electronAPI.getMediaMatchStorage();}catch(error){report(error);}}
async function start(){
  busy.value=true;try{snapshot.value=await window.electronAPI.startMediaMatchTask({ids:targets.value.filter(s=>s.source==="local").map(s=>s.id),scope:scope.value,concurrency:concurrency.value,lyrics:lyrics.value,cover:cover.value,replaceAuto:replaceAuto.value});}
  catch(error){report(error);}finally{busy.value=false;void load();}
}
async function control(action:MediaMatchAction){
  if(!task.value)return;busy.value=true;try{snapshot.value=await window.electronAPI.controlMediaMatchTask(task.value.id,action);}catch(error){report(error);}finally{busy.value=false;void load();}
}
function cancel(){window.$dialog.warning({title:"取消词图任务？",content:"已保存的资源将保留，尚未执行的歌曲停止匹配。",positiveText:"取消任务",negativeText:"继续",onPositiveClick:()=>control("cancel")});}
function clearStorage(){window.$dialog.warning({title:"清理自动词图？",content:"仅删除自动匹配的本机歌词和封面；手动资源、音频标签及侧车文件不会修改。",positiveText:"确认清理",negativeText:"取消",onPositiveClick:async()=>{busy.value=true;try{storage.value=await window.electronAPI.clearMediaMatchStorage();emit("changed");}catch(error){report(error);return false;}finally{busy.value=false;}}});}
const reviewShow=ref(false),reviewBusy=ref(false),reviewItem=ref<MediaMatchItem|null>(null),reviewKeyword=ref(""),reviewRows=ref<MediaMatchCandidate[]>([]),selectedCandidate=ref<MediaMatchCandidate|null>(null),previewData=ref<MediaMatchCandidatePreview|null>(null),useLyrics=ref(false),useCover=ref(false);
const previewText=computed(()=>previewData.value?.lyrics?lyricPreview(previewData.value.lyrics)?.text||"":"");
function openReview(item:MediaMatchItem){reviewItem.value=item;reviewKeyword.value=item.name+" "+item.singer;reviewRows.value=item.candidates||[];selectedCandidate.value=null;previewData.value=null;reviewShow.value=true;}
async function research(){if(!task.value||!reviewItem.value||!reviewKeyword.value.trim()||reviewBusy.value)return;reviewBusy.value=true;try{reviewRows.value=await window.electronAPI.searchMediaMatchReview(task.value.id,reviewItem.value.id,reviewKeyword.value.trim());selectedCandidate.value=null;previewData.value=null;}catch(error){report(error);}finally{reviewBusy.value=false;}}
function request(candidate:MediaMatchCandidate){if(!task.value||!reviewItem.value)throw new Error("任务已变化");return {taskId:task.value.id,itemId:reviewItem.value.id,source:candidate.source,candidateId:candidate.id};}
async function preview(candidate:MediaMatchCandidate){if(reviewBusy.value)return;reviewBusy.value=true;selectedCandidate.value=candidate;previewData.value=null;try{previewData.value=await window.electronAPI.previewMediaMatchCandidate(request(candidate));useLyrics.value=Boolean(previewData.value.lyrics);useCover.value=Boolean(previewData.value.cover);}catch(error){report(error);}finally{reviewBusy.value=false;}}
function confirmReview(){
 const candidate=selectedCandidate.value,item=reviewItem.value;if(!candidate||!item||!previewData.value)return;
 const input={...request(candidate),lyrics:useLyrics.value,cover:useCover.value};
 window.$dialog.warning({title:"确认使用该词图？",content:"将候选「"+candidate.name+"」应用于「"+item.name+"」。"+(hasDurationMismatch(item.durationMs,candidate.durationMs)?"\n歌曲版本可能不同，时间轴可能不一致。":""),positiveText:"确认使用",negativeText:"取消",onPositiveClick:async()=>{
   reviewBusy.value=true;try{snapshot.value=await window.electronAPI.confirmMediaMatchCandidate(input);reviewShow.value=false;emit("changed");void loadStorage();}catch(error){report(error);return false;}finally{reviewBusy.value=false;}
 }});
}
watch(()=>props.show,show=>{revision++;if(poll)clearInterval(poll);poll=undefined;if(show){scope.value=props.selectedSongs.length?"selected":"all";void load();void loadStorage();poll=setInterval(()=>void load(),1000);}else{reviewShow.value=false;snapshot.value=null;lastDone="";}},{immediate:true});
onBeforeUnmount(()=>{revision++;if(poll)clearInterval(poll);});
</script>
<style scoped>
.task-body{display:flex;flex-direction:column;gap:14px;max-height:69vh;overflow:auto;color:var(--text-primary)}.task-section{display:flex;flex-direction:column;gap:12px;padding:14px;background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:var(--radius-control)}.task-heading,.exception-row,.history-row{display:flex;align-items:center;justify-content:space-between;gap:12px}.task-counts{display:flex;flex-wrap:wrap;gap:12px;color:var(--text-secondary);font-size:13px}.secondary,.exception-name small,.history-row{color:var(--text-secondary);font-size:12px}.exception-list{max-height:260px;overflow:auto;display:flex;flex-direction:column;gap:8px}.exception-row{padding:8px;border-bottom:1px solid var(--border-subtle)}.exception-name{display:flex;flex-direction:column;gap:5px;min-width:0;overflow-wrap:anywhere}.exception-name strong{font-size:14px}.review-preview{display:flex;gap:14px;min-height:0}.review-preview img{width:120px;height:120px;object-fit:contain;border-radius:var(--radius-control)}.preview-lyric{flex:1;max-height:220px;overflow:auto;white-space:pre-wrap;line-height:1.6;color:var(--text-secondary)}
</style>
