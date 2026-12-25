<template>
  <SettingSection title="诊断日志中心" description="记录应用运行状态与异常摘要；详细技术信息将在上报后由管理员排查。">
    <div class="summary">
      <div v-for="item in overview" :key="item.label"><small>{{item.label}}</small><strong>{{item.value}}</strong></div>
    </div>
    <div class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-mt-3"><n-button size="small" :type="!legacy?'primary':'default'" @click="changeScope(false)">当前账号 / 访客</n-button><n-button size="small" :type="legacy?'primary':'default'" @click="changeScope(true)">设备历史</n-button><span v-if="legacy" class="tw-text-xs">旧版无账号归属记录，仅可查看摘要与清理</span></div>
    <div class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-mt-3">
      <n-select class="filter" v-model:value="category" :options="options" @update:value="applyFilters"/>
      <n-select class="filter" v-model:value="level" :options="levels" @update:value="applyFilters"/>
      <n-input class="filter-text" v-model:value="traceId" placeholder="关联编号 (TraceId)" clearable @keyup.enter="applyFilters"/>
      <n-input class="filter-text" v-model:value="keyword" placeholder="关键词" clearable @keyup.enter="applyFilters"/>
      <n-button size="small" @click="applyFilters" :loading="busy">查询</n-button>
    </div>
    <div class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-my-3">
      <n-tag size="small" :type="stats?.autoEnabled?'success':'default'">自动上报{{stats?.autoEnabled?'开启':'关闭'}}</n-tag>
      <n-button type="primary" size="small" :disabled="!stats?.manualEnabled||!stats?.eligible||busy" @click="uploadConfirmVisible=true">上报</n-button>
      <n-button size="small" :disabled="busy" @click="clearConfirmVisible=true">清理全部</n-button>
    </div>
    <div v-if="error">{{error}}</div>
    <div v-else-if="!page?.list.length&&!busy" class="tw-py-4">暂无符合条件的日志</div>
    <button v-for="row in page?.list??[]" :key="row.eventId" class="log-row" @click="openDetail(row)">
      <n-tag size="small" :type="row.level==='ERROR'||row.level==='FATAL'?'error':row.level==='WARN'?'warning':'default'">{{row.level}}</n-tag>
      <span>{{new Date(row.occurredAt).toLocaleString()}}</span>
      <span><strong>{{friendlyLogTitle(row)}}</strong> · {{friendlyLogSummary(row)}}</span>
      <span class="tw-ml-auto">{{row.uploaded?'已上报':'本地'}}</span>
    </button>
    <n-pagination v-if="page&&page.total>20" :page="currentPage" :page-size="20" :item-count="page.total" @update:page="turnPage"/>
    <ClientLogTraceModal v-model:show="showDetail" :event="selected" :timeline="timeline" :loading="detailBusy" :manual-enabled="!legacy && !!stats?.manualEnabled" @upload="uploadTrace"/>
    <details class="legacy-report"><summary>兼容旧版故障上报</summary><FaultReportSection /></details>
  </SettingSection>
  <AppConfirmDialog
    v-model:show="uploadConfirmVisible"
    content="上报本账号符合策略的诊断日志供管理员排查？"
    confirm-text="确认"
    confirm-type="primary"
    @confirm="upload"
  />
  <AppConfirmDialog
    v-model:show="clearConfirmVisible"
    content="确认清空此设备上的全部诊断日志及待上报记录？"
    confirm-text="确认"
    confirm-type="error"
    @confirm="clear"
  />
</template>
<script setup lang="ts">
import {ref,computed,onMounted,onUnmounted} from "vue";
import {NButton,NTag,NSelect,NInput,NPagination} from "naive-ui";
import SettingSection from "../SettingSection.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import ClientLogTraceModal from "./ClientLogTraceModal.vue";
import FaultReportSection from "./FaultReportSection.vue";
import {friendlyLogSummary,friendlyLogTitle} from "@/utils/clientLogDisplay";
import electronAPI from "@/utils/electron";
import type {ClientLogCategory,ClientLogLevel,ClientLogStats,ClientLogPage,ClientLogRow,ClientLogQuery} from "@/types/clientLogs";
const legacy=ref(false);
const stats=ref<ClientLogStats>(),page=ref<ClientLogPage>(),category=ref<ClientLogCategory|"all">("all"),level=ref<ClientLogLevel|"all">("all"),traceId=ref(""),keyword=ref(""),currentPage=ref(1),busy=ref(false),error=ref("");
const selected=ref<ClientLogRow>(),timeline=ref<ClientLogRow[]>([]),showDetail=ref(false),detailBusy=ref(false),uploadConfirmVisible=ref(false),clearConfirmVisible=ref(false);
const options=[{label:"全部分类",value:"all"},{label:"网络请求",value:"network"},{label:"代码报错",value:"crash"},{label:"播放错误",value:"playback"},{label:"下载错误",value:"download"}];
const levels=[{label:"全部级别",value:"all"},...["INFO","WARN","ERROR","FATAL"].map(value=>({label:value,value}))];
const overview=computed(()=>[{label:"本地日志",value:stats.value?.total??0},{label:legacy.value?"历史未确认":"待上报",value:stats.value?.pending??0},{label:"范围记录占用（估算）",value:((stats.value?.usedBytes??0)/1024).toFixed(1)+" KB"},{label:"诊断库文件体积（全设备）",value:((stats.value?.diskBytes??0)/1024).toFixed(1)+" KB"},{label:"策略版本",value:stats.value?.policyRevision??0}]);
function query():ClientLogQuery{return {legacy:legacy.value,category:category.value==="all"?undefined:category.value,level:level.value==="all"?undefined:level.value,traceId:traceId.value.trim()||undefined,keyword:keyword.value.trim()||undefined};}
let generation=0,detailGeneration=0;
async function load(){const gen=++generation;busy.value=true;error.value="";try{const [s,p]=await Promise.all([electronAPI.getClientLogStats(legacy.value),electronAPI.listClientLogs({...query(),offset:(currentPage.value-1)*20,limit:20})]);if(gen===generation){stats.value=s;page.value=p;}}catch{if(gen===generation)error.value="诊断日志暂不可用";}finally{if(gen===generation)busy.value=false;}}
function changeScope(value:boolean){if(legacy.value===value)return;legacy.value=value;detailGeneration++;showDetail.value=false;selected.value=undefined;timeline.value=[];stats.value=undefined;page.value=undefined;applyFilters();}
function applyFilters(){currentPage.value=1;void load();}
function turnPage(n:number){currentPage.value=n;void load();}
async function openDetail(row:ClientLogRow){const gen=++detailGeneration;selected.value=row;timeline.value=[];showDetail.value=true;detailBusy.value=true;try{const [event,trace]=await Promise.all([electronAPI.getClientLogDetail(row.eventId,legacy.value),row.traceId?electronAPI.getClientLogTrace(row.traceId,legacy.value):Promise.resolve(null)]);if(gen===detailGeneration){selected.value=event??undefined;timeline.value=(trace?.list??[row]).slice().reverse();}}catch{if(gen===detailGeneration)window.$message?.error("链路读取失败");}finally{if(gen===detailGeneration)detailBusy.value=false;}}
async function upload(){busy.value=true;try{const r=await electronAPI.uploadClientLogs();window.$message?.success("已接收 "+r.acceptedCount+" 条，重复 "+r.duplicateCount+" 条，拒绝 "+r.rejectedCount+" 条");}catch(e){window.$message?.error(e instanceof Error?e.message:"上报失败");}finally{await load();}}
async function uploadTrace(){const row=selected.value;if(legacy.value||!row?.traceId||!stats.value?.manualEnabled)return;const gen=detailGeneration;detailBusy.value=true;try{const r=await electronAPI.uploadClientLogTrace(row.traceId);window.$message?.success("链路上报：接收 "+r.acceptedCount+"，待上报 "+r.remainingCount);if(gen===detailGeneration)await openDetail(row);}catch(e){window.$message?.error(e instanceof Error?e.message:"上报失败");}finally{if(gen===detailGeneration)detailBusy.value=false;await load();}}
async function clear(){try{await electronAPI.clearClientLogs();currentPage.value=1;detailGeneration++;showDetail.value=false;selected.value=undefined;timeline.value=[];window.$message?.success("已清空全部本地诊断日志");}catch{window.$message?.error("清理失败");}await load();}
let cleanup:(()=>void)|undefined;
onMounted(()=>{void load();cleanup=electronAPI.onAccountIdentityChanged?.(()=>{detailGeneration++;showDetail.value=false;selected.value=undefined;timeline.value=[];stats.value=undefined;page.value=undefined;currentPage.value=1;void load();});});onUnmounted(()=>{generation++;detailGeneration++;cleanup?.();});
</script>
<style scoped>
.summary{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(110px,100%),1fr));gap:8px}.summary>div{display:flex;flex-direction:column;gap:5px;padding:12px;border-radius:8px;background:var(--surface-input)}.summary>div{min-width:0;overflow-wrap:anywhere}.summary strong{font-size:18px}.filter{width:126px;max-width:100%}.filter-text{width:170px;max-width:100%}.log-row{display:flex;width:100%;align-items:center;gap:10px;flex-wrap:wrap;text-align:left;padding:9px 6px;border:0;border-radius:6px;color:inherit;background:transparent;cursor:pointer;font-size:12px}.log-row>span{min-width:0;overflow-wrap:anywhere}.log-row:hover,.log-row:focus-visible{background:var(--surface-control-hover)}
</style>
