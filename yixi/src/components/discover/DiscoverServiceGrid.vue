<template>
  <div v-if="entries.length > 0" class="service-section">
    <div class="section-header">
      <span class="section-bar" />
      <h3 class="section-title">服务与常用入口</h3>
    </div>

    <div class="service-grid">
      <button
        v-for="entry in visibleEntries"
        :key="entry.id"
        type="button"
        class="service-card"
        @click="handleClick(entry)">
        <div class="service-icon" :class="`tone-${entry.tone || 'sky'}`">
          <component :is="resolveIcon(entry.icon)" :size="18" />
        </div>
        <div class="service-text">
          <div class="service-title">{{ entry.title }}</div>
          <div v-if="entry.subtitle" class="service-sub">{{ entry.subtitle }}</div>
        </div>
        <span v-if="discoverStore.shouldShowServiceBadge(entry)" class="service-dot" />
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, type Component } from "vue";
import { useRouter } from "vue-router";
import {
  CloudUpload,
  Compass,
  Download,
  Gift,
  Headphones,
  MessageSquareText,
  Sparkles,
  Star,
  Ticket,
} from "lucide-vue-next";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { parseBinding, selectAction } from "@/action/protocol";
import { useDiscoverStore } from "@/store/discover";
import type { DiscoverServiceEntry } from "@/types/discoverNative";

const props = defineProps<{
  entries: DiscoverServiceEntry[];
}>();

const router = useRouter();
const discoverStore = useDiscoverStore();
const visibleEntries = computed(() => props.entries.slice(0, 4));

const ICON_MAP: Record<string, Component> = {
  download: Download,
  upload: CloudUpload,
  chat: MessageSquareText,
  star: Star,
  headphones: Headphones,
  compass: Compass,
  ticket: Ticket,
  gift: Gift,
};

function resolveIcon(key: string): Component {
  return ICON_MAP[key] ?? Sparkles;
}

async function handleClick(entry: DiscoverServiceEntry) {
  await discoverStore.markServiceBadgeClicked(entry);
  if (!entry.action) return;
  try {
    const uri = selectAction(parseBinding(entry.action), "desktop");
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
.service-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.section-header {
  display: flex;
  align-items: center;
  gap: 8px;
}

.section-bar {
  width: 3.5px;
  height: 15px;
  border-radius: var(--radius-pill);
  background: #0ea5e9;
}

.section-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
}

.service-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

@media (max-width: 860px) {
  .service-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.service-card {
  position: relative;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 13px 14px;
  text-align: left;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease;
}

.service-card:hover {
  background: var(--surface-card-hover);
  border-color: var(--border-strong);
}

.service-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  flex-shrink: 0;
  border-radius: 10px;
}

.tone-sky {
  background: rgba(14, 165, 233, 0.14);
  color: #0ea5e9;
}

.tone-violet {
  background: rgba(139, 92, 246, 0.14);
  color: #8b5cf6;
}

.tone-emerald {
  background: rgba(16, 185, 129, 0.14);
  color: #10b981;
}

.tone-amber {
  background: rgba(245, 158, 11, 0.14);
  color: #f59e0b;
}

.tone-rose {
  background: rgba(244, 63, 94, 0.14);
  color: #f43f5e;
}

.service-text {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.service-title {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.service-sub {
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.service-dot {
  position: absolute;
  top: 10px;
  right: 10px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #f43f5e;
}
</style>
