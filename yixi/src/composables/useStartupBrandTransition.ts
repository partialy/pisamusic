import { computed, nextTick, ref } from "vue";
import electronAPI from "@/utils/electron";

export type StartupSplashPhase = "holding" | "flying" | "done";

const phase = ref<StartupSplashPhase>("holding");
const windowRevealed = ref(false);
const routeMounted = ref(false);
const brandAnchorEl = ref<HTMLElement | null>(null);

let stopWindowRevealListener: (() => void) | null = null;
let watchInitialized = false;

export function useStartupBrandTransition() {
  const hideRealBrand = computed(() => phase.value !== "done");

  function registerBrandAnchor(el: HTMLElement | null) {
    brandAnchorEl.value = el;
  }

  function markWindowRevealed() {
    if (phase.value === "done") return;
    windowRevealed.value = true;
  }

  function markInitialRouteMounted() {
    if (phase.value === "done" || routeMounted.value) return;
    routeMounted.value = true;
  }

  function markFlying() {
    if (phase.value === "holding") {
      phase.value = "flying";
    }
  }

  function markDone() {
    phase.value = "done";
  }

  function initStartupWindowRevealWatch() {
    if (watchInitialized || phase.value === "done") return;
    watchInitialized = true;

    stopWindowRevealListener = electronAPI.onStartupWindowRevealed?.(() => {
      markWindowRevealed();
    }) ?? null;

    const checkRevealed = electronAPI.isStartupWindowRevealed;
    if (checkRevealed) {
      void checkRevealed()
        .then((revealed) => {
          // 若主进程已完成冷启动显窗（例如页面刷新或 HMR），直接跳过动画。
          if (revealed) {
            markDone();
          }
        })
        .catch(() => {
          // 忽略 IPC 异常，保留兜底超时机制。
        });
    } else {
      // 纯浏览器环境预览时在首帧后即视为可见。
      void nextTick(() => {
        markWindowRevealed();
      });
    }
  }

  function disposeStartupWindowRevealWatch() {
    stopWindowRevealListener?.();
    stopWindowRevealListener = null;
  }

  return {
    phase,
    hideRealBrand,
    windowRevealed,
    routeMounted,
    brandAnchorEl,
    registerBrandAnchor,
    markWindowRevealed,
    markInitialRouteMounted,
    markFlying,
    markDone,
    initStartupWindowRevealWatch,
    disposeStartupWindowRevealWatch,
  };
}
