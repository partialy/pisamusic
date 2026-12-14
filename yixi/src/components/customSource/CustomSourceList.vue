<template>
  <div class="cs-list-wrap">
    <div v-if="loading && !scripts.length" class="cs-state-box">
      <n-spin size="small" />
      <span>正在读取自定义音源...</span>
    </div>

    <div v-else-if="loadError && !scripts.length" class="cs-state-box">
      <AlertCircle :size="20" class="cs-state-icon is-error" aria-hidden="true" />
      <span>{{ loadError }}</span>
      <n-button size="small" secondary @click="emit('retry')">
        <template #icon><RefreshCw :size="14" /></template>
        重试
      </n-button>
    </div>

    <div v-else-if="!scripts.length" class="cs-state-box">
      <FileCode2 :size="22" class="cs-state-icon" aria-hidden="true" />
      <span>暂未导入自定义音源</span>
      <n-button size="small" type="primary" secondary @click="emit('openImport')">
        <template #icon><Plus :size="14" /></template>
        导入音源
      </n-button>
    </div>

    <TransitionGroup v-else name="cs-list" tag="div" class="cs-list">
      <CustomSourceItem
        v-for="(item, index) in scripts"
        :key="item.id"
        :record="item"
        :index="index"
        :master-enabled="masterEnabled"
        :draggable="scripts.length > 1 && !reordering"
        :dragging="dragIndex === index"
        :drop-target="overIndex === index && dragIndex !== -1 && dragIndex !== index"
        :busy="isScriptBusy(item.id) || reordering"
        :busy-action="getScriptBusyAction(item.id)"
        :test-result="getTestResult(item)"
        @open-detail="(record) => emit('openDetail', record)"
        @toggle="(id, enabled) => emit('toggle', id, enabled)"
        @drag-start="handleDragStart($event, index)"
        @drag-over="handleDragOver($event, index)"
        @drag-leave="handleDragLeave(index)"
        @drop="handleDrop(index)"
        @drag-end="resetDrag"
      />
    </TransitionGroup>
  </div>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { NButton, NSpin } from "naive-ui";
import { AlertCircle, FileCode2, Plus, RefreshCw } from "lucide-vue-next";
import { reorderQueueItems } from "@/utils/queueReorder";
import type { CustomSourceRecord, CustomSourceTestResult } from "@/types/customSource";
import CustomSourceItem from "./CustomSourceItem.vue";

const props = defineProps<{
  scripts: readonly CustomSourceRecord[];
  masterEnabled: boolean;
  loading: boolean;
  loadError: string;
  reordering: boolean;
  isScriptBusy: (id: string) => boolean;
  getScriptBusyAction: (id: string) => string;
  getTestResult: (record: CustomSourceRecord) => CustomSourceTestResult | null;
}>();

const emit = defineEmits<{
  (event: "openDetail", record: CustomSourceRecord): void;
  (event: "toggle", id: string, enabled: boolean): void;
  (event: "reorder", ids: string[]): void;
  (event: "openImport"): void;
  (event: "retry"): void;
}>();

const dragIndex = ref(-1);
const overIndex = ref(-1);

function handleDragStart(event: DragEvent, index: number) {
  if (props.reordering || props.scripts.length < 2) {
    event.preventDefault();
    return;
  }
  dragIndex.value = index;
  overIndex.value = index;
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = "move";
    event.dataTransfer.setData("text/plain", String(index));
  }
}

function handleDragOver(event: DragEvent, index: number) {
  if (dragIndex.value < 0) return;
  if (event.dataTransfer) event.dataTransfer.dropEffect = "move";
  overIndex.value = index;
}

function handleDragLeave(index: number) {
  if (overIndex.value === index) overIndex.value = -1;
}

function handleDrop(targetIndex: number) {
  const from = dragIndex.value;
  resetDrag();
  if (from < 0 || from === targetIndex || props.reordering) return;
  const next = reorderQueueItems(props.scripts, from, targetIndex);
  if (!next) return;
  emit(
    "reorder",
    next.map((item) => item.id)
  );
}

function resetDrag() {
  dragIndex.value = -1;
  overIndex.value = -1;
}
</script>

<style scoped lang="scss">
.cs-list-wrap {
  min-width: 0;
}

.cs-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  position: relative;
}

.cs-state-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 28px 16px;
  border-radius: var(--radius-control);
  border: 1px dashed var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-secondary);
  font-size: 13px;
}

.cs-state-icon {
  color: var(--text-tertiary);
}

.cs-state-icon.is-error {
  color: #ef4444;
}

.cs-list-move {
  transition: transform 220ms cubic-bezier(0.22, 1, 0.36, 1);
}

.cs-list-enter-active,
.cs-list-leave-active {
  transition: opacity 180ms ease, transform 180ms ease;
}

.cs-list-enter-from,
.cs-list-leave-to {
  opacity: 0;
  transform: translateY(6px);
}

@media (prefers-reduced-motion: reduce) {
  .cs-list-move,
  .cs-list-enter-active,
  .cs-list-leave-active {
    transition: none;
  }
}
</style>
