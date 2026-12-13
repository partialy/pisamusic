<template>
  <AppModal :show="show" title="匹配歌词" :width="1020" :close-disabled="saving" @update:show="emit('update:show',$event)" @after-leave="clearClosed">
    <template #header>
      <div class="match-header">
        <span class="app-modal-title"><Search :size="20"/> 匹配歌词</span>
        <n-input v-model:value="keyword" placeholder="输入歌名搜索歌词" clearable :disabled="saving" @keyup.enter="searchAll"/>
        <n-button round :disabled="saving||!keyword.trim()" @click="searchAll"><template #icon><Search :size="18"/></template>搜索</n-button>
      </div>
    </template>
    <div class="match-body">
      <div v-if="!groups.length" class="group-status">{{ runtime.localMode ? '联网后可匹配歌词' : '暂无可用歌词音源' }}</div>
      <section v-for="group in groups" :key="group.source" class="match-group">
        <div class="group-header">
          <strong>音源：{{ getSourceTagLabel(group.source,group.source==='kw') }}</strong>
          <n-button text :disabled="saving" title="重试此音源" @click="searchGroup(group)"><RefreshCw :size="18"/></n-button>
        </div>
        <div v-if="group.status!=='ready'" class="group-status">{{ group.status==='loading'?'正在搜索…':group.status==='empty'?'未找到歌曲':'搜索失败，点击右侧重试' }}</div>
        <div v-else class="match-grid">
          <article v-for="card in group.cards" :key="card.song.id" class="match-card">
            <strong class="ellipsis" :title="card.song.name">{{card.song.name}}</strong>
            <div class="ellipsis secondary" :title="card.song.singer">{{card.song.singer||'未知歌手'}} · {{durationText(card.song.durationMs||card.song.duration)}}</div>
            <div class="secondary">{{card.preview?card.preview.format+(card.preview.format==='LRC'?' · 逐行':' · 逐字')+(card.preview.translation?' · 译':'')+(card.preview.romanization?' · 音译':''):'歌词预览'}}</div>
            <div class="preview" @wheel.stop>{{card.preview?.text||(card.status==='loading'?'正在加载歌词…':card.status==='empty'?'暂无歌词':'歌词获取失败')}}</div>
            <n-button v-if="card.status==='ready'" round size="small" type="primary" :disabled="saving" @click="confirmCard(group,card)">点击使用</n-button>
            <n-button v-else-if="card.status==='error'" round size="small" :disabled="saving" @click="loadCard(group,card)">点击重试</n-button>
          </article>
        </div>
      </section>
    </div>
    <template v-if="canRestoreOriginal" #footer>
      <n-button round :disabled="saving" @click="restoreOriginal">恢复原歌词</n-button>
    </template>
  </AppModal>
</template>
<script setup lang="ts">
import { ref,watch,onBeforeUnmount,reactive } from "vue";
import { NButton,NInput } from "naive-ui";
import { Search,RefreshCw } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";
import { resolveLyricMatchSources,lyricPreview,hasDurationMismatch,makeLimiter } from "@/lyricMatch/lyricMatchPolicy";
import { convertor } from "@/utils/convertor";
import { searchMusic } from "@/utils/api/musicAPI";
import { captureLibraryRevision,isCurrentLibraryRevision } from "@/utils/libraryIdentity";
import type { LocalLyricPayload,LocalLyricSource } from "@/types/localLyricMatch";
import type { Song } from "@/types/song";
type Card={song:Song;status:"loading"|"ready"|"empty"|"error";revision:number;lyrics?:LocalLyricPayload;preview?:NonNullable<ReturnType<typeof lyricPreview>>};
type Group={source:LocalLyricSource;status:"loading"|"ready"|"empty"|"error";revision:number;cards:Card[]};
const props=defineProps<{show:boolean;target:Song|null;canRestoreOriginal?:boolean}>();
const emit=defineEmits<{"update:show":[boolean];saved:[Song]}>();
const runtime=useRuntimeConfigStore(),keyword=ref(""),groups=ref<Group[]>([]),saving=ref(false);
const searchLimit=makeLimiter(3),lyricLimit=makeLimiter(6);
let generation=0;
function durationText(ms:number){if(!(ms>0))return "--:--";const sec=Math.floor(ms/1000);return Math.floor(sec/60)+":"+String(sec%60).padStart(2,"0");}
function current(g:number,group:Group,revision:number){return props.show&&g===generation&&group.revision===revision;}
function mapSongs(source:LocalLyricSource,response:any):Song[]{
  let songs:Song[]=[];
  if(response?.route==="music-service")songs=(Array.isArray(response.items)?response.items:[]).map((item:any)=>({
    id:String(item.id||""),urlParam:String(item.urlParam||item.id||""),source,name:String(item.name||""),singer:String(item.singer||""),
    album:String(item.album||""),cover:String(item.cover||""),duration:Number(item.durationMs||item.duration||0),musicServiceExtra:item.musicServiceExtra,
  }));
  else if(source==="kg")songs=(response?.data?.lists||response?.data?.songs||[]).map(convertor.KG.convertKGSearchSong);
  else if(source==="wy")songs=(response?.result?.songs||[]).map(convertor.WY.convertCloudSearchSong);
  return [...new Map(songs.filter(song=>song.id&&song.name).map(song=>[song.id,song])).values()].slice(0,3);
}
async function searchGroup(group:Group){
  const g=generation,rev=++group.revision,key=keyword.value.trim();
  if(!key||saving.value)return;
  group.status="loading";group.cards=[];
  try{
    const res=await searchLimit(()=>searchMusic({source:group.source,keywords:key,page:1,pageSize:3,preview:true,...(group.source==="kw"?{searchRoute:"music-service" as const}:{})}),()=>current(g,group,rev));
    if(!current(g,group,rev))return;
    group.cards=mapSongs(group.source,res).map(song=>reactive({song,status:"loading" as const,revision:0}));
    group.status=group.cards.length?"ready":"empty";
    for(const card of group.cards)void loadCard(group,card);
  }catch{if(current(g,group,rev))group.status="error";}
}
async function loadCard(group:Group,card:Card){
  const g=generation,rev=group.revision,attempt=++card.revision;
  const valid=()=>current(g,group,rev)&&card.revision===attempt;
  card.status="loading";card.preview=undefined;card.lyrics=undefined;
  try{
    const song=card.song;
    const lyrics=await lyricLimit(()=>window.electronAPI.fetchLyrics({source:song.source,id:song.id,hash:song.urlParam,musicServiceExtra:song.musicServiceExtra?{...song.musicServiceExtra}:undefined,preview:true}),valid);
    if(!valid())return;
    const preview=lyricPreview(lyrics);
    if(!preview){card.status="empty";return;}
    card.lyrics=lyrics;card.preview=preview;card.status="ready";
  }catch{if(valid())card.status="error";}
}
function searchAll(){
  if(!props.show||!keyword.value.trim()||saving.value)return;
  generation++;
  groups.value=resolveLyricMatchSources(runtime.bootstrapSnapshot,runtime.localMode).map(source=>reactive({source,status:"loading" as const,revision:0,cards:[] as Card[]}));
  for(const group of groups.value)void searchGroup(group);
}
async function confirmCard(group:Group,card:Card){
  const target=props.target,lyrics=card.lyrics,g=generation,rev=group.revision,attempt=card.revision;
  if(!target||!lyrics||card.status!=="ready"||saving.value)return;
  const identity=await captureLibraryRevision();
  const valid=()=>current(g,group,rev)&&card.revision===attempt&&props.target?.id===target.id&&props.target.source===target.source&&isCurrentLibraryRevision(identity)&&!runtime.localMode;
  if(!valid())return;
  const song=card.song;
  window.$dialog.warning({title:"使用该歌词？",content:"将「"+song.name+"」的歌词应用到歌曲「"+target.name+"」。\n"+song.singer+" · "+card.preview?.format+
    (hasDurationMismatch(target.durationMs||target.duration,song.durationMs||song.duration)?"\n\n歌曲版本可能不同，歌词时间轴可能不一致。":""),
    positiveText:"确认使用",negativeText:"取消",onPositiveClick:async()=>{
      if(!valid()||saving.value)return false;
      saving.value=true;
      try{
        const input = {id:target.id,sourceType:group.source,sourceSongId:song.id,sourceSongName:song.name,sourceArtist:song.singer,sourceDurationMs:song.durationMs||song.duration,lyrics:{...lyrics}};
        if (target.source === "local") await window.electronAPI.saveLocalLyricMatch(input);
        else await window.electronAPI.saveOnlineLyricMatch({...input, source:target.source});
        if(valid()){emit("saved",target);emit("update:show",false);window.$message.success("歌词匹配成功");}
      }catch{window.$message.error("歌词保存失败，请重试");return false;}
      finally{saving.value=false;}
    }});
}

function restoreOriginal() {
  const target = props.target;
  if (!target || target.source === "local" || !props.canRestoreOriginal || saving.value) return;
  const { id, source } = target;
  const revision = generation;
  const valid = () => props.show && generation === revision && props.target?.id === id && props.target.source === source;
  window.$dialog.warning({
    title: "恢复原歌词？",
    content: "将移除这首歌曲的手动匹配并恢复原歌词来源。",
    positiveText: "恢复原歌词",
    negativeText: "取消",
    onPositiveClick: async () => {
      if (!valid() || saving.value) return;
      saving.value = true;
      try {
        await window.electronAPI.removeOnlineLyricMatch({ id, source });
        if (valid()) {
          emit("saved", target);
          emit("update:show", false);
          window.$message.success("已恢复原歌词");
        }
      } catch {
        window.$message.error("恢复原歌词失败，请重试");
        return false;
      } finally {
        saving.value = false;
      }
    },
  });
}

watch(()=>[props.show,props.target?.source,props.target?.id] as const,([show])=>{
  generation++;
  if(!show||!props.target)return;
  keyword.value=props.target.name?.trim()||(props.target.filePath||"").split(/[\\/]/).pop()?.replace(/\.[^.]+$/,"")||"";
  searchAll();
},{immediate:true});
function clearClosed(){if(!props.show)groups.value=[];}
onBeforeUnmount(()=>{generation++;});
</script>
<style scoped>
.match-header{display:flex;align-items:center;gap:12px;min-width:0}.match-header .app-modal-title{flex-shrink:0}.match-header .n-input{max-width:440px;margin-left:auto}
.match-body{max-height:68vh;overflow:auto;display:flex;flex-direction:column;gap:16px}.match-group{display:flex;flex-direction:column;gap:10px}.group-header{display:flex;align-items:center;justify-content:space-between;color:var(--text-primary)}.group-status,.secondary{color:var(--text-secondary);font-size:12px}.match-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px}.match-card{display:flex;flex-direction:column;gap:6px;height:248px;min-width:0;padding:12px;box-sizing:border-box;background:var(--surface-card);border:1px solid var(--border-subtle);border-radius:var(--radius-control);color:var(--text-primary)}.ellipsis{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.preview{flex:1;min-height:0;overflow:auto;overscroll-behavior:contain;white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.65;color:var(--text-secondary)}
</style>
