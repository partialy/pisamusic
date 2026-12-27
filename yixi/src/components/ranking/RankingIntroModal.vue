<template>
  <AppModal
    :show="show"
    :title="modalTitle"
    :icon="Info"
    :width="520"
    :mask-closable="true"
    @update:show="emit('update:show', $event)"
  >
    <div class="intro-modal-body">
      <div v-if="updateText || playCountText" class="intro-meta-row">
        <span v-if="updateText" class="intro-meta-pill">{{ updateText }}</span>
        <span v-if="playCountText" class="intro-meta-pill">{{ playCountText }}</span>
      </div>
      <div class="intro-content">
        {{ introText }}
      </div>
    </div>

    <template #footer>
      <n-button secondary round @click="emit('update:show', false)">
        <template #icon>
          <n-icon :component="X" />
        </template>
        我知道了
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NIcon } from "naive-ui";
import { Info, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";

const props = withDefaults(
  defineProps<{
    show: boolean;
    title: string;
    intro: string;
    updateText?: string;
    playCountText?: string;
  }>(),
  {
    updateText: "",
    playCountText: "",
  },
);

const emit = defineEmits<{
  (e: "update:show", value: boolean): void;
}>();

const modalTitle = computed(() => (props.title ? `${props.title} · 榜单说明` : "榜单说明"));
const introText = computed(() => props.intro?.trim() || "暂无榜单说明信息。");
</script>

<style scoped lang="scss">
.intro-modal-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  max-height: min(440px, 60vh);
  overflow-y: auto;
}

.intro-meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.intro-meta-pill {
  display: inline-flex;
  align-items: center;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.2;
}

.intro-content {
  font-size: 14px;
  line-height: 1.75;
  color: var(--text-primary);
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
