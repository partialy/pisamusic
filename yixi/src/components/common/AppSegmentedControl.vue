<template>
  <div class="app-segmented" role="group" :aria-label="label">
    <button v-for="item in options" :key="item.value" type="button" :aria-pressed="modelValue === item.value" :disabled="item.disabled" :class="{selected:modelValue === item.value}" @click="$emit('update:modelValue', item.value)">
      <component v-if="item.icon" :is="item.icon" :size="17" aria-hidden="true" />{{ item.label }}
    </button>
  </div>
</template>
<script setup lang="ts" generic="T extends string">
import type { Component } from "vue";
defineProps<{ modelValue:T; label:string; options:readonly {value:T; label:string; icon?:Component; disabled?:boolean}[] }>();
defineEmits<{ "update:modelValue":[value:T] }>();
</script>
<style scoped>
.app-segmented{display:inline-flex;flex-wrap:wrap;gap:2px;padding:3px;background:var(--surface-input);border-radius:var(--radius-control);border:1px solid var(--border-subtle);width:fit-content;max-width:100%;}
button{display:flex;align-items:center;gap:6px;border:0;border-radius:var(--radius-control);padding:7px 12px;background:transparent;color:var(--text-secondary);cursor:pointer;font:inherit;}
button.selected{background:var(--surface-control-active);color:var(--text-accent);font-weight:600;}button:hover:not(:disabled){background:var(--surface-control-hover);}button:disabled{opacity:.5;cursor:default;}button:focus-visible{outline:2px solid var(--text-accent);}
</style>
