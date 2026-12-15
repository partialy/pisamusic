<template>
  <div
    class="app-segmented"
    :class="{ 'is-block': block, 'is-compact': size === 'compact' }"
    role="group"
    :aria-label="label"
  >
    <button
      v-for="item in options"
      :key="item.value"
      type="button"
      class="app-segmented-btn"
      :aria-pressed="modelValue === item.value"
      :disabled="item.disabled"
      :class="{ selected: modelValue === item.value, 'has-tag-style': Boolean(item.tagStyle) }"
      :style="item.tagStyle ? {
        '--seg-tag-color': item.tagStyle.color,
        '--seg-tag-bg': item.tagStyle.bgColor || 'var(--surface-control-active)',
        '--seg-tag-border': item.tagStyle.borderColor || 'transparent',
      } : undefined"
      @click="$emit('update:modelValue', item.value)"
    >
      <span
        v-if="item.dotColor"
        class="app-segmented-dot"
        :style="{ background: item.dotColor }"
        aria-hidden="true"
      />
      <component v-if="item.icon" :is="item.icon" :size="size === 'compact' ? 15 : 17" aria-hidden="true" />
      <span class="app-segmented-label">{{ item.label }}</span>
      <span v-if="item.badge !== undefined && item.badge !== ''" class="app-segmented-badge">{{ item.badge }}</span>
    </button>
  </div>
</template>
<script setup lang="ts" generic="T extends string">
import type { Component } from "vue";
export interface SegmentedTagStyle {
  color: string;
  bgColor?: string;
  borderColor?: string;
}
withDefaults(
  defineProps<{
    modelValue: T;
    label: string;
    options: readonly {
      value: T;
      label: string;
      badge?: string | number;
      icon?: Component;
      disabled?: boolean;
      dotColor?: string;
      tagStyle?: SegmentedTagStyle;
    }[];
    block?: boolean;
    size?: "default" | "compact";
  }>(),
  {
    block: false,
    size: "default",
  }
);
defineEmits<{ "update:modelValue": [value: T] }>();
</script>
<style scoped>
.app-segmented {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 3px;
  padding: 3px;
  background: var(--surface-input);
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  width: fit-content;
  max-width: 100%;
  box-sizing: border-box;
}

.app-segmented.is-block {
  display: flex;
  flex-wrap: nowrap;
  width: 100%;
}

.app-segmented-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 0;
  border-radius: calc(var(--radius-control) - 3px);
  padding: 7px 12px;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  line-height: 1.25;
  white-space: nowrap;
  transition: background-color 180ms ease, color 180ms ease, box-shadow 180ms ease;
}

.app-segmented.is-block .app-segmented-btn {
  flex: 1 1 0;
  min-width: 0;
}

.app-segmented.is-compact .app-segmented-btn {
  padding: 6px 10px;
  font-size: 12.5px;
}

.app-segmented-btn.selected {
  background: var(--surface-control-active);
  color: var(--text-accent);
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.08);
}

.app-segmented-btn.has-tag-style {
  border: 1px solid transparent;
}

.app-segmented-btn.has-tag-style.selected {
  background: var(--seg-tag-bg);
  border-color: var(--seg-tag-border);
  color: var(--seg-tag-color);
}

.app-segmented-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  flex-shrink: 0;
}

.app-segmented-btn:hover:not(:disabled):not(.selected) {
  background: var(--surface-control-hover);
  color: var(--text-primary);
}

.app-segmented-btn:disabled {
  opacity: 0.5;
  cursor: default;
}

.app-segmented-btn:focus-visible {
  outline: 2px solid var(--text-accent);
  outline-offset: -2px;
}

.app-segmented-label {
  overflow: hidden;
  text-overflow: ellipsis;
}

.app-segmented-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  background: var(--surface-hover);
  color: var(--text-secondary);
  transition: background-color 180ms ease, color 180ms ease;
}

.app-segmented-btn.selected .app-segmented-badge {
  background: var(--surface-row-selected);
  color: var(--text-accent);
}
</style>
