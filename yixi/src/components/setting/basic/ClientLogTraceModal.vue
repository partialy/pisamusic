<template>
  <AppModal :show="show" @update:show="emit('update:show',$event)" title="诊断链路详情" :width="760">
    <div v-if="event" class="detail">
      <div><strong>{{selectedEvent?.message}}</strong> · {{selectedEvent?.level}} · {{selectedEvent?.category}}</div>
      <div class="trace-id">TraceId：{{event.traceId??'无'}}</div>
      <div v-if="selectedPayload.status != null || selectedPayload.errorMessage || selectedPayload.responseMessage" class="diagnostic-summary">
        <div v-if="selectedPayload.method || selectedPayload.requestPath">请求：{{selectedPayload.method}} {{selectedPayload.requestPath}}</div>
        <div v-if="selectedPayload.status != null">HTTP 状态：{{selectedPayload.status}}</div>
        <div v-if="selectedPayload.businessCode != null">业务状态码：{{selectedPayload.businessCode}}</div>
        <div v-if="selectedPayload.errorMessage">异常原因：{{selectedPayload.errorMessage}}</div>
        <div v-if="selectedPayload.responseMessage">响应消息：{{selectedPayload.responseMessage}}</div>
      </div>
      <pre>{{structured}}</pre>
      <h4>同 Trace 时间线（{{timeline.length}} 条）</h4>
      <button v-for="row in timeline" :key="row.eventId" type="button" class="timeline-row" :class="{selected: selectedEvent?.eventId===row.eventId}" @click="selectedId=row.eventId">
        <n-tag size="small" :type="row.level==='ERROR'||row.level==='FATAL'?'error':row.level==='WARN'?'warning':'default'">{{row.level}}</n-tag>
        <span>{{new Date(row.occurredAt).toLocaleString()}}</span><span>{{row.message}} · {{row.outcome}} · {{row.durationMs??'—'}} ms <small>{{stageLabel(row)}}</small></span>
      </button>
    </div>
    <div v-else>暂无详情</div>
    <template #footer>
      <n-button @click="copy(structured)" :disabled="!selectedEvent">复制当前日志</n-button>
      <n-button @click="copyTrace" :disabled="!event">复制整条链路</n-button>
      <n-button @click="emit('update:show',false)">关闭</n-button>
      <n-popconfirm @positive-click="emit('upload')"><template #trigger><n-button type="primary" :loading="loading" :disabled="!manualEnabled||!event?.traceId||loading">上报此链路</n-button></template>仅上报该链路符合策略及预算的日志？</n-popconfirm>
    </template>
  </AppModal>
</template>
<script setup lang="ts">
import {computed,ref,watch} from "vue";
import {NButton,NTag,NPopconfirm} from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import type {ClientLogRow} from "@/types/clientLogs";
const props=defineProps<{show:boolean;event?:ClientLogRow;timeline:ClientLogRow[];loading:boolean;manualEnabled:boolean}>();
const emit=defineEmits<{(e:"update:show",value:boolean):void;(e:"upload"):void}>();
function stageLabel(row:ClientLogRow){try{const p=JSON.parse(row.payloadJson);return p.stage?`${p.stage} · ${p.stageOutcome}`:"";}catch{return "";}}
const selectedId=ref<string>();
watch(()=>[props.show,props.event?.eventId],()=>{selectedId.value=props.event?.eventId;});
const selectedEvent=computed(()=>props.timeline.find(row=>row.eventId===selectedId.value)??props.event);
const selectedPayload=computed<Record<string,unknown>>(()=>{try{return JSON.parse(selectedEvent.value?.payloadJson??"{}")??{};}catch{return {};}});
const structured=computed(()=>{if(!selectedEvent.value)return "";const {payloadJson,...fields}=selectedEvent.value;return JSON.stringify({...fields,payload:selectedPayload.value},null,2);});
async function copy(value:string){try{await navigator.clipboard.writeText(value);window.$message?.success("已复制");}catch{window.$message?.error("复制失败");}}
function copyTrace(){const rows=props.timeline.length?props.timeline:props.event?[props.event]:[];void copy(JSON.stringify(rows.map(({payloadJson,...fields})=>{let payload:unknown={};try{payload=JSON.parse(payloadJson);}catch{}return {...fields,payload};}),null,2));}
</script>
<style scoped>
.detail{max-height:62vh;overflow:auto}.trace-id{overflow-wrap:anywhere;margin:8px 0}pre{user-select:text;white-space:pre-wrap;overflow-wrap:anywhere;background:var(--surface-input);padding:12px;border-radius:8px;font-size:12px}.timeline-row{display:flex;align-items:center;gap:8px;flex-wrap:wrap;padding:7px 0;font-size:12px}
.diagnostic-summary{display:grid;gap:5px;overflow-wrap:anywhere;color:var(--text-primary);font-size:13px}
.timeline-row{width:100%;text-align:left;border:0;border-radius:6px;background:transparent;color:var(--text-primary);cursor:pointer;padding:7px 6px}
.timeline-row:hover,.timeline-row.selected{background:var(--surface-input)}
</style>
