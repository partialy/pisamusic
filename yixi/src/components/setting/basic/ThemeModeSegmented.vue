<template>
  <AppSegmentedControl :model-value="modelValue" label="主题模式" :options="options" @update:model-value="emit('update:modelValue', $event)" />
</template>
<script setup lang="ts">
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import { Monitor, Moon, Sun } from "lucide-vue-next";
import type { ThemeMode } from "@/store/theme";

defineProps<{
  modelValue: ThemeMode;
}>();

const emit = defineEmits<{
  "update:modelValue": [value: ThemeMode];
}>();

const options: { value: ThemeMode; label: string; icon: typeof Sun }[] = [
  { value: "light", label: "浅色", icon: Sun },
  { value: "dark", label: "深色", icon: Moon },
  { value: "system", label: "跟随系统", icon: Monitor },
];
</script>
