<template>
  <div class="virtual-list-host" @scroll.capture="onNativeScroll">
    <template v-if="animated">
      <div v-if="$slots.stickyHeader" class="fixed-header"><slot name="stickyHeader" /></div>
      <VirtualSortable
        :key="generation"
        ref="sortableRef"
        class="sortable-viewport"
        :model-value="preview ?? list"
        :data-key="itemKey"
        :size="minSize"
        :keeps="keeps"
        :handle="handle"
        :animation="150"
        :lock-axis="'x'"
        :auto-scroll="true"
        :append-to-body="true"
        :drop-on-animation-end="true"
        ghost-class="yixi-sort-ghost"
        placeholder-class="yixi-sort-placeholder"
        @drag="onDrag"
        @drop="onDrop"
        @top="emit('toTop', lastScrollEvent)"
        @bottom="emit('toBottom', lastScrollEvent)"
      >
        <template #item="{ item, index }"><div class="sortable-row"><slot :item-data="item" :index="index" /></div></template>
        <template #footer v-if="$slots.footer"><slot name="footer" /></template>
      </VirtualSortable>
      <div v-if="!list.length && $slots.empty" class="empty-overlay"><slot name="empty" /></div>
    </template>
    <VirtList v-else ref="normalRef" class="normal-viewport" :list="list" :item-key="itemKey"
      :min-size="minSize" :buffer="2" :start="resumeStart ?? start" :offset="offset"
      @scroll="emit('scroll', $event)" @toTop="emit('toTop', $event)" @toBottom="emit('toBottom', $event)">
      <template #default="{ itemData, index }"><slot :item-data="itemData" :index="index" /></template>
      <template #stickyHeader v-if="$slots.stickyHeader"><slot name="stickyHeader" /></template>
      <template #footer v-if="$slots.footer"><slot name="footer" /></template>
      <template #empty v-if="$slots.empty"><slot name="empty" /></template>
    </VirtList>
  </div>
</template>

<script setup lang="ts" generic="T extends Record<string, any>">
import { nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue';
import { VirtList } from 'vue-virt-list';
import VirtualSortable from 'vue-virtual-sortable';
import { resolveSortableDrop } from '@/utils/virtualSortableDrop';

const props = withDefaults(defineProps<{
  list: T[];
  itemKey: string;
  minSize: number;
  animated?: boolean;
  enabled?: boolean;
  handle?: string;
  start?: number;
  offset?: number;
}>(), { animated: false, enabled: true, handle: '.sort-handle', start: 0, offset: 0 });
const emit = defineEmits<{
  scroll: [event: Event];
  toTop: [event: Event];
  toBottom: [event: Event];
  reorder: [rows: T[], from: number, to: number];
}>();
type ScrollApi = { $el: HTMLElement; getOffset: () => number; scrollToOffset: (offset: number) => void; scrollToIndex: (index: number) => void };
const sortableRef = ref<ScrollApi | null>(null);
const normalRef = ref<InstanceType<typeof VirtList> | null>(null);
const generation = ref(0);
const preview = shallowRef<T[] | null>(null);
const resumeStart = ref<number | null>(null);
let snapshot: T[] | null = null;
let lastPointerOffset = 0;
let edgeTarget: number | null = null;
let startOffset = 0;
let lastScrollEvent = new Event('scroll');
const keeps = 80;
const getScrollElement = () => props.animated ? sortableRef.value?.$el : normalRef.value?.$el as HTMLElement | undefined;
const getOffset = () => (props.animated ? sortableRef.value : normalRef.value)?.getOffset() ?? 0;
const scrollToOffset = (value: number) => (props.animated ? sortableRef.value : normalRef.value)?.scrollToOffset(value);
const scrollToIndex = (value: number) => (props.animated ? sortableRef.value : normalRef.value)?.scrollToIndex(value);

function onNativeScroll(event: Event) {
  if (props.animated && event.target === getScrollElement()) {
    lastScrollEvent = event;
    emit('scroll', event);
  }
}
function trackPointer() { lastPointerOffset = getOffset(); }
function captureDropTarget(event: MouseEvent) {
  if (!snapshot || Math.abs(getOffset() - lastPointerOffset) < props.minSize / 2) return;
  const viewport = getScrollElement();
  if (!viewport) return;
  const rect = viewport.getBoundingClientRect();
  if (event.clientX < rect.left || event.clientX > rect.right) return;
  const y = Math.max(rect.top + 1, Math.min(rect.bottom - 1, event.clientY));
  const row = document.elementFromPoint(event.clientX, y)?.closest<HTMLElement>('[role="item"][data-key]');
  if (!row || !viewport.contains(row)) return;
  const target = snapshot.findIndex(item => String(item[props.itemKey]) === row.dataset.key);
  if (target >= 0) edgeTarget = target;
}
function stopTracking() {
  window.removeEventListener('mousemove', trackPointer, true);
  window.removeEventListener('mouseup', captureDropTarget, true);
  window.removeEventListener('blur', cancelTracking);
  window.removeEventListener('keydown', cancelOnEscape);
}
function cancelTracking() {
  snapshot = null;
  edgeTarget = null;
  stopTracking();
}
function cancelOnEscape(event: KeyboardEvent) {
  if (event.key === 'Escape') cancelTracking();
}
function onDrag() {
  stopTracking();
  snapshot = props.enabled ? props.list.slice() : null;
  edgeTarget = null;
  lastPointerOffset = startOffset = getOffset();
  if (!snapshot) return;
  window.addEventListener('mousemove', trackPointer, true);
  window.addEventListener('mouseup', captureDropTarget, true);
  window.addEventListener('blur', cancelTracking);
  window.addEventListener('keydown', cancelOnEscape);
}
function onDrop(event: { oldIndex: number; newIndex: number; changed: boolean }) {
  const initial = snapshot;
  const target = edgeTarget ?? event.newIndex;
  const position = getOffset();
  const scrolled = Math.abs(position - startOffset) > props.minSize / 2;
  cancelTracking();
  if (!event.changed && event.oldIndex === target) return;
  const rows = props.animated && props.enabled && initial
    ? resolveSortableDrop(initial, props.list, event.oldIndex, target) : null;
  // 虚拟窗口在拖动期间移动时，重新建立 DOM，避免第三方拖动占位节点干扰 Vue 的 keyed diff。
  if (!rows || scrolled) {
    generation.value++;
    void nextTick(() => scrollToOffset(position));
  }
  if (!rows) return;
  preview.value = rows;
  emit('reorder', rows, event.oldIndex, target);
  // 业务层是唯一权威数据源；不直接写入 props 或 store。
  void nextTick(() => { if (props.enabled) preview.value = null; });
}
watch(() => props.animated, async (enabled, previous) => {
  const position = (previous ? sortableRef.value : normalRef.value)?.getOffset() ?? 0;
  resumeStart.value = !enabled ? Math.max(0, Math.floor(position / Math.max(props.minSize, 1))) : null;
  cancelTracking();
  preview.value = null;
  await nextTick();
  if (props.animated === enabled) scrollToOffset(position);
});
watch(() => props.enabled, enabled => { if (enabled) preview.value = null; else cancelTracking(); });
watch(() => props.list, (rows, old) => {
  preview.value = null;
  if (rows.length === old.length && !props.animated) {
    void nextTick(() => normalRef.value?.forceUpdate());
  }
});
onBeforeUnmount(stopTracking);
defineExpose({
  getScrollElement, getOffset, scrollToOffset, scrollToIndex,
  renderWindow: (begin: number, end: number) => {
    if (!props.animated) {
      normalRef.value?.manualRender(begin, end);
    }
  },
});
</script>

<style scoped>
.virtual-list-host { display: flex; flex-direction: column; min-height: 0; position: relative; }
.fixed-header { flex: none; }
.sortable-viewport, .normal-viewport { flex: 1; min-height: 0; height: 100%; }
.sortable-viewport { scroll-behavior: auto; }
.empty-overlay { position: absolute; inset: 0; pointer-events: none; }
</style>
<style>
.yixi-sort-ghost { opacity: .94; pointer-events: none; background: var(--surface-card); border-radius: var(--radius-control); box-shadow: var(--shadow-card, 0 8px 24px #0003); z-index: 3000 !important; }
.yixi-sort-placeholder { opacity: .28; }
</style>
