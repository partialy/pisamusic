<template>
  <span class="aurora-brand-stage" :class="{ 'is-animated': animated }">
    <span v-if="animated" class="aurora-brand-glow" aria-hidden="true">{{ text }}</span>
    <span class="aurora-brand-text">{{ text }}</span>
  </span>
</template>

<script setup lang="ts">
withDefaults(
  defineProps<{
    animated?: boolean;
    text?: string;
  }>(),
  {
    animated: true,
    text: "PisaMusic",
  },
);
</script>

<style scoped lang="scss">
.aurora-brand-stage {
  position: relative;
  display: inline-block;
  padding-right: 4px;
  user-select: none;
}

.aurora-brand-glow,
.aurora-brand-text {
  display: inline-block;
  font-family: Georgia, "Times New Roman", "STSong", serif;
  font-size: 22px;
  font-style: italic;
  font-weight: 600;
  letter-spacing: 0.06em;
  line-height: 1.08;
  white-space: nowrap;
  background-size: 260% 100%;
  background-position: 115% 0;
  -webkit-background-clip: text;
  background-clip: text;
}

.aurora-brand-glow {
  position: absolute;
  inset: 0;
  color: transparent;
  background-image: linear-gradient(
    90deg,
    transparent 0%,
    rgba(32, 180, 107, 0.55) 36%,
    rgba(56, 189, 248, 0.95) 50%,
    rgba(255, 255, 255, 0.95) 56%,
    rgba(32, 180, 107, 0.5) 66%,
    transparent 100%
  );
  filter: blur(6px);
  opacity: 0.82;
  pointer-events: none;
}

.aurora-brand-text {
  position: relative;
  background-image: linear-gradient(
    100deg,
    var(--text-primary) 0%,
    var(--text-primary) 34%,
    #10b981 44%,
    #38bdf8 50%,
    #ffffff 53%,
    #20b46b 60%,
    var(--text-primary) 70%,
    var(--text-primary) 100%
  );
  -webkit-text-fill-color: transparent;
}

.aurora-brand-stage.is-animated .aurora-brand-glow,
.aurora-brand-stage.is-animated .aurora-brand-text {
  animation: auroraBrandSweep 10s cubic-bezier(0.35, 0, 0.25, 1) infinite;
}

@keyframes auroraBrandSweep {
  0% {
    background-position: 115% 0;
  }
  20% {
    background-position: -115% 0;
  }
  100% {
    background-position: -115% 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .aurora-brand-stage.is-animated .aurora-brand-glow,
  .aurora-brand-stage.is-animated .aurora-brand-text {
    animation: none;
  }
}
</style>
