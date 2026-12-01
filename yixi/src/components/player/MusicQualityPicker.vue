<template>
  <n-popover
    v-model:show="showPopover"
    :disabled="disabled || !options.length"
    :placement="placement"
    :z-index="zIndex"
    trigger="click"
    show-arrow
    style="padding: 6px; border-radius: var(--radius-control); min-width: 160px; overflow: hidden;"
    class="music-quality-popover"
  >
    <template #trigger>
      <slot />
    </template>
    <div
      class="quality-options-list"
      role="listbox"
    >
      <div
        v-for="option in options"
        :key="option.key"
        class="quality-option-item"
        :class="{
          'is-active': option.key === modelValue,
          'is-disabled': !option.enabled,
        }"
        :aria-disabled="!option.enabled"
        role="option"
        :aria-selected="option.key === modelValue"
        @click="handleSelect(option)"
      >
        <span class="option-label" :title="option.label">{{ option.label }}</span>
        <div class="option-trailing">
          <span v-if="!option.enabled && option.badge === '仅下载'" class="download-only"><n-icon :component="Lock" :size="14" />仅下载</span>
          <span v-else-if="!option.enabled" class="access-badge">{{ option.badge || "需登录" }}</span>
          <n-icon
            v-if="option.enabled && option.key === modelValue"
            :component="Check"
            class="option-check"
            :size="16"
          />
        </div>
      </div>
    </div>
  </n-popover>
</template>

<script setup lang="ts">
import { ref } from "vue";
import { NIcon, NPopover } from "naive-ui";
import { Check, Lock } from "lucide-vue-next";
import type { QualityAccessOption } from "@/musicQuality/musicQualityPolicy";

const props = withDefaults(
  defineProps<{
    modelValue?: string;
    options: QualityAccessOption[];
    placement?: "top" | "bottom" | "top-start" | "top-end" | "bottom-start" | "bottom-end";
    disabled?: boolean;
    zIndex?: number;
  }>(),
  {
    modelValue: "",
    placement: "top",
    disabled: false,
    zIndex: 3500,
  },
);

const emit = defineEmits<{
  (e: "update:modelValue", qualityKey: string): void;
  (e: "login-required"): void;
  (e: "unlock-required"): void;
}>();

const showPopover = ref(false);

function handleSelect(option: QualityAccessOption) {
  if (!option.enabled && option.badge === "仅下载") return;
  showPopover.value = false;
  if (!option.enabled) {
    if (option.unlockRequired) {
      emit("unlock-required");
    } else {
      emit("login-required");
    }
    return;
  }
  emit("update:modelValue", option.key);
}
</script>

<style scoped lang="scss">
.quality-options-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  user-select: none;
}


.quality-option-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 12px;
  border-radius: var(--radius-control);
  font-size: 13px;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    color 0.18s ease;
  color: var(--color-text-default);

  &:hover {
    background-color: var(--color-bg-hover, rgba(0, 0, 0, 0.06));
  }

  &.is-active {
    color: var(--color-primary);
    font-weight: 700;
  }

  &.is-disabled {
    color: var(--text-muted);

    &:hover {
      background-color: var(--surface-control-hover);
    }
  }

  .option-label {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .option-trailing {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    flex-shrink: 0;
  }

  .option-check {
    flex-shrink: 0;
    color: var(--color-primary);
  }

  .download-only { display: inline-flex; align-items: center; gap: 4px; font-size: 12px; color: var(--text-muted); }

  .access-badge {
    flex-shrink: 0;
    padding: 2px 7px;
    border-radius: 999px;
    background-color: rgba(32, 128, 240, 0.14);
    color: #2080f0;
    font-size: 11px;
    font-weight: 700;
    line-height: 1.2;
    letter-spacing: 0;
  }
}
</style>

<style lang="scss">
.music-quality-popover {
  border: 1px solid var(--color-border-default) !important;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.12) !important;
}
</style>
