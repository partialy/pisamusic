<template>
  <div class="dsp-slider">
    <label :for="id">{{ label }} <span>{{ formatted }}</span></label>
    <n-slider :id="id" :value="value" :min="min" :max="max" :step="step" :aria-label="label" @update:value="emit('change',$event)" />
  </div>
</template>
<script setup lang="ts">
import { computed, useId } from "vue";
import { NSlider } from "naive-ui";
const props=withDefaults(defineProps<{label:string;value:number;min:number;max:number;step?:number;unit?:string;scale?:number}>(),{step:1,unit:"",scale:1});
const emit=defineEmits<{change:[value:number]}>();
const id=useId();
const formatted=computed(()=>Number((props.value*props.scale).toFixed(2))+props.unit);
</script>
<style scoped>
.dsp-slider { display:grid; gap:6px; min-width:0; }
.dsp-slider label { display:flex; align-items:center; justify-content:space-between; gap:12px; color:var(--text-primary); font-size:13px; }
.dsp-slider label span { color:var(--text-secondary); font-variant-numeric:tabular-nums; white-space:nowrap; }
</style>
