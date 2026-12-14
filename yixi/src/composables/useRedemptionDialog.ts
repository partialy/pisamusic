import { readonly, ref } from "vue";

export type RedemptionPanel = "code" | "rules" | "history" | "login";
type NextPanel = RedemptionPanel | "closed";

/** One flow; wait for the old modal's leave animation before showing another. */
export function createRedemptionDialogState() {
  const panel = ref<RedemptionPanel | null>(null);
  const visible = ref(false);
  const busy = ref(false);
  const generation = ref(0);
  const returnToCodeAfterChild = ref(true);
  let next: NextPanel = "closed";

  function openRedemptionDialog() {
    if (panel.value !== null) return;
    generation.value++;
    returnToCodeAfterChild.value = true;
    panel.value = "code";
    visible.value = true;
  }
  function openRedemptionHistory(isLoggedIn: boolean) {
    if (panel.value !== null) return;
    generation.value++;
    returnToCodeAfterChild.value = false;
    panel.value = isLoggedIn ? "history" : "login";
    visible.value = true;
  }
  function switchPanel(target: NextPanel) {
    if (!panel.value || !visible.value || busy.value || panel.value === target) return;
    next = target;
    visible.value = false;
    if (target === "closed") generation.value++;
  }
  function afterLeave(from: RedemptionPanel) {
    if (panel.value !== from || visible.value) return;
    const target = next;
    next = "closed";
    panel.value = target === "closed" ? null : target;
    visible.value = target !== "closed";
  }
  function invalidate() {
    generation.value++;
    busy.value = false;
    if (panel.value !== null) {
      next = "closed";
      visible.value = false;
    }
  }
  return { panel: readonly(panel), visible: readonly(visible), busy, generation: readonly(generation),
    returnToCodeAfterChild: readonly(returnToCodeAfterChild),
    openRedemptionDialog, openRedemptionHistory, switchPanel, afterLeave, invalidate,
    closeRedemptionDialog: () => switchPanel("closed") };
}
const state = createRedemptionDialogState();
export function useRedemptionDialog() { return state; }
