<template>
  <n-modal
    :show="show"
    preset="card"
    :title="title"
    class="about-content-dialog"
    :mask-closable="true"
    @update:show="handleVisibleChange">
    <div v-if="loading" class="content-loading">
      <n-skeleton text width="80%" />
      <n-skeleton text width="92%" />
      <n-skeleton text width="72%" />
    </div>
    <div v-else-if="normalizedBlocks" class="content-body content-blocks">
      <template v-for="(block, index) in normalizedBlocks.blocks" :key="`${block.type}-${index}`">
        <span
          v-if="block.type === 'text'"
          class="block-text"
          :class="{ bold: block.bold, italic: block.italic }"
          :style="block.color ? { color: resolveAnnouncementColor(block.color) } : undefined">{{ block.text }}</span>

        <span v-else-if="block.type === 'image'" class="block-image-line">
          <img v-if="block.url" :src="block.url" :alt="block.alt || '联系图片'" class="block-image" />
          <span v-else class="block-image-placeholder">图片暂不可用（{{ block.alt || block.fileId }}）</span>
        </span>

        <component
          :is="canCopy(block) ? 'button' : 'span'"
          v-else
          :type="canCopy(block) ? 'button' : undefined"
          class="block-highlight"
          :class="{ actionable: canCopy(block) }"
          :style="{ color: resolveAnnouncementColor(block.color) }"
          :title="block.actionLabel"
          @click="handleHighlightClick(block)">
          {{ block.text }}<span v-if="canCopy(block)" class="block-copy-mark">⧉</span>
        </component>
      </template>
    </div>
    <div v-else class="content-body">{{ content || "暂无内容" }}</div>
  </n-modal>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NModal, NSkeleton } from "naive-ui";
import type { AnnouncementBlock, AnnouncementContent } from "@/types/announcement";
import { parseAction, selectAction } from "@/action/protocol";
import {
  announcementOperation,
  normalizeAnnouncementContent,
  resolveAnnouncementColor,
} from "@/components/home/homeAnnouncement";

defineOptions({ name: "AboutContentDialog" });

const props = defineProps<{
  show: boolean;
  title: string;
  content?: string;
  blocks?: AnnouncementContent | null;
  loading?: boolean;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
}>();

const normalizedBlocks = computed(() =>
  props.blocks ? normalizeAnnouncementContent(props.blocks) : null,
);

function canCopy(block: AnnouncementBlock): boolean {
  return block.type === "highlight" && announcementOperation(block.action) === "copy_text";
}

async function handleHighlightClick(block: AnnouncementBlock) {
  if (block.type !== "highlight" || !block.action || announcementOperation(block.action) !== "copy_text") return;
  try {
    const action = parseAction(selectAction(block.action, "desktop"));
    if (action.operation !== "copy_text") return;
    await navigator.clipboard.writeText(action.params.text);
    window.$message?.success("已复制到剪贴板");
  } catch {
    window.$message?.error("复制失败");
  }
}

function handleVisibleChange(value: boolean) {
  emit("update:show", value);
}
</script>

<style scoped lang="scss">
.content-loading {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.content-body {
  max-height: min(62vh, 620px);
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  color: var(--color-text);
  font-size: 14px;
  line-height: 1.8;
}

.block-text.bold {
  font-weight: 700;
}

.block-text.italic {
  font-style: italic;
}

.block-image-line {
  display: block;
  margin: 12px 0;
  text-align: center;
}

.block-image {
  display: block;
  max-width: 100%;
  max-height: 400px;
  margin: 0 auto;
  border-radius: var(--radius-control);
  object-fit: contain;
}

.block-image-placeholder {
  display: block;
  padding: 20px 12px;
  border: 1px dashed var(--border-subtle);
  border-radius: var(--radius-control);
  color: var(--text-secondary);
}

.block-highlight {
  font-weight: 600;
}

button.block-highlight {
  padding: 0;
  border: 0;
  background: transparent;
  font: inherit;
  font-weight: 600;
  white-space: inherit;
  cursor: pointer;
}

.block-copy-mark {
  margin-left: 4px;
  font-size: 12px;
}
</style>

<style lang="scss">
.about-content-dialog {
  width: min(720px, calc(100vw - 48px));
  border-radius: var(--radius-control);
}
</style>
