<template>
  <div v-if="keywords.length > 0" class="hot-section">
    <div class="section-header">
      <div class="header-left">
        <span class="section-bar" />
        <h3 class="section-title">大家正在搜</h3>
      </div>
      <button type="button" class="go-search-btn" @click="router.push('/search')">
        去搜索 ›
      </button>
    </div>

    <div class="hot-chips">
      <button
        v-for="(item, idx) in keywords"
        :key="item.keyword"
        type="button"
        class="hot-chip"
        :class="{ top: idx < 3 }"
        @click="searchKeyword(item.keyword)">
        <span v-if="idx < 3" class="hot-rank">{{ idx + 1 }}</span>
        <span>{{ item.keyword }}</span>
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from "vue-router";
import type { DiscoverHotKeyword } from "@/types/discoverNative";

defineProps<{
  keywords: DiscoverHotKeyword[];
}>();

const router = useRouter();

function searchKeyword(keyword: string) {
  void router.push({
    path: "/search",
    query: {
      key: keyword,
      actionSearch: String(Date.now()),
    },
  });
}
</script>

<style scoped>
.hot-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.section-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.section-bar {
  width: 3.5px;
  height: 15px;
  border-radius: var(--radius-pill);
  background: #f43f5e;
}

.section-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
}

.go-search-btn {
  border: none;
  background: transparent;
  padding: 4px 6px;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.go-search-btn:hover {
  color: var(--text-primary);
}

.hot-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.hot-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 13px;
  border-radius: var(--radius-pill);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  color: var(--text-primary);
  font-size: 12.5px;
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease;
}

.hot-chip:hover {
  background: var(--surface-card-hover);
  border-color: var(--border-strong);
}

.hot-chip.top {
  color: #f43f5e;
  border-color: rgba(244, 63, 94, 0.28);
  background: rgba(244, 63, 94, 0.08);
  font-weight: 600;
}

.hot-rank {
  font-size: 11px;
  font-weight: 700;
}
</style>
