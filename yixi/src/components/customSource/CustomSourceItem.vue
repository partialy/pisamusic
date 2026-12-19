<template>
  <div
    class="cs-item"
    :class="{
      'is-disabled': !record.enabled || !masterEnabled,
      'is-dragging': dragging,
      'is-drop-target': dropTarget,
    }"
    :draggable="draggable"
    role="button"
    tabindex="0"
    @click="emit('openDetail', record)"
    @keydown.enter.self="emit('openDetail', record)"
    @dragstart="emit('dragStart', $event)"
    @dragover.prevent="emit('dragOver', $event)"
    @dragleave="emit('dragLeave')"
    @drop.prevent="emit('drop', $event)"
    @dragend="emit('dragEnd')"
  >
    <div
      class="cs-drag-handle"
      :class="{ 'is-disabled': !draggable }"
      title="拖动调整优先级"
      @click.stop
    >
      <GripVertical :size="16" aria-hidden="true" />
      <span class="cs-priority">#{{ index + 1 }}</span>
    </div>

    <div class="cs-main">
      <div class="cs-head">
        <span class="cs-name">{{ record.name || "未命名音源" }}</span>
        <n-tag v-if="record.version" size="tiny" :bordered="false" class="cs-meta-tag">
          v{{ record.version }}
        </n-tag>
        <span v-if="record.author" class="cs-author">{{ record.author }}</span>
        <n-tag
          v-if="testResult"
          size="tiny"
          :bordered="false"
          :type="testResult.ok ? 'success' : 'error'"
          class="cs-meta-tag"
        >
          {{ testResult.ok ? "校验通过" : "校验失败" }}
        </n-tag>
      </div>

      <div class="cs-tags">
        <n-tag
          v-for="cap in sortedCapabilities"
          :key="cap.source"
          size="tiny"
          class="cs-platform-tag"
          :color="platformColor(cap.source)"
        >
          {{ getCustomSourcePlatformLabel(cap.source) }}
        </n-tag>
        <span v-if="sortedCapabilities.length && distinctQualities.length" class="cs-tag-sep" />
        <span v-for="q in distinctQualities" :key="q" class="cs-quality-pill">
          {{ getCustomSourceQualityLabel(q) }}
        </span>
      </div>
    </div>

    <div class="cs-actions" @click.stop>
      <n-switch
        size="small"
        :value="record.enabled"
        :loading="busyAction === 'toggle'"
        :disabled="busy"
        :aria-label="`切换${record.name || '音源'}启用状态`"
        @update:value="(val) => emit('toggle', record.id, val)"
      />
      <n-button
        quaternary
        circle
        size="small"
        title="查看详情与操作"
        aria-label="查看详情与操作"
        @click="emit('openDetail', record)"
      >
        <template #icon><ChevronRight :size="16" /></template>
      </n-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NSwitch, NTag } from "naive-ui";
import { ChevronRight, GripVertical } from "lucide-vue-next";
import {
  collectDistinctQualities,
  getCustomSourcePlatformColor,
  getCustomSourcePlatformLabel,
  getCustomSourceQualityLabel,
  sortCapabilities,
  type CustomSourceRecord,
  type CustomSourceTestResult,
} from "@/types/customSource";

const props = defineProps<{
  record: CustomSourceRecord;
  index: number;
  masterEnabled: boolean;
  draggable: boolean;
  dragging: boolean;
  dropTarget: boolean;
  busy: boolean;
  busyAction: string;
  testResult: CustomSourceTestResult | null;
}>();

const emit = defineEmits<{
  (event: "openDetail", record: CustomSourceRecord): void;
  (event: "toggle", id: string, enabled: boolean): void;
  (event: "dragStart", dragEvent: DragEvent): void;
  (event: "dragOver", dragEvent: DragEvent): void;
  (event: "dragLeave"): void;
  (event: "drop", dragEvent: DragEvent): void;
  (event: "dragEnd"): void;
}>();

const sortedCapabilities = computed(() => sortCapabilities(props.record.capabilities));
const distinctQualities = computed(() => collectDistinctQualities(props.record.capabilities));

function platformColor(source: string) {
  const color = getCustomSourcePlatformColor(source);
  return { textColor: color, borderColor: color, color: "transparent" };
}
</script>

<style scoped lang="scss">
.cs-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  cursor: pointer;
  transition:
    background-color 180ms ease,
    border-color 180ms ease,
    opacity 180ms ease,
    transform 180ms ease;
}

.cs-item:hover {
  background: var(--surface-row-hover);
  border-color: var(--border-strong);
}

.cs-item:focus-visible {
  outline: 2px solid var(--text-accent);
  outline-offset: -2px;
}

.cs-item.is-disabled {
  opacity: 0.68;
}

.cs-item.is-dragging {
  opacity: 0.45;
  transform: scale(0.99);
}

.cs-item.is-drop-target {
  border-color: var(--text-accent);
  background: var(--surface-row-selected);
}

.cs-drag-handle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--text-tertiary);
  cursor: grab;
  flex-shrink: 0;
  padding: 4px 2px;
  user-select: none;
  transition: color 160ms ease;
}

.cs-drag-handle:hover:not(.is-disabled) {
  color: var(--text-primary);
}

.cs-drag-handle.is-disabled {
  cursor: default;
  opacity: 0.5;
}

.cs-priority {
  font-size: 11.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  min-width: 20px;
}

.cs-main {
  flex: 1 1 0;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.cs-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}

.cs-name {
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 100%;
}

.cs-author {
  color: var(--text-secondary);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cs-meta-tag {
  border-radius: 4px;
  flex-shrink: 0;
}

.cs-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
}

.cs-platform-tag {
  border-radius: 4px;
  font-weight: 700;
  flex-shrink: 0;
}

.cs-tag-sep {
  width: 1px;
  height: 11px;
  background: var(--border-strong);
  margin: 0 2px;
}

.cs-quality-pill {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 11px;
  line-height: 1.45;
  color: var(--text-secondary);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.cs-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
</style>
