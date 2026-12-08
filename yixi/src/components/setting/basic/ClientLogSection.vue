<template>
  <SettingSection title="诊断日志" description="独立保存播放、搜索、下载与网络诊断。仅记录事件类型、耗时及状态，不采集搜索词、账号凭据或文件路径。">
    <div class="tw-flex tw-flex-wrap tw-gap-3 tw-items-center">
      <span>本地 {{stats?.total??0}} 条 · 待上报 {{stats?.pending??0}} 条</span>
      <n-tag size="small" :type="stats?.autoEnabled?'success':'default'">自动上报{{stats?.autoEnabled?'策略开启':'关闭'}}</n-tag>
      <n-button size="small" @click="load" :loading="busy">刷新</n-button>
      <n-popconfirm @positive-click="upload"><template #trigger><n-button type="primary" size="small" :disabled="!stats?.manualEnabled||!stats?.eligible||busy">上报</n-button></template>上报本账号的脱敏诊断日志？</n-popconfirm>
      <n-button size="small" @click="exportLogs">导出最近100条</n-button>
      <n-popconfirm @positive-click="clear"><template #trigger><n-button size="small" :disabled="busy">清空</n-button></template>清空当前账号的本地诊断日志？</n-popconfirm>
    </div>
    <div class="tw-flex tw-gap-2 tw-items-center tw-mt-3"><n-select style="max-width:160px" v-model:value="category" :options="options" @update:value="changeCategory"/><span class="tw-text-xs">策略版本 {{stats?.policyRevision??0}} · 访客仅本地记录</span></div>
    <div v-if="error" class="tw-mt-2">{{error}}</div>
    <div v-for="row in page?.list??[]" :key="row.eventId" class="tw-flex tw-gap-3 tw-items-center tw-py-2 tw-text-sm">
      <n-tag size="small" :type="row.level==='ERROR'||row.level==='FATAL'?'error':row.level==='WARN'?'warning':'default'">{{row.level}}</n-tag>
      <span>{{new Date(row.occurredAt).toLocaleString()}}</span><span>{{row.message}} · {{row.outcome}}</span><span v-if="row.source">{{row.source}}</span><span v-if="row.durationMs!==null">{{row.durationMs}} ms</span>
      <span class="tw-ml-auto tw-text-xs">{{row.uploaded?'已上报':'本地'}}</span>
    </div>
    <n-pagination v-if="page&&page.total>20" :page="currentPage" :page-size="20" :item-count="page.total" @update:page="turnPage"/>
  </SettingSection>
</template>
<script setup lang="ts">
import {ref,onMounted,onUnmounted} from "vue";
import {NButton,NTag,NSelect,NPopconfirm,NPagination} from "naive-ui";
import SettingSection from "../SettingSection.vue";
import type {ClientLogCategory,ClientLogStats,ClientLogPage} from "@/types/clientLogs";
const stats=ref<ClientLogStats>(),page=ref<ClientLogPage>(),category=ref<ClientLogCategory|"all">("all"),currentPage=ref(1),busy=ref(false),error=ref("");
const options=[{label:"全部",value:"all"},{label:"播放",value:"playback"},{label:"下载",value:"download"},{label:"搜索",value:"search"},{label:"网络",value:"network"},{label:"换源",value:"source_match"},{label:"异常",value:"crash"},{label:"系统",value:"system"},{label:"网页",value:"webview"}];
let generation=0;
async function load(){const gen=++generation;busy.value=true;error.value="";try{const [s,p]=await Promise.all([window.electronAPI.getClientLogStats(),window.electronAPI.listClientLogs({category:category.value==="all"?undefined:category.value,offset:(currentPage.value-1)*20,limit:20})]);if(gen===generation){stats.value=s;page.value=p;}}catch{if(gen===generation)error.value="诊断日志暂不可用";}finally{if(gen===generation)busy.value=false;}}
function changeCategory(){currentPage.value=1;void load();}
function turnPage(n:number){currentPage.value=n;void load();}
async function upload(){busy.value=true;try{const r=await window.electronAPI.uploadClientLogs();window.$message?.success("已接收 "+r.acceptedCount+" 条，重复 "+r.duplicateCount+" 条，拒绝 "+r.rejectedCount+" 条");}catch(e){window.$message?.error(e instanceof Error?e.message:"上报失败");}finally{await load();}}
async function clear(){try{await window.electronAPI.clearClientLogs();currentPage.value=1;}catch{window.$message?.error("清理失败");}await load();}
async function exportLogs(){try{if(await window.electronAPI.exportClientLogs())window.$message?.success("导出成功");}catch{window.$message?.error("导出失败");}}
let cleanup:(()=>void)|undefined;
onMounted(()=>{void load();cleanup=window.electronAPI.onAccountIdentityChanged?.(()=>{stats.value=undefined;page.value=undefined;currentPage.value=1;void load();});});onUnmounted(()=>{generation++;cleanup?.();});
</script>
