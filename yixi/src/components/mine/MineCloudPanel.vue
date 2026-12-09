<template>
  <div class="mine-cloud-panel">
    <div class="toolbar">
      <n-button :type="source==='kg'?'primary':'default'" @click="source='kg'">酷狗云盘</n-button>
      <n-button :type="source==='wy'?'primary':'default'" @click="source='wy'">网易云盘</n-button>
      <n-button :loading="loading" @click="load(1)">刷新</n-button>
      <n-button :disabled="!filtered.length" @click="commands.playAll(filtered)">播放本页</n-button>
      <n-button v-if="uploadEnabled" :loading="uploading" @click="upload">上传音频</n-button>
      <ExpandableSearchInput v-model:value="searchKey" placeholder="搜索本页云盘歌曲"/>
    </div>
    <div v-if="pageData" class="capacity">
      <span>共 {{pageData.total}} 首 · {{size(pageData.usedBytes)}} / {{pageData.maxBytes?size(pageData.maxBytes):"未知容量"}}</span>
      <n-progress v-if="pageData.maxBytes" type="line" :percentage="Math.min(100,Math.round(pageData.usedBytes/pageData.maxBytes*100))"/>
    </div>
    <div class="panel-content" @scroll="emit('scroll',$event)" @wheel.passive="emit('wheel',$event)">
      <n-empty v-if="!filtered.length&&!loading" :description="error||'暂无云盘歌曲'"/>
      <n-spin :show="loading">
        <div v-for="song in filtered" :key="song.id" class="song-row" @dblclick="commands.playSongFromList(filtered,song)">
          <span>{{song.name}}</span><small>{{song.singer}} · {{song.album}}</small>
          <div class="toolbar"><n-button text @click="commands.playSongFromList(filtered,song)">播放</n-button><n-button text :disabled="cloudAction" @click="saveCloud(song.id)">下载</n-button><n-button text :disabled="cloudAction" @click="removeCloud(song.id)">删除</n-button></div>
        </div>
      </n-spin>
    </div>
    <div class="toolbar">
      <n-button :disabled="loading||page<=1" @click="load(page-1)">上一页</n-button>
      <span>第 {{page}} 页</span>
      <n-button :disabled="loading||!pageData?.hasMore" @click="load(page+1)">下一页</n-button>
    </div>
  </div>
</template>
<script setup lang="ts">
import { computed,ref,watch,onMounted,onBeforeUnmount } from "vue";
import {NButton,NEmpty,NProgress,NSpin} from "naive-ui";
import {usePlaybackCommands} from "@/listenTogether/playbackCommands";
import {useCookieAccountStatus} from "@/composables/useCookieAccountStatus";
import {onLibraryIdentityChanged} from "@/utils/libraryIdentity";
import ExpandableSearchInput from "@/components/common/ExpandableSearchInput.vue";
import type {PersonalCloudSource,PersonalCloudPage} from "@/types/personalCloud";
const emit=defineEmits<{scroll:[event:Event];scrollToTop:[event:Event];wheel:[event:WheelEvent];expandHeader:[]}>();
const {accounts}=useCookieAccountStatus();
const source=ref<PersonalCloudSource>(accounts.kg.loggedIn?"kg":"wy"),page=ref(1),pageData=ref<PersonalCloudPage|null>(null),loading=ref(false),error=ref(""),searchKey=ref(""),uploadEnabled=ref(false),uploading=ref(false);
const commands=usePlaybackCommands();let revision=0;
const cloudAction=ref(false);
async function saveCloud(id:string){if(cloudAction.value)return;cloudAction.value=true;try{if(await window.electronAPI.downloadPersonalCloud(source.value,id))window.$message?.success?.("云盘文件下载完成");}catch{window.$message?.error?.("云盘下载失败");}finally{cloudAction.value=false;}}
async function removeCloud(id:string){if(cloudAction.value)return;cloudAction.value=true;const target=source.value;try{if(await window.electronAPI.deletePersonalCloud(target,id)){window.$message?.success?.("已删除");if(source.value===target)await load(page.value);}}catch{window.$message?.error?.("云盘删除失败");}finally{cloudAction.value=false;}}
const filtered=computed(()=>{const key=searchKey.value.trim().toLowerCase();return (pageData.value?.songs??[]).filter(s=>[s.name,s.singer,s.album].join(" ").toLowerCase().includes(key));});
const size=(bytes:number)=>bytes>=1024**3?(bytes/1024**3).toFixed(2)+" GB":(bytes/1024**2).toFixed(1)+" MB";
async function load(p:number){const version=++revision;pageData.value=null;page.value=p;error.value="";loading.value=true;try{const result=await window.electronAPI.listPersonalCloud(source.value,p);if(version===revision)pageData.value=result;}catch(e){if(version===revision)error.value=e instanceof Error?e.message:"加载失败";}finally{if(version===revision)loading.value=false;}}
async function upload(){if(uploading.value)return;const target=source.value;uploading.value=true;try{const r=await window.electronAPI.uploadPersonalCloud(target);if(!r.cancelled){window.$message?.info?.("上传成功 "+r.uploaded+" 首，失败 "+r.failed+" 首");if(source.value===target)await load(1);}}catch(e){window.$message?.error?.(e instanceof Error?e.message:"上传失败");}finally{uploading.value=false;}}
watch(()=>[source.value,accounts.kg.userId,accounts.wy.userId,accounts.kg.loggedIn,accounts.wy.loggedIn],()=>void load(1));
watch(searchKey,()=>emit("expandHeader"));
const stop=onLibraryIdentityChanged(()=>void load(1));
onMounted(()=>{void load(1);void window.electronAPI.personalCloudUploadEnabled().then(v=>uploadEnabled.value=v);});
onBeforeUnmount(()=>{revision++;stop();});
</script>
<style scoped>
.mine-cloud-panel{display:flex;flex-direction:column;height:100%;gap:14px;min-height:0}.toolbar{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.capacity{display:flex;flex-direction:column;gap:8px}.panel-content{flex:1;overflow:auto;min-height:0}.song-row{display:grid;grid-template-columns:1fr 1fr auto;align-items:center;gap:12px;padding:12px;border-bottom:1px solid var(--color-border-default)}.song-row small{opacity:.65}
</style>
