<template>
  <article v-for="source in visibleSources" :key="source" class="web-account-card" :class="{compact}">
    <div class="account-main">
      <img class="avatar" :src="statuses[source].avatar || defaultAvatar" alt="" />
      <div class="account-info">
        <div class="title-row"><strong>{{ titles[source] }}</strong><n-tag size="small" round :bordered="false" :type="statuses[source].validity==='expired'?'warning':statuses[source].validity==='valid'?'success':'default'">{{ label(statuses[source]) }}</n-tag></div>
        <div class="account-name">{{ statuses[source].nickname || (statuses[source].hasCookie ? '凭据已安全保存' : '暂未登录') }}</div>
        <div class="secondary">{{ statuses[source].userId ? '用户 ID：'+statuses[source].userId : '使用官方网页登录' }}</div>
        <div v-if="source==='qq' && statuses[source].checkedAt" class="secondary">校验：{{ new Date(statuses[source].checkedAt).toLocaleString('zh-CN') }}</div>
      </div>
    </div>
    <div class="actions">
      <n-button round secondary :disabled="!runtime.can(source,'accountLogin')||refreshing" :loading="busy[source]" @click="login(source)"><template #icon><LogIn :size="16"/></template>网页登录</n-button>
      <n-button v-if="source==='qq'" round secondary :disabled="!statuses.qq.hasCookie||!runtime.can('qq','accountLogin')||refreshing" :loading="busy.qq||refreshing" @click="refreshQq"><template #icon><RefreshCw :size="16"/></template>刷新</n-button>
      <n-button round secondary type="error" :disabled="!statuses[source].hasCookie||busy[source]||refreshing" @click="confirmClear(source)"><template #icon><LogOut :size="16"/></template>退出</n-button>
    </div>
  </article>
</template>
<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, watch } from "vue";
import { NButton,NTag } from "naive-ui";
import { LogIn,LogOut,RefreshCw } from "lucide-vue-next";
import { useRuntimeConfigStore } from "@/store";
import { onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import defaultAvatar from "@/assets/defaultAdminAvatar.jpg";
import { emptyWebMusicStatus,type WebMusicAccountSource,type WebMusicAccountStatus } from "@/types/webMusicAccount";
const props=defineProps<{refreshing:boolean;lastAttemptAt:number;compact?:boolean}>();
const runtime=useRuntimeConfigStore(),sources=["qq","migu","fivesing","qianqian"] as const;
const titles={qq:"QQ 音乐",migu:"咪咕音乐",fivesing:"5sing",qianqian:"千千音乐"};
const statuses=reactive<Record<WebMusicAccountSource,WebMusicAccountStatus>>({qq:emptyWebMusicStatus("qq"),migu:emptyWebMusicStatus("migu"),fivesing:emptyWebMusicStatus("fivesing"),qianqian:emptyWebMusicStatus("qianqian")});
const busy=reactive<Record<WebMusicAccountSource,boolean>>({qq:false,migu:false,fivesing:false,qianqian:false});
const visibleSources=computed(()=>sources.filter(s=>runtime.can(s,"accountLogin")||(s==="qq"&&statuses.qq.hasCookie)));
let generation=0;
function label(s:WebMusicAccountStatus){if(!s.hasCookie)return "未登录";if(s.validity==="expired")return "已过期";if(s.validity==="valid")return s.isVip===true?"VIP":"已登录";return s.source==="qq"?"未校验":"凭据已保存 · 未校验";}
async function load(){
 const gen=generation;
 await Promise.all(sources.map(async source=>{if(busy[source]||(source!=="qq"&&!runtime.can(source,"accountLogin")))return;try{const result=source==="qq"?await window.electronAPI.qqWebLoginStatus():await window.electronAPI.extraWebLoginStatus(source);if(gen===generation&&!busy[source])statuses[source]=result;}catch{}}));
}
async function run(source:WebMusicAccountSource,action:()=>Promise<void>){
 if(busy[source])return;busy[source]=true;
 try{await action();}catch(e){window.$message.error(getUserErrorMessage(e));}finally{busy[source]=false;void load();}
}
function login(source:WebMusicAccountSource){
 const gen=generation;
 void run(source,async()=>{const result=source==="qq"?await window.electronAPI.qqOpenWebLogin():await window.electronAPI.extraOpenWebLogin(source);if(gen!==generation)return;statuses[source]=result;if(result.saved)window.$message.success(result.validity==="valid"?"登录有效":"凭据已安全保存，尚未通过校验");});
}
function refreshQq(){
 const gen=generation;
 void run("qq",async()=>{const result=await window.electronAPI.qqRefreshWebLogin();if(gen!==generation)return;statuses.qq=result.status;if(result.success)window.$message.success(result.message);else window.$message.warning(result.message);});
}
function confirmClear(source:WebMusicAccountSource){
 const gen=generation;
 window.$dialog.warning({title:"退出 "+titles[source]+"？",content:"将清除本机保存的该音源登录凭据。",positiveText:"确认退出",negativeText:"取消",onPositiveClick:()=>{if(gen!==generation)return;return run(source,async()=>{const result=source==="qq"?await window.electronAPI.qqClearWebLogin():await window.electronAPI.extraClearWebLogin(source);if(gen===generation){statuses[source]=result;window.$message.success("登录凭据已清除");}});}});
}
const stop=onLibraryIdentityChanged(()=>{generation++;for(const source of sources)statuses[source]=emptyWebMusicStatus(source);void load();});
watch(()=>[props.refreshing,props.lastAttemptAt,visibleSources.value.join(",")],()=>{if(!props.refreshing)void load();});
onMounted(()=>void load());
onUnmounted(()=>{generation++;stop();});
</script>
<style scoped>
.web-account-card{display:flex;justify-content:space-between;align-items:center;gap:16px;padding:18px;border:1px solid var(--color-border-default);border-radius:var(--radius-control);background:var(--color-card-bg);min-width:0;flex-wrap:wrap}
.web-account-card.compact{align-items:flex-start;flex-direction:column}.account-main{display:flex;gap:14px;align-items:center;min-width:0}.avatar{width:62px;height:62px;object-fit:cover;border-radius:50%;background:var(--surface-card);flex-shrink:0}.account-info{min-width:0;overflow-wrap:anywhere}.title-row,.actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}.title-row{color:var(--color-text-default)}.account-name{margin-top:5px;color:var(--color-text-default);font-size:14px}.secondary{font-size:12px;color:var(--color-text-secondary);margin-top:4px}
</style>
