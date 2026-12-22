<template>
  <n-dropdown trigger="click" placement="bottom-start" :options="options" :disabled="disabled" @select="select">
    <n-button round quaternary :disabled="disabled" :title="'排序方式，当前为' + librarySortLabels[mode]">
      <template #icon><n-icon :component="ArrowUpDown" /></template>
      {{ mode === "default" ? "排序" : librarySortLabels[mode] }}
    </n-button>
  </n-dropdown>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NDropdown, NIcon } from "naive-ui";
import { ArrowUpDown } from "lucide-vue-next";
import { isLibrarySortMode, librarySortLabels, type LibrarySortMode } from "@/utils/librarySort";

const props = defineProps<{ mode: LibrarySortMode; disabled: boolean; hideManual?: boolean }>();
const emit = defineEmits<{ select: [mode: LibrarySortMode] }>();
const options = computed(() =>
  Object.entries(librarySortLabels)
    .filter(([key]) => !(props.hideManual && key === "manual"))
    .map(([key, label]) => ({
      key,
      label: props.mode === key ? "✓ " + label : label,
    })),
);
function select(key: string) {
  if (isLibrarySortMode(key)) emit("select", key);
}
</script>
