<template>
  <SettingSection
    title="诊断日志中心"
    :description="canInspectLogs
      ? '统一记录程序报错（含调用堆栈）与业务请求诊断，支持按需上报和查看本地程序日志。'
      : '统一记录程序异常与业务请求诊断，支持按需上报或清理本地记录。'"
  >
    <div v-if="canInspectLogs" class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-mb-3">
      <n-button size="small" :type="viewMode==='db'?'primary':'default'" @click="switchView('db')">诊断记录（可上报）</n-button>
      <n-button size="small" :type="viewMode==='file'?'primary':'default'" @click="switchView('file')">本地程序日志（.log）</n-button>
    </div>

    <template v-if="!canInspectLogs || viewMode==='db'">
      <div class="summary">
        <div v-for="item in overview" :key="item.label"><small>{{item.label}}</small><strong>{{item.value}}</strong></div>
      </div>

      <template v-if="canInspectLogs">
        <div class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-mt-3">
          <n-button size="small" :type="!legacy?'primary':'default'" @click="changeScope(false)">当前账号 / 访客</n-button>
          <n-button size="small" :type="legacy?'primary':'default'" @click="changeScope(true)">设备历史</n-button>
          <span v-if="legacy" class="tw-text-xs">旧版无账号归属记录，仅可查看摘要与清理</span>
        </div>
        <div class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-mt-3">
          <n-select class="filter" v-model:value="category" :options="options" @update:value="applyFilters"/>
          <n-select class="filter" v-model:value="level" :options="levels" @update:value="applyFilters"/>
          <n-input class="filter-text" v-model:value="traceId" placeholder="关联编号 (TraceId)" clearable @keyup.enter="applyFilters"/>
          <n-input class="filter-text" v-model:value="keyword" placeholder="关键词" clearable @keyup.enter="applyFilters"/>
          <n-button size="small" @click="applyFilters" :loading="busy">查询</n-button>
        </div>
      </template>

      <div class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-my-3">
        <n-tag size="small" :type="stats?.autoEnabled?'success':'default'">自动上报{{stats?.autoEnabled?'开启':'关闭'}}</n-tag>
        <n-button type="primary" size="small" :disabled="!stats?.manualEnabled||!stats?.eligible||busy" @click="uploadConfirmVisible=true">上报</n-button>
        <n-button size="small" :disabled="busy" @click="clearConfirmVisible=true">清理全部</n-button>
      </div>

      <div v-if="error">{{error}}</div>
      <div v-else-if="!canInspectLogs" class="release-notice">
        为保护诊断数据安全，正式版仅展示日志数量与容量统计，不提供日志明细查看。遇到问题时可直接点击上方「上报」提交给开发者排查。
      </div>
      <template v-else>
        <div v-if="!page?.list.length&&!busy" class="tw-py-4">暂无符合条件的日志</div>
        <button v-for="row in page?.list??[]" :key="row.eventId" class="log-row" @click="openDetail(row)">
          <n-tag size="small" :type="row.level==='ERROR'||row.level==='FATAL'?'error':row.level==='WARN'?'warning':'default'">{{row.level}}</n-tag>
          <span>{{new Date(row.occurredAt).toLocaleString()}}</span>
          <span><strong>{{friendlyLogTitle(row)}}</strong> · {{friendlyLogSummary(row)}}</span>
          <span class="tw-ml-auto">{{row.uploaded?'已上报':'本地'}}</span>
        </button>
        <n-pagination v-if="page&&page.total>20" :page="currentPage" :page-size="20" :item-count="page.total" @update:page="turnPage"/>
        <ClientLogTraceModal v-model:show="showDetail" :event="selected" :timeline="timeline" :loading="detailBusy" :manual-enabled="!legacy && !!stats?.manualEnabled" @upload="uploadTrace"/>
      </template>
    </template>

    <template v-else>
      <div class="summary">
        <div><small>当前文件</small><strong>{{fileLog.fileName || "暂无"}}</strong></div>
        <div><small>更新时间</small><strong>{{formatFileTime(fileLog.updatedAt)}}</strong></div>
        <div><small>读取条数</small><strong>{{filteredFileEntries.length}} / {{fileEntries.length}}</strong></div>
      </div>
      <div class="tw-flex tw-flex-wrap tw-gap-2 tw-items-center tw-mt-3">
        <n-select class="filter" v-model:value="fileLevel" :options="levels" />
        <n-select class="filter" v-model:value="fileProcess" :options="processOptions" />
        <n-input class="filter-text" v-model:value="fileKeyword" placeholder="筛选消息 / 堆栈 / IPC 方法" clearable />
        <n-button size="small" :loading="fileLoading" @click="loadFileLogs">刷新</n-button>
        <n-button size="small" @click="openLogsDir">打开目录</n-button>
        <n-button size="small" type="primary" :disabled="!fileLog.filePath" @click="exportFileLog">导出 .log</n-button>
      </div>
      <div v-if="fileLog.error" class="tw-py-3 tw-text-xs">{{fileLog.error}}</div>
      <div v-else-if="!filteredFileEntries.length&&!fileLoading" class="tw-py-4">暂无匹配的程序日志</div>
      <div v-else class="file-log-list">
        <div v-for="item in filteredFileEntries" :key="item.id" class="file-log-item">
          <button type="button" class="log-row" @click="toggleFileExpand(item.id)">
            <n-tag size="small" :type="item.level==='ERROR'||item.level==='FATAL'?'error':item.level==='WARN'?'warning':'default'">{{item.level}}</n-tag>
            <n-tag size="small">{{item.process}}</n-tag>
            <span class="file-time">{{formatFileTime(item.ts)}}</span>
            <span class="file-msg"><strong>{{item.event}}</strong> · {{item.message}}</span>
            <span v-if="item.stack || item.uncloneableArgs?.length" class="tw-ml-auto expand-hint">{{expandedFileIds.has(item.id)?'收起':'展开堆栈'}}</span>
          </button>
          <div v-if="expandedFileIds.has(item.id)" class="file-detail">
            <div v-if="item.ipcMethod || item.ipcChannel || item.route || item.component" class="file-meta-tags">
              <span v-if="item.ipcMethod">IPC 方法: <code>{{item.ipcMethod}}</code></span>
              <span v-if="item.ipcChannel">IPC 通道: <code>{{item.ipcChannel}}</code></span>
              <span v-if="item.component">组件: <code>{{item.component}}</code></span>
              <span v-if="item.route">路由: <code>{{item.route}}</code></span>
            </div>
            <div v-if="item.uncloneableArgs?.length" class="file-meta-tags">
              <span v-for="(arg, idx) in item.uncloneableArgs" :key="idx">
                不可克隆: <code>{{arg.path}}</code> ({{arg.type}}) - {{arg.reason}}
              </span>
            </div>
            <pre v-if="item.stack" class="file-stack">{{item.stack}}</pre>
            <pre v-if="item.cause" class="file-stack">Caused by: {{item.cause.stack || `${item.cause.name}: ${item.cause.message}`}}</pre>
            <pre v-if="item.context && Object.keys(item.context).length" class="file-stack">{{JSON.stringify(item.context, null, 2)}}</pre>
            <pre v-if="item.responseBody" class="file-stack">响应体: {{item.responseBody}}</pre>
            <div class="tw-mt-2">
              <n-button size="tiny" @click="copyRawLine(item.stack ? `${item.message}\n${item.stack}` : item.raw)">复制详情</n-button>
            </div>
          </div>
        </div>
      </div>
    </template>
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
import {ref,computed,watch,onMounted,onUnmounted} from "vue";
import {storeToRefs} from "pinia";
import {NButton,NTag,NSelect,NInput,NPagination} from "naive-ui";
import SettingSection from "../SettingSection.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import ClientLogTraceModal from "./ClientLogTraceModal.vue";
import {useRuntimeConfigStore} from "@/store/runtimeConfig";
import {friendlyLogSummary,friendlyLogTitle,parseAppFileLogLine} from "@/utils/clientLogDisplay";
import electronAPI from "@/utils/electron";
import type {ClientLogCategory,ClientLogLevel,ClientLogStats,ClientLogPage,ClientLogRow,ClientLogQuery} from "@/types/clientLogs";

type LogReadResult = Awaited<ReturnType<typeof electronAPI.getRecentLogs>>;

const {isDev}=storeToRefs(useRuntimeConfigStore());
const canInspectLogs=computed(()=>import.meta.env.DEV && isDev.value);

const viewMode=ref<"db"|"file">("db");
const legacy=ref(false);
const stats=ref<ClientLogStats>(),page=ref<ClientLogPage>(),category=ref<ClientLogCategory|"all">("all"),level=ref<ClientLogLevel|"all">("all"),traceId=ref(""),keyword=ref(""),currentPage=ref(1),busy=ref(false),error=ref("");
const selected=ref<ClientLogRow>(),timeline=ref<ClientLogRow[]>([]),showDetail=ref(false),detailBusy=ref(false),uploadConfirmVisible=ref(false),clearConfirmVisible=ref(false);

const fileLoading=ref(false);
const fileLevel=ref<ClientLogLevel|"all">("all");
const fileProcess=ref<string>("all");
const fileKeyword=ref("");
const expandedFileIds=ref<Set<string>>(new Set());
const fileLog=ref<LogReadResult>({error:null,filePath:null,fileName:null,updatedAt:null,lines:[]});

const options=[
  {label:"全部分类",value:"all"},
  {label:"程序异常",value:"crash"},
  {label:"系统告警",value:"system"},
  {label:"网络请求",value:"network"},
  {label:"播放错误",value:"playback"},
  {label:"下载错误",value:"download"},
];
const levels=[{label:"全部级别",value:"all"},...["INFO","WARN","ERROR","FATAL"].map(value=>({label:value,value}))];
const processOptions=[
  {label:"全部进程",value:"all"},
  {label:"主进程 (main)",value:"main"},
  {label:"渲染进程 (renderer)",value:"renderer"},
  {label:"桌面歌词 (desktop-lyric)",value:"desktop-lyric"},
];

const overview=computed(()=>[
  {label:"本地日志",value:stats.value?.total??0},
  {label:legacy.value?"历史未确认":"待上报",value:stats.value?.pending??0},
  {label:"范围记录占用（估算）",value:((stats.value?.usedBytes??0)/1024).toFixed(1)+" KB"},
  {label:"诊断库文件体积（全设备）",value:((stats.value?.diskBytes??0)/1024).toFixed(1)+" KB"},
  {label:"策略版本",value:stats.value?.policyRevision??0},
]);

const fileEntries=computed(()=>fileLog.value.lines.map((line,idx)=>parseAppFileLogLine(line,idx)).reverse());
const filteredFileEntries=computed(()=>{
  const kw=fileKeyword.value.trim().toLowerCase();
  return fileEntries.value.filter((item)=>{
    if(fileLevel.value!=="all" && item.level!==fileLevel.value)return false;
    if(fileProcess.value!=="all" && item.process!==fileProcess.value)return false;
    if(kw && !item.raw.toLowerCase().includes(kw))return false;
    return true;
  });
});

watch(canInspectLogs,(allowed)=>{
  if(!allowed){
    viewMode.value="db";
    legacy.value=false;
    showDetail.value=false;
    selected.value=undefined;
    timeline.value=[];
    page.value=undefined;
    fileLog.value={error:null,filePath:null,fileName:null,updatedAt:null,lines:[]};
  }
  void load();
});

function switchView(mode:"db"|"file"){
  if(!canInspectLogs.value)return;
  viewMode.value=mode;
  if(mode==="file" && !fileLog.value.lines.length && !fileLoading.value){
    void loadFileLogs();
  }
}

async function loadFileLogs(){
  if(!canInspectLogs.value)return;
  fileLoading.value=true;
  try{
    fileLog.value=await electronAPI.getRecentLogs(500);
  }catch(e){
    fileLog.value={error:e instanceof Error?e.message:String(e),filePath:null,fileName:null,updatedAt:null,lines:[]};
  }finally{
    fileLoading.value=false;
  }
}

function toggleFileExpand(id:string){
  const next=new Set(expandedFileIds.value);
  if(next.has(id))next.delete(id);
  else next.add(id);
  expandedFileIds.value=next;
}

async function openLogsDir(){
  if(!canInspectLogs.value)return;
  await electronAPI.openLogsDir();
}

async function exportFileLog(){
  if(!canInspectLogs.value)return;
  const res=await electronAPI.exportRecentLog();
  if(res.exported)window.$message?.success("程序日志已导出");
}

async function copyRawLine(text:string){
  try{await navigator.clipboard.writeText(text);window.$message?.success("已复制到剪贴板");}
  catch{window.$message?.error("复制失败");}
}

function formatFileTime(value:string|null){
  if(!value)return "-";
  const d=new Date(value);
  return Number.isNaN(d.getTime())?value:d.toLocaleString();
}

function query():ClientLogQuery{return {legacy:legacy.value,category:category.value==="all"?undefined:category.value,level:level.value==="all"?undefined:level.value,traceId:traceId.value.trim()||undefined,keyword:keyword.value.trim()||undefined};}
let generation=0,detailGeneration=0;
async function load(){
  const gen=++generation;
  busy.value=true;
  error.value="";
  try{
    if(!canInspectLogs.value){
      const s=await electronAPI.getClientLogStats(false);
      if(gen===generation){stats.value=s;page.value=undefined;}
      return;
    }
    const [s,p]=await Promise.all([
      electronAPI.getClientLogStats(legacy.value),
      electronAPI.listClientLogs({...query(),offset:(currentPage.value-1)*20,limit:20}),
    ]);
    if(gen===generation){stats.value=s;page.value=p;}
  }catch{
    if(gen===generation)error.value="诊断日志暂不可用";
  }finally{
    if(gen===generation)busy.value=false;
  }
}
function changeScope(value:boolean){if(!canInspectLogs.value||legacy.value===value)return;legacy.value=value;detailGeneration++;showDetail.value=false;selected.value=undefined;timeline.value=[];stats.value=undefined;page.value=undefined;applyFilters();}
function applyFilters(){if(!canInspectLogs.value)return;currentPage.value=1;void load();}
function turnPage(n:number){if(!canInspectLogs.value)return;currentPage.value=n;void load();}
async function openDetail(row:ClientLogRow){if(!canInspectLogs.value)return;const gen=++detailGeneration;selected.value=row;timeline.value=[];showDetail.value=true;detailBusy.value=true;try{const [event,trace]=await Promise.all([electronAPI.getClientLogDetail(row.eventId,legacy.value),row.traceId?electronAPI.getClientLogTrace(row.traceId,legacy.value):Promise.resolve(null)]);if(gen===detailGeneration){selected.value=event??undefined;timeline.value=(trace?.list??[row]).slice().reverse();}}catch{if(gen===detailGeneration)window.$message?.error("链路读取失败");}finally{if(gen===detailGeneration)detailBusy.value=false;}}
async function upload(){busy.value=true;try{const r=await electronAPI.uploadClientLogs();window.$message?.success("已接收 "+r.acceptedCount+" 条，重复 "+r.duplicateCount+" 条，拒绝 "+r.rejectedCount+" 条");}catch(e){window.$message?.error(e instanceof Error?e.message:"上报失败");}finally{await load();}}
async function uploadTrace(){if(!canInspectLogs.value)return;const row=selected.value;if(legacy.value||!row?.traceId||!stats.value?.manualEnabled)return;const gen=detailGeneration;detailBusy.value=true;try{const r=await electronAPI.uploadClientLogTrace(row.traceId);window.$message?.success("链路上报：接收 "+r.acceptedCount+"，待上报 "+r.remainingCount);if(gen===detailGeneration)await openDetail(row);}catch(e){window.$message?.error(e instanceof Error?e.message:"上报失败");}finally{if(gen===detailGeneration)detailBusy.value=false;await load();}}
async function clear(){try{await electronAPI.clearClientLogs();currentPage.value=1;detailGeneration++;showDetail.value=false;selected.value=undefined;timeline.value=[];window.$message?.success("已清空全部本地诊断日志");}catch{window.$message?.error("清理失败");}await load();}
let cleanup:(()=>void)|undefined;
onMounted(()=>{void load();cleanup=electronAPI.onAccountIdentityChanged?.(()=>{detailGeneration++;showDetail.value=false;selected.value=undefined;timeline.value=[];stats.value=undefined;page.value=undefined;currentPage.value=1;void load();});});onUnmounted(()=>{generation++;detailGeneration++;cleanup?.();});
</script>
<style scoped>
.summary{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(110px,100%),1fr));gap:8px}.summary>div{display:flex;flex-direction:column;gap:5px;padding:12px;border-radius:8px;background:var(--surface-input);min-width:0;overflow-wrap:anywhere}.summary strong{font-size:15px}.filter{width:136px;max-width:100%}.filter-text{width:170px;max-width:100%}.log-row{display:flex;width:100%;align-items:center;gap:10px;flex-wrap:wrap;text-align:left;padding:9px 6px;border:0;border-radius:6px;color:inherit;background:transparent;cursor:pointer;font-size:12px}.log-row>span{min-width:0;overflow-wrap:anywhere}.log-row:hover,.log-row:focus-visible{background:var(--surface-control-hover)}
.release-notice{padding:12px 14px;border-radius:8px;background:var(--surface-input);color:var(--text-secondary);font-size:12.5px;line-height:1.6}
.file-log-list{margin-top:10px;max-height:420px;overflow:auto;display:flex;flex-direction:column;gap:4px}
.file-log-item{border-bottom:1px solid var(--border-subtle);padding-bottom:4px}
.file-time{color:var(--text-secondary);font-size:11.5px;flex-shrink:0}
.file-msg{flex:1;min-width:180px}
.expand-hint{color:var(--text-secondary);font-size:11.5px}
.file-detail{margin:4px 0 6px;padding:10px;border-radius:8px;background:var(--surface-input);font-size:12px}
.file-meta-tags{display:flex;flex-wrap:wrap;gap:10px;margin-bottom:8px;color:var(--text-secondary)}
.file-meta-tags code{font-family:Consolas,"Courier New",monospace;color:var(--text-primary)}
.file-stack{margin:6px 0 0;padding:8px 10px;max-height:220px;overflow:auto;border-radius:6px;background:var(--surface-card);font-family:Consolas,"Courier New",monospace;font-size:11.5px;line-height:1.5;white-space:pre-wrap;word-break:break-word}
</style>
