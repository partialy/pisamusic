<template>
  <AppModal
    :show="show"
    title="活动规则"
    :icon="BookOpen"
    :width="560"
    :mask-closable="true"
    @update:show="emit('update:show', $event)"
  >
    <div class="rules-body">
      <p v-if="rulesText?.trim()" class="rules-content">{{ rulesText }}</p>
      <p v-else class="rules-empty">暂无活动规则说明，请稍后刷新查看。</p>
    </div>
    <template #footer>
      <n-button type="primary" @click="emit('update:show', false)">
        <template #icon><n-icon :component="Check" /></template>
        我知道了
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { NButton, NIcon } from "naive-ui";
import { BookOpen, Check } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";

defineOptions({ name: "FireflyRulesModal" });

defineProps<{
  show: boolean;
  rulesText?: string;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
}>();
</script>

<style scoped lang="scss">
.rules-body {
  max-height: 60vh;
  overflow-y: auto;
  padding: 14px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
}

.rules-content {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: 13px;
  line-height: 1.75;
  color: var(--text-primary);
}

.rules-empty {
  margin: 0;
  font-size: 13px;
  color: var(--text-secondary);
  text-align: center;
  padding: 20px 0;
}
</style>
