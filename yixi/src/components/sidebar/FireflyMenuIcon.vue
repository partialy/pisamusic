<template>
  <SidebarDynamicIcon v-if="item && item.iconType !== 'default' && item.iconType !== 'none'"
    :icon-type="item.iconType" :icon-value="item.iconValue" :icon-color="item.iconColor" :size="size" />
  <n-icon v-else-if="item?.iconType !== 'none' || fallbackOnNone" :component="Sparkles" :size="size"
    :style="item?.iconColor ? { color: item.iconColor } : undefined" />
</template>
<script setup lang="ts">
import { computed } from "vue";
import { NIcon } from "naive-ui";
import { Sparkles } from "lucide-vue-next";
import SidebarDynamicIcon from "./SidebarDynamicIcon.vue";
import { useSidebarMenuStore } from "@/store";
withDefaults(defineProps<{ size?: number; fallbackOnNone?: boolean }>(), { size: 18, fallbackOnNone: false });
const store = useSidebarMenuStore();
const item = computed(() => store.fireflyBuiltinItem);
</script>
