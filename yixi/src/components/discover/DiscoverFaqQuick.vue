<template>
  <div v-if="visibleFaqs.length > 0" class="faq-section">
    <div class="section-header">
      <div class="header-left">
        <span class="section-bar" />
        <h3 class="section-title">常见问题</h3>
      </div>

      <button
        v-if="moreAction"
        type="button"
        class="faq-more-btn"
        @click="handleMoreClick">
        全部 ›
      </button>
    </div>

    <div class="faq-list">
      <div
        v-for="faq in visibleFaqs"
        :key="faq.id"
        class="faq-card"
        @click="emit('toggle', faq.id)">
        <div class="faq-question-row">
          <span class="faq-question">{{ faq.question }}</span>
          <ChevronRight
            :size="15"
            class="faq-chevron"
            :class="{ expanded: expandedId === faq.id }" />
        </div>
        <div v-if="expandedId === faq.id" class="faq-answer">
          {{ faq.answer }}
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { useRouter } from "vue-router";
import { ChevronRight } from "lucide-vue-next";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { parseBinding, selectAction, type ActionBinding } from "@/action/protocol";
import type { DiscoverFaq } from "@/types/discoverNative";

const props = defineProps<{
  faqs: DiscoverFaq[];
  expandedId: string | null;
  moreAction?: ActionBinding | null;
}>();

const emit = defineEmits<{
  toggle: [faqId: string];
}>();

const router = useRouter();
const visibleFaqs = computed(() => props.faqs.slice(0, 3));

async function handleMoreClick() {
  if (!props.moreAction) return;
  try {
    const uri = selectAction(parseBinding(props.moreAction), "desktop");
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
.faq-section {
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
  background: #f59e0b;
}

.section-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
}

.faq-more-btn {
  border: none;
  background: transparent;
  padding: 4px 6px;
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.faq-more-btn:hover {
  color: var(--text-primary);
}

.faq-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.faq-card {
  padding: 13px 15px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease;
}

.faq-card:hover {
  background: var(--surface-card-hover);
  border-color: var(--border-strong);
}

.faq-question-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.faq-question {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.faq-chevron {
  flex-shrink: 0;
  color: #f59e0b;
  transition: transform 0.2s ease;
}

.faq-chevron.expanded {
  transform: rotate(90deg);
}

.faq-answer {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--border-subtle);
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--text-secondary);
  white-space: pre-wrap;
}
</style>
