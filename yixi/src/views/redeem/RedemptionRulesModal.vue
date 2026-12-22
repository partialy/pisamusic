<template>
  <AppModal :show="show" title="兑换说明" :icon="BookOpen" :width="480"
    @update:show="emit('update:show', $event)" @after-leave="emit('afterLeave')">
    <div class="rules-body">
      <p v-if="loading">正在加载…</p>
      <p v-else-if="error">规则加载失败 <n-button text @click="load">重试</n-button></p>
      <p v-else-if="!rules.length">暂无兑换规则</p>
      <p v-for="(line, i) in rules" :key="i">{{ line }}</p>
    </div>
    <template #footer><n-button round @click="emit('update:show', false)">关闭</n-button></template>
  </AppModal>
</template>
<script setup lang="ts">
import { ref, watch, onBeforeUnmount } from "vue";
import { NButton } from "naive-ui";
import { BookOpen } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { redemptionRuleLines } from "@/utils/redemptionRules";
import electronAPI from "@/utils/electron";
const props = defineProps<{ show: boolean }>();
const emit = defineEmits<{ "update:show": [boolean]; afterLeave: [] }>();
const rules = ref<string[]>([]);
const loading = ref(false);
const error = ref(false);
let generation = 0;
async function load() {
  if (!props.show || loading.value) return;
  const request = ++generation;
  loading.value = true;
  error.value = false;
  try {
    const raw = await electronAPI.getRedeemRule();
    if (request === generation && props.show) rules.value = redemptionRuleLines(raw);
  } catch { if (request === generation && props.show) error.value = true; }
  finally { if (request === generation) loading.value = false; }
}
watch(() => props.show, show => {
  generation++;
  if (show) { rules.value = []; loading.value = false; error.value = false; void load(); }
});
onBeforeUnmount(() => { generation++; });
</script>
<style scoped>
.rules-body { max-height: min(420px, 55vh); overflow-y: auto; color: var(--text-secondary); font-size: 14px; line-height: 1.6; }
.rules-body p { margin: 0 0 8px; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
