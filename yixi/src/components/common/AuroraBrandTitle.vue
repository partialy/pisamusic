<template>
  <span class="aurora-brand-stage" :class="{ 'is-animated': animated }">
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
  padding-right: 3px;
  user-select: none;
}

.aurora-brand-text {
  display: inline-block;
  font-family: Georgia, "Times New Roman", "STSong", serif;
  font-size: 21px;
  font-style: italic;
  font-weight: 600;
  letter-spacing: 0.03em;
  line-height: 1.08;
  white-space: nowrap;
  background-size: 300% 100%;
  background-position: 100% 0;
  background-image: linear-gradient(
    115deg,
    var(--text-primary) 0%,
    var(--text-primary) 45.5%,
    color-mix(in srgb, var(--color-primary) 32%, #ffffff) 48.2%,
    #ffffff 50%,
    color-mix(in srgb, var(--color-primary) 32%, #ffffff) 51.8%,
    var(--text-primary) 54.5%,
    var(--text-primary) 100%
  );
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}

.aurora-brand-stage.is-animated .aurora-brand-text {
  animation: auroraBrandSweep 12s cubic-bezier(0.35, 0, 0.25, 1) infinite;
}

@keyframes auroraBrandSweep {
  0% {
    background-position: 100% 0;
  }
  25%,
  100% {
    background-position: 0% 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .aurora-brand-stage.is-animated .aurora-brand-text {
    animation: none;
  }
}
</style>
