<template>
  <n-drawer
    :show="qaStore.askDrawerOpen"
    :width="500"
    placement="right"
    :close-on-esc="true"
    :mask-closable="true"
    @update:show="handleVisibleChange">
    <div class="qa-drawer-shell">
      <header class="qa-drawer-head">
        <div class="qa-drawer-head-row">
          <h3 class="qa-drawer-title">我要提问</h3>
          <button
            type="button"
            class="qa-drawer-close"
            aria-label="关闭"
            @click="qaStore.closeAskDrawer()">
            <X :size="18" />
          </button>
        </div>
      </header>

      <div class="qa-drawer-body">
        <div class="qa-field">
          <label class="qa-field-label" for="qa-ask-title">
            <span>问题标题</span>
            <span>{{ qaStore.askTitleDraft.length }}/80</span>
          </label>
          <input
            id="qa-ask-title"
            :value="qaStore.askTitleDraft"
            type="text"
            maxlength="80"
            class="qa-field-input"
            placeholder="输入你的问题"
            :disabled="qaStore.askSubmitting"
            @input="qaStore.setAskDraft(($event.target as HTMLInputElement).value, qaStore.askDescDraft)" />
        </div>

        <div class="qa-field">
          <label class="qa-field-label" for="qa-ask-desc">
            <span>补充说明（选填）</span>
            <span>{{ qaStore.askDescDraft.length }}/400</span>
          </label>
          <textarea
            id="qa-ask-desc"
            :value="qaStore.askDescDraft"
            maxlength="400"
            class="qa-field-textarea"
            placeholder="可补充具体场景或遇到的问题"
            :disabled="qaStore.askSubmitting"
            @input="qaStore.setAskDraft(qaStore.askTitleDraft, ($event.target as HTMLTextAreaElement).value)" />
        </div>
      </div>

      <footer class="qa-drawer-foot">
        <n-button secondary :disabled="qaStore.askSubmitting" @click="qaStore.closeAskDrawer()">
          取消
        </n-button>
        <n-button
          type="primary"
          :loading="qaStore.askSubmitting"
          :disabled="!qaStore.askTitleDraft.trim()"
          @click="handleSubmit">
          提交
        </n-button>
      </footer>
    </div>
  </n-drawer>
</template>

<script setup lang="ts">
import { NButton, NDrawer } from "naive-ui";
import { X } from "lucide-vue-next";
import { useQaStore } from "@/store";

defineOptions({ name: "QaAskDrawer" });

const qaStore = useQaStore();

function handleVisibleChange(visible: boolean) {
  if (!visible) qaStore.closeAskDrawer();
}

async function handleSubmit() {
  const created = await qaStore.submitQuestion();
  if (created) {
    window.$message?.success?.("提问已提交");
  }
}
</script>

<style scoped>
.qa-drawer-shell {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--surface-elevated, var(--surface-card));
  color: var(--text-primary);
}

.qa-drawer-head {
  padding: 20px 22px 15px;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.qa-drawer-head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.qa-drawer-title {
  margin: 0;
  font-size: 17px;
  font-weight: 800;
  color: var(--text-primary);
}

.qa-drawer-close {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  border: none;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.qa-drawer-close:hover {
  background: var(--surface-muted, var(--surface-input));
  color: var(--text-primary);
}

.qa-drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 20px 22px 28px;
}

.qa-field {
  margin-bottom: 16px;
}

.qa-field-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-secondary);
  margin-bottom: 7px;
}

.qa-field-input,
.qa-field-textarea {
  width: 100%;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  padding: 10px 13px;
  font: inherit;
  font-size: 13.5px;
  color: var(--text-primary);
  outline: none;
  box-sizing: border-box;
  user-select: text;
}

.qa-field-input:focus,
.qa-field-textarea:focus {
  border-color: var(--color-primary);
}

.qa-field-textarea {
  min-height: 150px;
  resize: vertical;
  line-height: 1.6;
}

.qa-drawer-foot {
  flex-shrink: 0;
  padding: 12px 20px 16px;
  border-top: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}
</style>
