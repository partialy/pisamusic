<template>
  <n-modal
    :show="visible"
    preset="card"
    title="反馈回复"
    class="feedback-reply-popup"
    :mask-closable="false"
    :closable="false"
    @update:show="handleUpdateShow">
    <p class="reply-summary">
      您的反馈已收到回复（共 {{ unreadCount }} 条未读），是否立即查看？
    </p>
    <template #footer>
      <div class="popup-actions">
        <n-button @click="handleClose">关闭</n-button>
        <n-button type="primary" @click="handleView">查看</n-button>
      </div>
    </template>
  </n-modal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NButton, NModal } from "naive-ui";
import { storeToRefs } from "pinia";
import { useUserStore } from "@/store";
import { useFeedbackUnreadStore } from "@/store/feedbackUnread";
import { useFeedbackHistoryDialog } from "@/composables/useFeedbackHistoryDialog";
import { useStartupPopupGate } from "@/composables/useStartupPopupGate";

defineOptions({ name: "AppFeedbackReplyPopup" });

const props = defineProps<{
  ready: boolean;
  online: boolean;
}>();

const userStore = useUserStore();
const { userInfo } = storeToRefs(userStore);
const accountId = computed(() => userInfo.value.id || "");
const {
  directMessagesSettled,
  hotRefreshVersion,
  setFeedbackReplySettled,
} = useStartupPopupGate();
const { sync, markServerRead } = useFeedbackUnreadStore();
const { openFeedbackHistory } = useFeedbackHistoryDialog();

const visible = ref(false);
const unreadCount = ref(0);
// 进程内只出示一次：弹出即标服务端已读，当前会话保留顶栏红点直到查看记录
let presentedInProcess = false;

function settle() {
  setFeedbackReplySettled(true);
}

async function tryPresent() {
  if (!props.ready) return;
  if (!props.online || !userStore.isLogin) {
    settle();
    return;
  }
  // 必须等专属消息流程结束
  if (!directMessagesSettled.value) return;
  if (presentedInProcess) return;

  presentedInProcess = true;
  const data = await sync(true);
  if (data && data.total > 0) {
    unreadCount.value = data.total;
    visible.value = true;
    void markServerRead();
    return;
  }
  settle();
}

function handleUpdateShow(value: boolean) {
  if (!value) handleClose();
}

function handleClose() {
  visible.value = false;
  // 关闭只隐藏弹窗，当前会话继续保留顶栏未读红点
  settle();
}

function handleView() {
  visible.value = false;
  openFeedbackHistory();
  settle();
}

watch(
  () => [props.ready, props.online, accountId.value, directMessagesSettled.value] as const,
  () => {
    void tryPresent();
  },
  { immediate: true },
);

// 热刷新只更新红点数据，不再重复弹窗；已弹出过且仍保持会话红点时不被 0 覆盖
watch(hotRefreshVersion, () => {
  if (presentedInProcess) void sync(false, { preservePositiveWhenZero: true });
});
</script>

<style scoped lang="scss">
.feedback-reply-popup {
  width: min(420px, calc(100vw - 48px));
  border-radius: var(--radius-control);
}

.reply-summary {
  margin: 0;
  font-size: 14px;
  line-height: 1.7;
  color: var(--text-primary);
}

.popup-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>
