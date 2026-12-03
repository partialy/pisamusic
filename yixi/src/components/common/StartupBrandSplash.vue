<template>
  <div
    v-if="phase !== 'done'"
    class="startup-brand-splash"
    :class="{ 'is-flying': phase === 'flying' }"
    aria-hidden="true"
  >
    <div class="splash-backdrop" />
    <div ref="splashBrandRef" class="splash-brand" :style="brandStyle">
      <img :src="logo" alt="" class="splash-logo" />
      <AuroraBrandTitle :animated="false" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch, type CSSProperties } from "vue";
import logo from "@/assets/pisamusic_icon_1024.png";
import AuroraBrandTitle from "@/components/common/AuroraBrandTitle.vue";
import { useStartupBrandTransition } from "@/composables/useStartupBrandTransition";

const CENTER_SCALE = 1.42;
const PLAYER_BAR_HEIGHT = 80;
const HOLD_DURATION_MS = 200;
const FLY_DURATION_MS = 560;
const FALLBACK_FADE_MS = 260;
const ROUTE_WAIT_TIMEOUT_MS = 2500;

const {
  phase,
  windowRevealed,
  routeMounted,
  brandAnchorEl,
  markFlying,
  markDone,
} = useStartupBrandTransition();

const splashBrandRef = ref<HTMLElement | null>(null);
const brandStyle = ref<CSSProperties>({
  opacity: 0,
  transform: `translate3d(0px, 0px, 0) scale(${CENTER_SCALE})`,
  transition: "none",
});

let holdTimer: number | null = null;
let fallbackEndTimer: number | null = null;
let routeTimeoutTimer: number | null = null;
let flyTriggered = false;

function clearTimers() {
  if (holdTimer !== null) {
    window.clearTimeout(holdTimer);
    holdTimer = null;
  }
  if (fallbackEndTimer !== null) {
    window.clearTimeout(fallbackEndTimer);
    fallbackEndTimer = null;
  }
  if (routeTimeoutTimer !== null) {
    window.clearTimeout(routeTimeoutTimer);
    routeTimeoutTimer = null;
  }
}

function positionAtCenter() {
  if (phase.value !== "holding") return;
  const el = splashBrandRef.value;
  if (!el) return;
  const width = el.offsetWidth;
  const height = el.offsetHeight;
  if (width <= 0 || height <= 0) return;

  const stageW = window.innerWidth;
  const stageH = Math.max(200, window.innerHeight - PLAYER_BAR_HEIGHT);
  const startX = Math.round((stageW - width * CENTER_SCALE) * 0.5);
  const startY = Math.round((stageH - height * CENTER_SCALE) * 0.5);

  brandStyle.value = {
    opacity: 1,
    transform: `translate3d(${startX}px, ${startY}px, 0) scale(${CENTER_SCALE})`,
    transition: "none",
  };
}

function finishAfterFly() {
  clearTimers();
  markDone();
}

function startFlyAnimation() {
  if (flyTriggered || phase.value !== "holding") return;
  flyTriggered = true;
  clearTimers();

  const el = splashBrandRef.value;
  const anchor = brandAnchorEl.value;
  const reduceMotion = window.matchMedia?.("(prefers-reduced-motion: reduce)").matches ?? false;
  const targetRect = anchor?.getBoundingClientRect();

  if (!el || !targetRect || targetRect.width <= 0 || targetRect.height <= 0 || reduceMotion) {
    markFlying();
    brandStyle.value = {
      ...brandStyle.value,
      opacity: 0,
      transition: `opacity ${FALLBACK_FADE_MS}ms ease-out`,
    };
    fallbackEndTimer = window.setTimeout(finishAfterFly, FALLBACK_FADE_MS + 40);
    return;
  }

  const onTransitionEnd = (event: TransitionEvent) => {
    if (event.target !== el || event.propertyName !== "transform") return;
    el.removeEventListener("transitionend", onTransitionEnd);
    finishAfterFly();
  };
  el.addEventListener("transitionend", onTransitionEnd);

  requestAnimationFrame(() => {
    if (phase.value === "done") return;
    markFlying();
    brandStyle.value = {
      opacity: 1,
      transform: `translate3d(${targetRect.left}px, ${targetRect.top}px, 0) scale(1)`,
      transition: `transform ${FLY_DURATION_MS}ms cubic-bezier(0.22, 1, 0.36, 1)`,
    };
    fallbackEndTimer = window.setTimeout(() => {
      el.removeEventListener("transitionend", onTransitionEnd);
      finishAfterFly();
    }, FLY_DURATION_MS + 80);
  });
}

function scheduleFlyIfReady() {
  if (flyTriggered || phase.value !== "holding") return;
  if (!windowRevealed.value || !routeMounted.value) return;

  clearTimers();
  holdTimer = window.setTimeout(() => {
    startFlyAnimation();
  }, HOLD_DURATION_MS);
}

watch(windowRevealed, (revealed) => {
  if (!revealed || phase.value !== "holding") return;
  positionAtCenter();
  if (routeMounted.value) {
    scheduleFlyIfReady();
  } else if (routeTimeoutTimer === null) {
    routeTimeoutTimer = window.setTimeout(() => {
      startFlyAnimation();
    }, ROUTE_WAIT_TIMEOUT_MS);
  }
});

watch(routeMounted, (mounted) => {
  if (mounted) {
    scheduleFlyIfReady();
  }
});

onMounted(() => {
  positionAtCenter();
  window.addEventListener("resize", positionAtCenter);
  if (windowRevealed.value && routeMounted.value) {
    scheduleFlyIfReady();
  }
});

onBeforeUnmount(() => {
  window.removeEventListener("resize", positionAtCenter);
  clearTimers();
});
</script>

<style scoped lang="scss">
.startup-brand-splash {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  bottom: 80px;
  z-index: 90;
  pointer-events: auto;
  overflow: hidden;

  &.is-flying {
    pointer-events: none;

    .splash-backdrop {
      opacity: 0;
    }
  }
}

.splash-backdrop {
  position: absolute;
  inset: 0;
  background: var(--surface-shell);
  opacity: 1;
  transition: opacity 480ms cubic-bezier(0.22, 1, 0.36, 1);
}

.splash-brand {
  position: fixed;
  top: 0;
  left: 0;
  display: inline-flex;
  align-items: center;
  gap: 10px;
  transform-origin: 0 0;
  will-change: transform;
  user-select: none;
  pointer-events: none;
}

.splash-logo {
  width: 38px;
  height: 38px;
  flex: 0 0 auto;
  border-radius: var(--radius-control);
  object-fit: cover;
}
</style>
