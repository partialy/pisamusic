<template>
  <AppModal
    :show="show && !suspended"
    title="公告"
    :icon="Megaphone"
    :width="680"
    :closable="!automatic"
    :mask-closable="!automatic"
    :close-on-esc="!automatic"
    @update:show="emit('update:show', $event)"
    @after-leave="handleAfterLeave">
    <div ref="bodyRef" class="announcement-detail-body">
      <div class="announcement-detail-meta">
        <span>{{ announcement?.publisher || "PisaMusic Team" }}</span>
        <span>{{ announcement?.time || "刚刚" }}</span>
      </div>

      <div class="announcement-detail-content">
        <template v-for="(block, index) in content.blocks" :key="`${block.type}-${index}`">
          <span
            v-if="block.type === 'text'"
            class="announcement-text"
            :class="{ bold: block.bold, italic: block.italic }"
            :style="block.color ? { color: resolveAnnouncementColor(block.color) } : undefined">{{ block.text }}</span>

          <span v-else-if="block.type === 'image'" class="announcement-image-line">
            <img v-if="block.url" :src="block.url" :alt="block.alt || '公告图片'" class="announcement-image" />
            <span v-else class="announcement-image-placeholder">图片暂不可用（{{ block.alt || block.fileId }}）</span>
          </span>

          <component
            :is="!block.action ? 'span' : 'button'"
            v-else
            :type="Boolean(block.action) ? 'button' : undefined"
            :disabled="Boolean(block.action) && (executingAction || confirming)"
            class="announcement-highlight"
            :class="{
              actionable: Boolean(block.action),
              'link-action': ['open_url', 'open_page', 'open_setting', 'open_faq', 'join_room', 'open_share'].includes(announcementOperation(block.action) || ''),
            }"
            :style="{ color: resolveAnnouncementColor(block.color) }"
            :title="block.actionLabel"
            @click="handleHighlightAction(block)">
            {{ block.text }}<span v-if="announcementOperation(block.action) === 'copy_text'" class="announcement-action-mark">⧉</span>
          </component>
        </template>
      </div>
    </div>

    <template #footer>
      <n-button
        v-if="gotoAction"
        secondary
        type="primary"
        :loading="executingAction"
        :disabled="confirming"
        @click="handleGoto">
        前往
      </n-button>
      <n-button type="primary" :loading="confirming" :disabled="remaining > 0 || executingAction || confirming" @click="handleConfirm">
        {{ confirmLabel }}
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, nextTick, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { NButton } from "naive-ui";
import { Megaphone } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import type { AnnouncementAction } from "@/types/announcement";
import { selectAction } from "@/action/protocol";
import { executeDesktopAction } from "@/action/desktopDispatcher";
import { useActionDialogs } from "@/action/actionDialogs";
import {
  isDesktopAnnouncementClosingAction,
  resolveDesktopOverlaySuspendMode,
} from "@/action/actionOverlayCoordinator";
import { useFeedbackHistoryDialog } from "@/composables/useFeedbackHistoryDialog";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import {
  resolveAnnouncementColor,
  normalizeAnnouncementContent,
  parseAnnouncementAction,
  announcementOperation,
  type Announcement,
  type AnnouncementBlock,
} from "./homeAnnouncement";

defineOptions({ name: "HomeAnnouncementDetailModal" });

const props = defineProps<{
  show: boolean;
  announcement: Announcement | null;
  automatic?: boolean;
  confirm: (notice: Announcement) => Promise<void>;
}>();

const emit = defineEmits<{
  "update:show": [value: boolean];
  afterLeave: [];
}>();

const router = useRouter();
const actionDialogs = useActionDialogs();
const redemptionDialog = useRedemptionDialog();
const feedbackHistoryDialog = useFeedbackHistoryDialog();
const bodyRef = ref<HTMLElement | null>(null);
const suspended = ref(false);
const suspendMode = ref<"none" | "redemption" | "feedbackHistory">("none");
let savedScrollTop = 0;
const executingAction = ref(false);
const confirming = ref(false);
const remaining = ref(0);

function handleAfterLeave() {
  if (!suspended.value) emit("afterLeave");
}

function restoreFromOverlay() {
  if (!suspended.value) return;
  suspended.value = false;
  suspendMode.value = "none";
  const top = savedScrollTop;
  void nextTick(() => {
    if (bodyRef.value) bodyRef.value.scrollTop = top;
  });
}

watch(
  () => redemptionDialog.visible.value,
  (visible) => {
    if (suspendMode.value === "redemption" && !visible) {
      restoreFromOverlay();
    }
  },
);
watch(
  () => feedbackHistoryDialog.historyVisible.value,
  (visible) => {
    if (suspendMode.value === "feedbackHistory" && !visible) {
      restoreFromOverlay();
    }
  },
);
watch(
  () => props.show,
  (visible) => {
    if (!visible) {
      suspended.value = false;
      suspendMode.value = "none";
    }
  },
);
const content = computed(() => normalizeAnnouncementContent(props.announcement?.content));
const confirmLabel = computed(() => {
  const label = props.announcement?.confirmText || "我知道了";
  return remaining.value > 0 ? `${label}（${remaining.value}）` : label;
});
const gotoAction = computed(() => props.announcement?.showGotoButton
  ? parseAnnouncementAction(props.announcement.gotoAction) : null);

watch(
  () => [props.show, props.announcement?.id, props.automatic, props.announcement?.waitSeconds] as const,
  ([show, , automatic, waitSeconds], _, onCleanup) => {
    const seconds = show && automatic && typeof waitSeconds === "number" && Number.isSafeInteger(waitSeconds) && waitSeconds > 0
      ? waitSeconds
      : 0;
    remaining.value = seconds;
    if (seconds === 0) return;
    const deadline = performance.now() + seconds * 1000;
    const timer = window.setInterval(() => {
      remaining.value = Math.max(0, Math.ceil((deadline - performance.now()) / 1000));
      if (remaining.value === 0) window.clearInterval(timer);
    }, 100);
    onCleanup(() => window.clearInterval(timer));
  },
  { immediate: true },
);

async function handleConfirm() {
  const notice = props.announcement;
  if (!notice || !props.show || remaining.value !== 0 || executingAction.value || confirming.value) return;
  confirming.value = true;
  try {
    await props.confirm(notice);
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    confirming.value = false;
  }
}

async function executeAction(action: NonNullable<AnnouncementAction>) {
  const result = await executeDesktopAction(selectAction(action,"desktop"), router);
  if (!result.success) throw new Error(result.message);
}

async function runAction(action: NonNullable<AnnouncementAction>, forceConfirmOnNav: boolean) {
  const notice = props.announcement;
  if (!notice || !props.show || executingAction.value || confirming.value || suspended.value) return;
  const confirm = props.confirm;
  const mode = resolveDesktopOverlaySuspendMode(action);
  executingAction.value = true;
  if (mode !== "none") {
    savedScrollTop = bodyRef.value?.scrollTop ?? 0;
    suspended.value = true;
    if (mode === "actionDialogs") {
      actionDialogs.pushOverlayDismiss(restoreFromOverlay);
    } else {
      suspendMode.value = mode;
    }
  }
  try {
    await executeAction(action);
    const shouldConfirm = forceConfirmOnNav
      ? mode === "none"
      : isDesktopAnnouncementClosingAction(action);
    if (shouldConfirm) await confirm(notice);
  } catch (error) {
    if (mode !== "none") restoreFromOverlay();
    window.$message?.error(getUserErrorMessage(error));
  } finally {
    executingAction.value = false;
  }
}

function handleGoto() {
  const action = gotoAction.value;
  if (action) void runAction(action, true);
}

function handleHighlightAction(block: AnnouncementBlock) {
  if (block.type !== "highlight" || !block.action) return;
  void runAction(block.action, false);
}
</script>

<style lang="scss" scoped>
.announcement-detail-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.announcement-detail-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  color: var(--text-secondary);
  font-size: 12px;
}

.announcement-detail-content {
  max-height: min(60vh, 520px);
  overflow-y: auto;
  scrollbar-width: none;
  -ms-overflow-style: none;
  color: var(--text-primary);
  font-size: 14px;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
}

.announcement-detail-content::-webkit-scrollbar {
  width: 0;
  height: 0;
}

.announcement-text.bold {
  font-weight: 700;
}

.announcement-text.italic {
  font-style: italic;
}

.announcement-image-line {
  display: block;
  margin: 14px 0;
  text-align: center;
}

.announcement-image {
  display: block;
  max-width: 100%;
  max-height: 420px;
  margin: 0 auto;
  border-radius: var(--radius-control);
  object-fit: contain;
}

.announcement-image-placeholder {
  display: block;
  padding: 24px 12px;
  border: 1px dashed var(--border-subtle);
  border-radius: var(--radius-control);
  color: var(--text-secondary);
}

.announcement-highlight {
  font-weight: 600;
}

button.announcement-highlight {
  padding: 0;
  border: 0;
  background: transparent;
  font: inherit;
  font-weight: 600;
  white-space: inherit;
}

.announcement-highlight.link-action {
  cursor: pointer;
  text-decoration: underline;
  text-decoration-thickness: 1px;
  text-underline-offset: 3px;
}

.announcement-highlight.actionable {
  cursor: pointer;
}

.announcement-action-mark {
  margin-left: 4px;
  font-size: 12px;
}
</style>
