<template>
  <AppModal :show="show" @update:show="emit('update:show',$event)" title="诊断记录详情" :width="720">
    <div v-if="event && selectedEvent" class="detail">
      <div class="header-line">
        <strong>{{friendlyLogTitle(selectedEvent)}}</strong>
        <n-tag size="small" :type="selectedEvent.level==='ERROR'||selectedEvent.level==='FATAL'?'error':selectedEvent.level==='WARN'?'warning':'default'">{{selectedEvent.level}}</n-tag>
        <span class="meta">{{categoryLabel(selectedEvent.category)}}</span>
      </div>
      <div class="trace-id">关联编号：{{event.traceId??'无'}}</div>
      <div class="summary-grid">
        <div v-for="field in fields" :key="field.label" class="summary-row">
          <span class="summary-label">{{field.label}}</span>
          <span class="summary-value">{{field.value}}</span>
        </div>
      </div>

      <template v-if="appPayload">
        <div v-if="appPayload.uncloneableArgs?.length" class="code-block-section">
          <div class="section-head">不可克隆参数定位</div>
          <div class="arg-list">
            <div v-for="(item, idx) in appPayload.uncloneableArgs" :key="idx" class="arg-item">
              <code>{{item.path}}</code>
              <n-tag size="tiny" type="warning">{{item.type}}</n-tag>
              <span>{{item.reason}}</span>
            </div>
          </div>
        </div>

        <div v-if="stackText" class="code-block-section">
          <div class="section-head">
            <span>调用堆栈</span>
            <n-button text size="tiny" @click="copyText(stackText, '已复制调用堆栈')">复制堆栈</n-button>
          </div>
          <pre class="stack-viewer">{{stackText}}</pre>
        </div>

        <div v-if="causeText" class="code-block-section">
          <div class="section-head">底层原因（Cause）</div>
          <pre class="stack-viewer">{{causeText}}</pre>
        </div>

        <div v-if="contextText" class="code-block-section">
          <div class="section-head">附加诊断上下文（已脱敏）</div>
          <pre class="stack-viewer">{{contextText}}</pre>
        </div>
      </template>

      <div v-else class="admin-hint">详细请求参数与技术信息仅在上报后供管理员排查查看。</div>

      <template v-if="timeline.length > 1">
        <h4>同链路记录（{{timeline.length}} 条）</h4>
        <button v-for="row in timeline" :key="row.eventId" type="button" class="timeline-row" :class="{selected: selectedEvent.eventId===row.eventId}" @click="selectedId=row.eventId">
          <n-tag size="small" :type="row.level==='ERROR'||row.level==='FATAL'?'error':row.level==='WARN'?'warning':'default'">{{row.level}}</n-tag>
          <span>{{new Date(row.occurredAt).toLocaleString()}}</span>
          <span>{{friendlyLogTitle(row)}} · {{friendlyLogSummary(row)}}</span>
        </button>
      </template>
    </div>
    <div v-else>暂无详情</div>
    <template #footer>
      <n-button v-if="event?.traceId" @click="copyTraceId" :disabled="!event?.traceId">复制关联编号</n-button>
      <n-button @click="emit('update:show',false)">关闭</n-button>
      <n-button type="primary" :loading="loading" :disabled="!manualEnabled||!event?.traceId||loading" @click="uploadConfirmVisible=true">上报此链路</n-button>
    </template>
  </AppModal>
  <AppConfirmDialog
    v-model:show="uploadConfirmVisible"
    content="仅上报该链路符合策略及预算的日志？"
    confirm-text="确认"
    confirm-type="primary"
    @confirm="emit('upload')"
  />
</template>
<script setup lang="ts">
import {computed,ref,watch} from "vue";
import {NButton,NTag} from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import {categoryLabel,friendlyLogFields,friendlyLogSummary,friendlyLogTitle,parseAppLogPayload} from "@/utils/clientLogDisplay";
import type {ClientLogRow} from "@/types/clientLogs";
const props=defineProps<{show:boolean;event?:ClientLogRow;timeline:ClientLogRow[];loading:boolean;manualEnabled:boolean}>();
const emit=defineEmits<{(e:"update:show",value:boolean):void;(e:"upload"):void}>();
const selectedId=ref<string>(),uploadConfirmVisible=ref(false);
watch(()=>[props.show,props.event?.eventId],()=>{selectedId.value=props.event?.eventId;if(!props.show)uploadConfirmVisible.value=false;});
const selectedEvent=computed(()=>props.timeline.find(row=>row.eventId===selectedId.value)??props.event);
const fields=computed(()=>selectedEvent.value?friendlyLogFields(selectedEvent.value):[]);
const appPayload=computed(()=>parseAppLogPayload(selectedEvent.value));
const stackText=computed(()=>{
  const p=appPayload.value;
  if(!p)return "";
  if(p.stack)return p.stack;
  if(p.stackFrames?.length)return p.stackFrames.map(frame=>"    at "+frame).join("\n");
  return "";
});
const causeText=computed(()=>{
  const c=appPayload.value?.cause;
  if(!c)return "";
  return c.stack || `${c.name}: ${c.message}`;
});
const contextText=computed(()=>{
  const ctx=appPayload.value?.context;
  if(!ctx||!Object.keys(ctx).length)return "";
  try{return JSON.stringify(ctx,null,2);}catch{return "";}
});
async function copyText(text:string,successMsg:string){
  if(!text)return;
  try{await navigator.clipboard.writeText(text);window.$message?.success(successMsg);}
  catch{window.$message?.error("复制失败");}
}
function copyTraceId(){
  if(props.event?.traceId)void copyText(props.event.traceId,"已复制关联编号");
}
</script>
<style scoped>
.detail{max-height:66vh;overflow:auto}
.header-line{display:flex;align-items:center;gap:8px;flex-wrap:wrap;font-size:14px}
.meta{color:var(--text-secondary);font-size:12px}
.trace-id{overflow-wrap:anywhere;margin:8px 0 12px;font-size:12px;color:var(--text-secondary)}
.summary-grid{display:grid;gap:8px;padding:12px;border-radius:8px;background:var(--surface-input);font-size:13px}
.summary-row{display:flex;gap:12px;align-items:flex-start}
.summary-label{width:76px;flex-shrink:0;color:var(--text-secondary)}
.summary-value{min-width:0;flex:1;overflow-wrap:anywhere;color:var(--text-primary)}
.code-block-section{margin-top:12px}
.section-head{display:flex;align-items:center;justify-content:space-between;margin-bottom:6px;font-size:12px;font-weight:600;color:var(--text-secondary)}
.arg-list{display:grid;gap:6px;padding:10px;border-radius:8px;background:var(--surface-input);font-size:12px}
.arg-item{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.arg-item code{font-family:Consolas,"Courier New",monospace;padding:1px 5px;border-radius:4px;background:var(--surface-card)}
.stack-viewer{margin:0;padding:10px 12px;max-height:240px;overflow:auto;border-radius:8px;background:var(--surface-input);border:1px solid var(--border-subtle);font-family:Consolas,"Courier New",monospace;font-size:11.5px;line-height:1.5;white-space:pre-wrap;word-break:break-word;color:var(--text-primary)}
.admin-hint{margin:10px 0 14px;font-size:12px;color:var(--text-secondary)}
.timeline-row{display:flex;align-items:center;gap:8px;flex-wrap:wrap;width:100%;text-align:left;border:0;border-radius:6px;background:transparent;color:var(--text-primary);cursor:pointer;padding:7px 6px;font-size:12px}
.timeline-row:hover,.timeline-row.selected{background:var(--surface-input)}
</style>
