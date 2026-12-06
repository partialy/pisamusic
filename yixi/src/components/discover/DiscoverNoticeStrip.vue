<template>
  <div v-if="visibleNotices.length > 0" class="notice-strip-list">
    <div
      v-for="notice in visibleNotices"
      :key="notice.id"
      class="notice-row"
      :class="{ clickable: Boolean(notice.action) }"
      @click="handleNoticeClick(notice)">
      <span class="notice-badge" :class="`tone-${resolveTone(notice.tone)}`">
        {{ notice.badge || "公告" }}
      </span>
      <span class="notice-title">{{ notice.title }}</span>
      <ChevronRight v-if="notice.action" :size="14" class="notice-arrow" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { useRouter } from "vue-router";
import { ChevronRight } from "lucide-vue-next";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { parseBinding, selectAction } from "@/action/protocol";
import type { DiscoverNotice } from "@/types/discoverNative";

const props = defineProps<{
  notices: DiscoverNotice[];
}>();

const router = useRouter();
const visibleNotices = computed(() => props.notices.slice(0, 2));

function resolveTone(tone: string): string {
  if (tone === "warn" || tone === "amber") return "amber";
  if (tone === "emerald") return "emerald";
  if (tone === "rose") return "rose";
  if (tone === "violet") return "violet";
  return "sky";
}

async function handleNoticeClick(notice: DiscoverNotice) {
  if (!notice.action) return;
  try {
    const uri = selectAction(parseBinding(notice.action), "desktop");
    const res = await executeDesktopAction(uri, router);
    if (!res.success && res.message) {
      window.$message?.warning?.(res.message);
    }
  } catch (err) {
    window.$message?.warning?.(err instanceof Error ? err.message : "暂无法执行该操作");
  }
}
</script>

<style scoped>
.notice-strip-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.notice-row {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 40px;
  padding: 0 14px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  transition: background-color 0.2s ease, border-color 0.2s ease;
}

.notice-row.clickable {
  cursor: pointer;
}

.notice-row.clickable:hover {
  background: var(--surface-card-hover);
  border-color: var(--border-strong);
}

.notice-badge {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: 11px;
  font-weight: 700;
}

.tone-sky {
  background: rgba(14, 165, 233, 0.14);
  color: #0ea5e9;
}

.tone-amber {
  background: rgba(245, 158, 11, 0.14);
  color: #f59e0b;
}

.tone-emerald {
  background: rgba(16, 185, 129, 0.14);
  color: #10b981;
}

.tone-rose {
  background: rgba(244, 63, 94, 0.14);
  color: #f43f5e;
}

.tone-violet {
  background: rgba(139, 92, 246, 0.14);
  color: #8b5cf6;
}

.notice-title {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 13px;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.notice-arrow {
  flex-shrink: 0;
  color: var(--text-tertiary);
}
</style>
