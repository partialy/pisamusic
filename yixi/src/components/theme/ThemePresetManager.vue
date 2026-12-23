<template>
  <div class="preset-manager">
    <div class="pm-header">
      <div class="pm-info">
        <div class="pm-title-row">
          <span :data-setting-id="dataSettingId" class="pm-title">个人混搭套装</span>
          <span class="pm-count-badge" :class="{ full: isFull }">
            {{ presets.length }} / {{ maxCount }}
          </span>
        </div>
        <div class="pm-desc">
          将当前所有模块槽位与细项参数打包保存，支持自定义命名、覆盖更新与一键切换。
        </div>
      </div>
      <n-button secondary size="small" @click="emit('reset')">恢复默认</n-button>
    </div>

    <div class="pm-create-row">
      <n-input
        v-model:value="draftName"
        class="pm-create-input"
        size="small"
        clearable
        :maxlength="32"
        :disabled="isFull"
        :placeholder="isFull ? `已达 ${maxCount} 套上限，可先覆盖或删除现有套装` : placeholder"
        @keydown="handleCreateKeydown"
      />
      <n-button
        type="primary"
        size="small"
        class="pm-save-btn"
        :disabled="isFull"
        @click="handleSave"
      >
        <template #icon>
          <n-icon :size="14"><Plus /></n-icon>
        </template>
        保存为新套装
      </n-button>
    </div>

    <div v-if="presets.length" class="pm-list">
      <div
        v-for="item in presets"
        :key="item.id"
        class="pm-item"
        :class="{ active: activePresetId === item.id, editing: editingId === item.id }"
      >
        <template v-if="editingId === item.id">
          <span class="pm-dot" :style="{ background: item.slots.tint }" />
          <n-input
            ref="renameInputRef"
            v-model:value="editingName"
            size="tiny"
            :maxlength="32"
            placeholder="输入新名称"
            class="pm-rename-input"
            @keydown="(e: KeyboardEvent) => handleRenameKeydown(e, item.id)"
          />
          <div class="pm-item-actions">
            <button
              type="button"
              class="pm-icon-btn confirm"
              title="确定重命名"
              :disabled="!editingName.trim()"
              @mousedown.prevent
              @click="commitRename(item.id)"
            >
              <n-icon :size="13"><Check /></n-icon>
            </button>
            <button
              type="button"
              class="pm-icon-btn"
              title="取消"
              @mousedown.prevent
              @click="cancelRename"
            >
              <n-icon :size="14"><X /></n-icon>
            </button>
          </div>
        </template>
        <template v-else>
          <button
            type="button"
            class="pm-apply-btn"
            :title="`应用套装「${item.name}」`"
            @click="emit('apply', item.id)"
          >
            <span class="pm-dot" :style="{ background: item.slots.tint }" />
            <span class="pm-name">{{ item.name }}</span>
            <span v-if="activePresetId === item.id" class="pm-active-tag">当前</span>
          </button>
          <div class="pm-item-actions">
            <button
              type="button"
              class="pm-icon-btn"
              title="用当前配置覆盖更新此套装"
              @click="handleOverwrite(item)"
            >
              <n-icon :size="13"><RefreshCw /></n-icon>
            </button>
            <button
              type="button"
              class="pm-icon-btn"
              title="重命名"
              @mousedown.prevent
              @click="startRename(item)"
            >
              <n-icon :size="13"><Pencil /></n-icon>
            </button>
            <button
              type="button"
              class="pm-icon-btn danger"
              title="删除"
              @click="emit('delete', item.id)"
            >
              <n-icon :size="14"><X /></n-icon>
            </button>
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { NButton, NIcon, NInput } from "naive-ui";
import { Check, Pencil, Plus, RefreshCw, X } from "lucide-vue-next";

export interface ThemePresetSummary {
  id: string;
  name: string;
  slots: { tint: string };
}

const props = withDefaults(
  defineProps<{
    presets: readonly ThemePresetSummary[];
    activePresetId: string;
    maxCount?: number;
    placeholder?: string;
    dataSettingId?: string;
  }>(),
  {
    maxCount: 12,
    placeholder: "输入套装名称（留空自动生成）",
    dataSettingId: undefined,
  }
);

const emit = defineEmits<{
  (e: "save", name: string): void;
  (e: "apply", id: string): void;
  (e: "overwrite", id: string): void;
  (e: "rename", id: string, name: string): void;
  (e: "delete", id: string): void;
  (e: "reset"): void;
}>();

const draftName = ref("");
const editingId = ref<string | null>(null);
const editingName = ref("");
const renameInputRef = ref<InstanceType<typeof NInput>[] | InstanceType<typeof NInput> | null>(null);

const isFull = computed(() => props.presets.length >= props.maxCount);

function handleCreateKeydown(event: KeyboardEvent) {
  if (event.key !== "Enter" || event.isComposing) return;
  event.preventDefault();
  handleSave();
}

function handleSave() {
  if (isFull.value) return;
  const name = draftName.value.trim();
  draftName.value = "";
  emit("save", name);
  window.$message?.success("已保存为新套装");
}

function handleOverwrite(item: ThemePresetSummary) {
  emit("overwrite", item.id);
  window.$message?.success(`已用当前配置覆盖「${item.name}」`);
}

function startRename(item: ThemePresetSummary) {
  editingId.value = item.id;
  editingName.value = item.name;
  void nextTick(() => {
    const focusInput = () => {
      const target = Array.isArray(renameInputRef.value)
        ? renameInputRef.value[0]
        : renameInputRef.value;
      target?.focus?.();
      target?.select?.();
    };
    focusInput();
    if (typeof requestAnimationFrame !== "undefined") {
      requestAnimationFrame(focusInput);
    }
  });
}

function handleRenameKeydown(event: KeyboardEvent, id: string) {
  if (event.isComposing) return;
  if (event.key === "Enter") {
    event.preventDefault();
    event.stopPropagation();
    commitRename(id);
  } else if (event.key === "Escape") {
    event.preventDefault();
    event.stopPropagation();
    cancelRename();
  }
}

function commitRename(id: string) {
  if (editingId.value !== id) return;
  const trimmed = editingName.value.trim();
  if (!trimmed) return;
  editingId.value = null;
  emit("rename", id, trimmed);
  window.$message?.success(`已重命名为「${trimmed}」`);
}

function cancelRename() {
  editingId.value = null;
}
</script>

<style scoped lang="scss">
.preset-manager {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
  -webkit-app-region: no-drag;
}

.pm-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.pm-info {
  min-width: 0;
  flex: 1;
}

.pm-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pm-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.pm-count-badge {
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  color: var(--text-secondary);

  &.full {
    color: #f59e0b;
    border-color: rgba(245, 158, 11, 0.4);
  }
}

.pm-desc {
  margin-top: 2px;
  font-size: 12px;
  color: var(--text-secondary);
}

.pm-create-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pm-create-input {
  flex: 1;
  min-width: 0;
}

.pm-save-btn {
  flex-shrink: 0;
}

.pm-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.pm-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 6px 3px 10px;
  border-radius: 999px;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  transition: border-color 0.18s ease, background-color 0.18s ease;

  &:hover {
    background: var(--surface-control-hover);
  }

  &.active,
  &.editing {
    border-color: var(--color-primary);
    background: var(--surface-control-active);
  }
}

.pm-apply-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 4px 2px 0;
  border: none;
  background: transparent;
  color: var(--text-primary);
  font-size: 12px;
  cursor: pointer;
}

.pm-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}

.pm-name {
  max-width: 160px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.pm-active-tag {
  font-size: 10.5px;
  font-weight: 600;
  padding: 0 5px;
  border-radius: 999px;
  color: var(--color-primary);
  background: color-mix(in srgb, var(--color-primary) 16%, transparent);
}

.pm-item-actions {
  display: inline-flex;
  align-items: center;
  gap: 1px;
}

.pm-icon-btn {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: none;
  background: transparent;
  color: var(--text-tertiary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: color 0.15s ease, background-color 0.15s ease;

  &:hover:not(:disabled) {
    color: var(--text-primary);
    background: rgba(255, 255, 255, 0.1);
  }

  &:disabled {
    opacity: 0.4;
    cursor: not-allowed;
  }

  &.confirm:hover:not(:disabled) {
    color: var(--color-primary);
  }

  &.danger:hover:not(:disabled) {
    color: #f87171;
  }
}

.pm-rename-input {
  width: 148px;
}
</style>
