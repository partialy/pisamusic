import { computed, onScopeDispose, ref, shallowRef, watch, type ComputedRef } from "vue";
import { reorderQueueItems } from "@/utils/queueReorder";

/** 预览移动完整数据，虚拟列表仅提供当前可见行对应的绝对索引。 */
export function useLibrarySongDrag<T extends { listKey: string }>(
  source: ComputedRef<T[]>, enabled: ComputedRef<boolean>, viewport: () => HTMLElement | null,
  commit: (keys: string[]) => void,
) {
  const preview = shallowRef<T[] | null>(null);
  const dragging = ref("");
  let active: { pointer: number; from: number; to: number; y: number; startY: number; initial: T[] } | undefined;
  let frame = 0;

  function cancel() {
    active = undefined;
    dragging.value = "";
    preview.value = null;
    cancelAnimationFrame(frame);
    window.removeEventListener("pointermove", move);
    window.removeEventListener("pointerup", finish);
    window.removeEventListener("pointercancel", cancel);
    window.removeEventListener("blur", cancel);
    window.removeEventListener("keydown", escape);
  }
  function escape(event: KeyboardEvent) {
    if (event.key === "Escape") cancel();
  }
  function move(event: PointerEvent) {
    if (active && active.pointer === event.pointerId) active.y = event.clientY;
  }
  function update() {
    const list = viewport();
    if (!active || !enabled.value || !list) return cancel();
    if (!dragging.value && Math.abs(active.y - active.startY) < 4) return;
    dragging.value = active.initial[active.from].listKey;
    const rect = list.getBoundingClientRect();
    const top = list.querySelector(".song-list-header")?.getBoundingClientRect().bottom ?? rect.top;
    const y = Math.max(top + 1, Math.min(rect.bottom - 1, active.y));
    const speed = y < top + 42 ? y - top - 42 : Math.max(0, y - rect.bottom + 42);
    if (speed) list.scrollTop += speed * 0.4;
    let closest = Infinity, target = active.to;
    for (const row of list.querySelectorAll<HTMLElement>("[data-sort-index]")) {
      const bounds = row.getBoundingClientRect();
      if (bounds.bottom <= top || bounds.top >= rect.bottom) continue;
      const distance = Math.abs(y - (bounds.top + bounds.bottom) / 2);
      if (distance < closest) {
        closest = distance;
        target = Number(row.dataset.sortIndex);
      }
    }
    if (target !== active.to) {
      active.to = target;
      preview.value = reorderQueueItems(active.initial, active.from, target);
    }
  }
  function tick() {
    update();
    if (active) frame = requestAnimationFrame(tick);
  }
  function finish(event: PointerEvent) {
    if (!active || active.pointer !== event.pointerId) return;
    move(event);
    update();
    const keys = preview.value?.map(item => item.listKey);
    cancel();
    if (keys) commit(keys);
  }
  function start(event: PointerEvent, index: number) {
    if (!enabled.value || event.button !== 0 || active || !source.value[index]) return;
    active = { pointer: event.pointerId, from: index, to: index, startY: event.clientY, y: event.clientY, initial: source.value };
    window.addEventListener("pointermove", move);
    window.addEventListener("pointerup", finish);
    window.addEventListener("pointercancel", cancel);
    window.addEventListener("blur", cancel);
    window.addEventListener("keydown", escape);
    frame = requestAnimationFrame(tick);
  }
  watch(enabled, value => { if (!value) cancel(); }, { flush: "sync" });
  watch(source, rows => {
    if (!active) return;
    const initial = active.initial;
    if (rows.length !== initial.length || rows.some((row, i) => row.listKey !== initial[i].listKey)) cancel();
  }, { flush: "sync" });
  onScopeDispose(cancel);
  return { start, dragging, rows: computed(() => preview.value ?? source.value) };
}
