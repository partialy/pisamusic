<template>
  <AppModal :show="show" @update:show="emit('update:show',$event)" title="诊断链路详情" :width="760">
    <div v-if="event" class="detail">
      <div><strong>{{event.message}}</strong> · {{event.level}} · {{event.category}}</div>
      <div class="trace-id">TraceId：{{event.traceId??'无'}}</div>
      <pre>{{structured}}</pre>
      <h4>同 Trace 时间线（{{timeline.length}} 条）</h4>
      <div v-for="row in timeline" :key="row.eventId" class="timeline-row">
        <n-tag size="small" :type="row.level==='ERROR'||row.level==='FATAL'?'error':row.level==='WARN'?'warning':'default'">{{row.level}}</n-tag>
        <span>{{new Date(row.occurredAt).toLocaleString()}}</span><span>{{row.message}} · {{row.outcome}} · {{row.durationMs??'—'}} ms <small>{{stageLabel(row)}}</small></span>
      </div>
    </div>
    <div v-else>暂无详情</div>
    <template #footer>
      <n-button @click="emit('update:show',false)">关闭</n-button>
      <n-popconfirm @positive-click="emit('upload')"><template #trigger><n-button type="primary" :loading="loading" :disabled="!manualEnabled||!event?.traceId||loading">上报此链路</n-button></template>仅上报该链路符合策略及预算的日志？</n-popconfirm>
    </template>
  </AppModal>
</template>
<script setup lang="ts">
import {computed} from "vue";
import {NButton,NTag,NPopconfirm} from "naive-ui";
import AppModal from "@/components/common/AppModal.vue";
import type {ClientLogRow} from "@/types/clientLogs";
const props=defineProps<{show:boolean;event?:ClientLogRow;timeline:ClientLogRow[];loading:boolean;manualEnabled:boolean}>();
const emit=defineEmits<{(e:"update:show",value:boolean):void;(e:"upload"):void}>();
function stageLabel(row:ClientLogRow){try{const p=JSON.parse(row.payloadJson);return p.stage?`${p.stage} · ${p.stageOutcome}`:"";}catch{return "";}}
const structured=computed(()=>{if(!props.event)return "";let payload:unknown={};try{payload=JSON.parse(props.event.payloadJson);}catch{}const {payloadJson,...fields}=props.event;return JSON.stringify({...fields,payload},null,2);});
</script>
<style scoped>
.detail{max-height:62vh;overflow:auto}.trace-id{overflow-wrap:anywhere;margin:8px 0}pre{white-space:pre-wrap;overflow-wrap:anywhere;background:var(--surface-input);padding:12px;border-radius:8px;font-size:12px}.timeline-row{display:flex;align-items:center;gap:8px;flex-wrap:wrap;padding:7px 0;font-size:12px}
</style>
