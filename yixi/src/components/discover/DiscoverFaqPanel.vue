<template>
  <section class="discover-faq-panel" aria-label="FAQ 问答">
    <div class="qa-toolbar">
      <div class="qa-search-box">
        <Search :size="15" class="qa-search-icon" />
        <input
          :value="qaStore.keyword"
          type="text"
          class="qa-search-input"
          placeholder="搜索问题"
          autocomplete="off"
          @input="handleKeywordInput"
          @keydown.enter="handleSearchImmediate" />
        <button
          v-if="qaStore.keyword.length > 0"
          type="button"
          class="qa-search-clear"
          aria-label="清除搜索"
          @click="handleClearKeyword">
          <X :size="13" />
        </button>
      </div>

      <n-button secondary class="qa-toolbar-btn" @click="emit('openMine')">
        <span>我的提问</span>
        <span
          v-if="userStore.isLogin && qaStore.hasRepliedMine"
          class="qa-mine-dot"
          aria-hidden="true" />
      </n-button>

      <n-button type="primary" class="qa-toolbar-btn" @click="emit('openAsk')">
        <template #icon>
          <Plus :size="15" />
        </template>
        我要提问
      </n-button>
    </div>

    <div v-if="qaStore.listLoading && qaStore.items.length === 0" class="qa-state-box">
      <n-spin size="medium" />
      <span>正在加载问答列表…</span>
    </div>

    <div v-else-if="qaStore.listError && qaStore.items.length === 0" class="qa-state-box">
      <span>{{ qaStore.listError }}</span>
      <n-button size="small" secondary @click="qaStore.loadPublicList({ reset: true })">重试</n-button>
    </div>

    <div v-else-if="qaStore.items.length === 0" class="qa-empty-card">
      {{ qaStore.keyword.trim() ? "未找到相关问题" : "暂无公开问答" }}
    </div>

    <div v-else class="qa-list">
      <article
        v-for="item in qaStore.items"
        :key="item.id"
        class="qa-card"
        :class="{ active: qaStore.detailOpen && qaStore.activeQaId === item.id }"
        @click="emit('openDetail', item.id)">
        <div class="qa-card-left">
          <span v-if="item.isOfficial" class="qa-tag official">官方</span>
          <span v-else-if="item.askerName" class="qa-asker">{{ item.askerName }}</span>
          <span class="qa-card-title">{{ item.title }}</span>
        </div>

        <div class="qa-card-right">
          <span
            v-if="item.permission === 'commentable' && item.commentCount > 0"
            class="qa-stat">
            <MessageSquare :size="13" />
            {{ item.commentCount }}
          </span>
          <span class="qa-date">{{ formatQaDate(item.answeredAt || item.updatedAt) }}</span>
        </div>
      </article>
    </div>

    <div v-if="qaStore.hasMore" class="qa-load-more">
      <n-button
        size="small"
        secondary
        :loading="qaStore.listLoadingMore"
        @click="qaStore.loadMorePublicList()">
        加载更多
      </n-button>
    </div>
  </section>
</template>

<script setup lang="ts">
import { onBeforeUnmount } from "vue";
import { NButton, NSpin } from "naive-ui";
import { MessageSquare, Plus, Search, X } from "lucide-vue-next";
import { useQaStore, useUserStore } from "@/store";
import { formatQaDate } from "@/utils/qaContent";

defineOptions({ name: "DiscoverFaqPanel" });

const emit = defineEmits<{
  openDetail: [qaId: string];
  openMine: [];
  openAsk: [];
}>();

const qaStore = useQaStore();
const userStore = useUserStore();

let searchTimer: number | null = null;

function clearSearchTimer() {
  if (searchTimer !== null) {
    window.clearTimeout(searchTimer);
    searchTimer = null;
  }
}

function handleKeywordInput(event: Event) {
  const value = (event.target as HTMLInputElement).value;
  qaStore.setKeyword(value);
  clearSearchTimer();
  searchTimer = window.setTimeout(() => {
    void qaStore.loadPublicList({ reset: true });
  }, 260);
}

function handleSearchImmediate() {
  clearSearchTimer();
  void qaStore.loadPublicList({ reset: true });
}

function handleClearKeyword() {
  clearSearchTimer();
  qaStore.setKeyword("");
  void qaStore.loadPublicList({ reset: true });
}

onBeforeUnmount(() => {
  clearSearchTimer();
});
</script>

<style scoped>
.discover-faq-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.qa-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.qa-search-box {
  flex: 1 1 280px;
  height: 36px;
  border-radius: 999px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  padding: 0 12px 0 14px;
  display: flex;
  align-items: center;
  gap: 8px;
  transition: border-color 0.16s ease, box-shadow 0.16s ease, background-color 0.16s ease;
}

.qa-search-box:focus-within {
  border-color: var(--color-primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--color-primary) 16%, transparent);
  background: var(--surface-elevated, var(--surface-card-hover));
}

.qa-search-icon {
  color: var(--text-tertiary, var(--text-secondary));
  flex-shrink: 0;
}

.qa-search-input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  font-size: 13.5px;
  color: var(--text-primary);
  user-select: text;
}

.qa-search-input::placeholder {
  color: var(--text-tertiary, var(--text-secondary));
}

.qa-search-clear {
  width: 20px;
  height: 20px;
  border-radius: 999px;
  border: none;
  background: var(--surface-muted, var(--surface-input));
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  flex-shrink: 0;
}

.qa-search-clear:hover {
  color: var(--text-primary);
}

.qa-toolbar-btn {
  height: 36px;
  border-radius: var(--radius-control);
  font-weight: 600;
}

.qa-mine-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: #10b981;
  margin-left: 6px;
  flex-shrink: 0;
}

.qa-state-box {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 64px 0;
  color: var(--text-secondary);
  font-size: 13px;
}

.qa-empty-card {
  padding: 48px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  text-align: center;
  font-size: 13.5px;
  color: var(--text-secondary);
}

.qa-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.qa-card {
  padding: 15px 18px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  transition: background-color 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}

.qa-card:hover {
  background: var(--surface-card-hover);
  border-color: var(--border-strong);
}

.qa-card.active {
  border-color: var(--color-primary);
  background: var(--surface-card-hover);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--color-primary) 14%, transparent);
}

.qa-card-left {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 9px;
}

.qa-tag.official {
  font-size: 11px;
  font-weight: 700;
  padding: 1.5px 6.5px;
  border-radius: 5px;
  line-height: 1.4;
  flex-shrink: 0;
  background: color-mix(in srgb, var(--color-primary) 13%, transparent);
  color: var(--color-primary);
}

.qa-asker {
  font-size: 12px;
  color: var(--text-secondary);
  flex-shrink: 0;
  max-width: 110px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.qa-card-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  line-height: 1.45;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.qa-card-right {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-shrink: 0;
  font-size: 12px;
  color: var(--text-tertiary, var(--text-secondary));
  font-variant-numeric: tabular-nums;
}

.qa-stat {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.qa-date {
  white-space: nowrap;
}

.qa-load-more {
  display: flex;
  justify-content: center;
  padding-top: 4px;
}
</style>
