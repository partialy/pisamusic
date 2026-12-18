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
    <div v-else-if="normalizedBlocks" class="content-body">
      <PmDocViewer :doc="normalizedBlocks" @action="handleDocAction" />
    </div>
    <div v-else class="content-body">{{ content || "暂无内容" }}</div>
  </n-modal>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { useRouter } from "vue-router";
import { NModal, NSkeleton } from "naive-ui";
import PmDocViewer from "@/components/pmDoc/PmDocViewer.vue";
import type { AnnouncementContent } from "@/types/announcement";
import { selectAction, type ActionBinding } from "@/action/protocol";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { normalizeAnnouncementContent } from "@/components/home/homeAnnouncement";
import { getUserErrorMessage } from "@/utils/userErrorMessage";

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

const router = useRouter();

const normalizedBlocks = computed(() =>
  props.blocks ? normalizeAnnouncementContent(props.blocks) : null,
);

async function handleDocAction(binding: ActionBinding) {
  try {
    const result = await executeDesktopAction(selectAction(binding, "desktop"), router);
    if (!result.success && result.message) {
      window.$message?.warning?.(result.message);
    }
  } catch (error) {
    window.$message?.error?.(getUserErrorMessage(error));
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
</style>

<style lang="scss">
.about-content-dialog {
  width: min(720px, calc(100vw - 48px));
  border-radius: var(--radius-control);
}
</style>
