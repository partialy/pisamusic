<template>
  <n-popover
    v-model:show="showPopover"
    :disabled="disabled"
    :placement="placement"
    :z-index="zIndex"
    trigger="click"
    show-arrow
    style="padding: 6px; border-radius: var(--radius-control); min-width: 140px; overflow: hidden;"
    class="player-more-actions-popover"
  >
    <template #trigger>
      <slot :active="hasActiveMode" />
    </template>
    <div
      class="more-actions-list"
      role="menu"
      @wheel.prevent.stop
    >
      <div
        v-for="option in options"
        :key="option.key"
        class="more-action-item"
        :class="{
          'is-active': option.active,
          'is-disabled': option.disabled,
        }"
        role="menuitemcheckbox"
        :aria-checked="option.active"
        :aria-disabled="option.disabled"
        @click="handleSelect(option.key)"
      >
        <div class="option-content">
          <n-icon :component="option.icon" class="option-icon" :size="18" />
          <span class="option-label" :title="option.label">{{ option.label }}</span>
        </div>
        <n-icon
          v-if="option.active"
          :component="Check"
          class="option-check"
          :size="16"
        />
      </div>
    </div>
  </n-popover>
</template>

<script setup lang="ts">
import { computed, ref, type Component } from "vue";
import { NIcon, NPopover } from "naive-ui";
import { Check, Download, Headphones, Radio } from "lucide-vue-next";
import { useActionDialogs } from "@/action/actionDialogs";
import { useLanLinkStore, useListenTogetherStore } from "@/store";

type MoreActionKey = "download" | "listen-together" | "lan-link";

interface MoreActionOption {
  key: MoreActionKey;
  label: string;
  icon: Component;
  active: boolean;
  disabled: boolean;
}

const props = withDefaults(
  defineProps<{
    canDownload?: boolean;
    placement?: "top" | "bottom" | "top-start" | "top-end" | "bottom-start" | "bottom-end";
    disabled?: boolean;
    zIndex?: number;
  }>(),
  {
    canDownload: false,
    placement: "top",
    disabled: false,
    zIndex: 3500,
  },
);

const emit = defineEmits<{
  (e: "download"): void;
}>();

const showPopover = ref(false);
const actionDialogs = useActionDialogs();
const listenTogether = useListenTogetherStore();
const lanLink = useLanLinkStore();

const listenTogetherUnavailable = computed(
  () => !listenTogether.onlineServiceAvailable && !listenTogether.enabled,
);

const hasActiveMode = computed(() => listenTogether.enabled || lanLink.isActive);

const options = computed<MoreActionOption[]>(() => [
  {
    key: "download",
    label: "下载",
    icon: Download,
    active: false,
    disabled: !props.canDownload,
  },
  {
    key: "listen-together",
    label: "一起听",
    icon: Headphones,
    active: listenTogether.enabled,
    disabled: listenTogetherUnavailable.value,
  },
  {
    key: "lan-link",
    label: "内网组播",
    icon: Radio,
    active: lanLink.isActive,
    disabled: false,
  },
]);

function handleSelect(key: MoreActionKey): void {
  if (key === "download") {
    if (!props.canDownload) return;
    showPopover.value = false;
    emit("download");
    return;
  }
  if (key === "listen-together") {
    if (listenTogetherUnavailable.value) {
      window.$message?.warning?.("在线服务不可用，一起听暂不可用");
      return;
    }
    showPopover.value = false;
    actionDialogs.openListenTogether();
    return;
  }
  showPopover.value = false;
  actionDialogs.openLanLink();
}
</script>

<style scoped lang="scss">
.more-actions-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  user-select: none;
  overflow: hidden;
  overscroll-behavior: contain;
}

.more-action-item {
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

  &:hover:not(.is-disabled) {
    background-color: var(--color-bg-hover, rgba(0, 0, 0, 0.06));
  }

  &.is-active {
    color: var(--color-primary);
    font-weight: 700;
  }

  &.is-disabled {
    opacity: 0.45;
    cursor: not-allowed;
  }

  .option-content {
    display: flex;
    align-items: center;
    gap: 8px;
    min-width: 0;
  }

  .option-icon {
    flex-shrink: 0;
    font-size: 18px;
  }

  .option-label {
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .option-check {
    flex-shrink: 0;
    color: var(--color-primary);
  }
}
</style>

<style lang="scss">
.player-more-actions-popover {
  overflow: hidden !important;
  scrollbar-width: none !important;
  -ms-overflow-style: none !important;

  &::-webkit-scrollbar {
    display: none !important;
    width: 0 !important;
    height: 0 !important;
  }
}
</style>
