<template>
  <AppModal :show="show" @update:show="emit('update:show',$event)" title="诊断记录详情" :width="680">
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
      <div class="admin-hint">详细请求参数与技术信息仅在上报后供管理员排查查看。</div>
      <template v-if="timeline.length">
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
import {categoryLabel,friendlyLogFields,friendlyLogSummary,friendlyLogTitle} from "@/utils/clientLogDisplay";
import type {ClientLogRow} from "@/types/clientLogs";
const props=defineProps<{show:boolean;event?:ClientLogRow;timeline:ClientLogRow[];loading:boolean;manualEnabled:boolean}>();
const emit=defineEmits<{(e:"update:show",value:boolean):void;(e:"upload"):void}>();
const selectedId=ref<string>(),uploadConfirmVisible=ref(false);
watch(()=>[props.show,props.event?.eventId],()=>{selectedId.value=props.event?.eventId;if(!props.show)uploadConfirmVisible.value=false;});
const selectedEvent=computed(()=>props.timeline.find(row=>row.eventId===selectedId.value)??props.event);
const fields=computed(()=>selectedEvent.value?friendlyLogFields(selectedEvent.value):[]);
async function copyTraceId(){
  if(!props.event?.traceId)return;
  try{await navigator.clipboard.writeText(props.event.traceId);window.$message?.success("已复制关联编号");}
  catch{window.$message?.error("复制失败");}
}
</script>
<style scoped>
.detail{max-height:62vh;overflow:auto}
.header-line{display:flex;align-items:center;gap:8px;flex-wrap:wrap;font-size:14px}
.meta{color:var(--text-secondary);font-size:12px}
.trace-id{overflow-wrap:anywhere;margin:8px 0 12px;font-size:12px;color:var(--text-secondary)}
.summary-grid{display:grid;gap:8px;padding:12px;border-radius:8px;background:var(--surface-input);font-size:13px}
.summary-row{display:flex;gap:12px;align-items:flex-start}
.summary-label{width:72px;flex-shrink:0;color:var(--text-secondary)}
.summary-value{min-width:0;flex:1;overflow-wrap:anywhere;color:var(--text-primary)}
.admin-hint{margin:10px 0 14px;font-size:12px;color:var(--text-secondary)}
.timeline-row{display:flex;align-items:center;gap:8px;flex-wrap:wrap;width:100%;text-align:left;border:0;border-radius:6px;background:transparent;color:var(--text-primary);cursor:pointer;padding:7px 6px;font-size:12px}
.timeline-row:hover,.timeline-row.selected{background:var(--surface-input)}
</style>
