<template>
  <AppModal
    :show="show"
    :title="modalTitle"
    :icon="FileCode2"
    :width="740"
    :mask-closable="true"
    @update:show="(val) => emit('update:show', val)"
    @after-leave="emit('afterLeave')"
  >
    <div class="cs-code-meta">
      <span>只读查看，不会执行脚本</span>
      <span class="cs-code-stats">{{ lineCount }} 行 · {{ formattedSize }}</span>
    </div>

    <div class="cs-code-box">
      <pre class="cs-code-pre">{{ code }}</pre>
    </div>

    <template #footer>
      <n-button secondary @click="copyCode">
        <template #icon><Copy :size="15" /></template>
        复制源码
      </n-button>
      <n-button type="primary" @click="emit('update:show', false)">
        <template #icon><X :size="15" /></template>
        关闭
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton } from "naive-ui";
import { Copy, FileCode2, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { formatScriptBytes } from "@/types/customSource";

const props = defineProps<{
  show: boolean;
  sourceName: string;
  code: string;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
  (event: "afterLeave"): void;
}>();

const modalTitle = computed(() =>
  props.sourceName ? `查看源码 · ${props.sourceName}` : "查看源码"
);

const lineCount = computed(() => (props.code ? props.code.split(/\r?\n/).length : 0));
const formattedSize = computed(() =>
  formatScriptBytes(new TextEncoder().encode(props.code || "").length)
);

async function copyCode() {
  try {
    await navigator.clipboard.writeText(props.code);
    window.$message?.success("源码已复制");
  } catch {
    window.$message?.error("复制失败，请手动选中复制");
  }
}
</script>

<style scoped lang="scss">
.cs-code-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  color: var(--text-secondary);
  font-size: 12px;
}

.cs-code-stats {
  font-variant-numeric: tabular-nums;
  color: var(--text-tertiary);
}

.cs-code-box {
  max-height: min(62vh, 520px);
  overflow: auto;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  padding: 14px;
}

.cs-code-pre {
  margin: 0;
  color: var(--text-primary);
  font-family: Consolas, "Cascadia Mono", "Courier New", monospace;
  font-size: 12px;
  line-height: 1.55;
  white-space: pre;
  word-break: normal;
  user-select: text;
}
</style>
