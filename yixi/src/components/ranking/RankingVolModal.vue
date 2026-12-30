<template>
  <AppModal
    :show="show"
    :title="modalTitle"
    :icon="History"
    :width="520"
    :mask-closable="true"
    @update:show="emit('update:show', $event)"
  >
    <div class="vol-modal-body">
      <div v-if="loading" class="vol-loading">
        <n-spin size="medium" />
        <span>正在加载历史期数…</span>
      </div>
      <div v-else-if="options.length" class="vol-grid">
        <button
          v-for="option in options"
          :key="option.volId"
          type="button"
          class="vol-item"
          :class="{ 'is-active': isSelected(option) }"
          @click="handleSelect(option)"
        >
          <span class="vol-label">{{ option.label }}</span>
          <span v-if="option.publishTime && option.publishTime !== option.label" class="vol-date">
            {{ option.publishTime }}
          </span>
        </button>
      </div>
      <n-empty v-else description="暂无可选期数" class="vol-empty" />
    </div>

    <template #footer>
      <n-button secondary round @click="emit('update:show', false)">
        <template #icon>
          <n-icon :component="X" />
        </template>
        关闭
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NEmpty, NIcon, NSpin } from "naive-ui";
import { History, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import type { RankingVolOption } from "@/types/ranking";

const props = withDefaults(
  defineProps<{
    show: boolean;
    loading?: boolean;
    options: RankingVolOption[];
    selectedVolId?: number;
    title?: string;
  }>(),
  {
    loading: false,
    selectedVolId: undefined,
    title: "",
  },
);

const emit = defineEmits<{
  (e: "update:show", value: boolean): void;
  (e: "select", option: RankingVolOption): void;
}>();

const modalTitle = computed(() => (props.title ? `选择期数 · ${props.title}` : "选择榜单期数"));

function isSelected(option: RankingVolOption): boolean {
  return props.selectedVolId !== undefined && Number(option.volId) === Number(props.selectedVolId);
}

function handleSelect(option: RankingVolOption) {
  emit("select", option);
  emit("update:show", false);
}
</script>

<style scoped lang="scss">
.vol-modal-body {
  min-height: 160px;
  max-height: min(420px, 60vh);
  overflow-y: auto;
  padding-right: 2px;
}

.vol-loading {
  min-height: 160px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--text-secondary);
  font-size: 13px;
}

.vol-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(136px, 1fr));
  gap: 10px;
}

.vol-item {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  min-width: 0;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    color 0.18s ease;

  &:hover {
    background: var(--surface-row-hover);
    border-color: var(--border-strong);
  }

  &.is-active {
    background: var(--surface-row-playing);
    border-color: var(--border-row-playing);
    color: var(--text-accent);
  }
}

.vol-label {
  width: 100%;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vol-date {
  width: 100%;
  font-size: 12px;
  line-height: 1.25;
  color: var(--text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vol-empty {
  padding: 28px 0;
}
</style>
