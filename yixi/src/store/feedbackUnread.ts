import { computed, readonly, ref } from "vue";

/**
 * 反馈未读回复的唯一业务状态：
 * - 启动聚合（冷启动与下拉刷新）写入 total；
 * - 打开记录页或标记已读成功后清零；
 * - 退出登录、切账号时由渲染层调用 clear。
 */
const total = ref(0);

export function useFeedbackUnreadStore() {
  function setTotal(value: number) {
    total.value = Math.max(0, Math.trunc(Number(value) || 0));
  }

  function clear() {
    total.value = 0;
  }

  /**
   * 拉取一段未读摘要：consume=false 只读取总数（用于红点），
   * consume=true 会消费快照（用于汇总弹窗，避免重复弹出）。
   */
  async function sync(consume = false) {
    try {
      const data = await window.electronAPI.takeUnreadFeedbackReplies(consume);
      if (data) setTotal(data.total);
      return data;
    } catch {
      return null;
    }
  }

  /** 查看记录后先本地清红点，再异步通知服务端（失败靠下次冷启动兜底） */
  async function markAllRead() {
    clear();
    try {
      await window.electronAPI.markFeedbackRepliesRead({ all: true });
    } catch {
      // 已读失败不打扰用户，下次启动会重新下发
    }
  }

  return {
    total: readonly(total),
    hasUnread: computed(() => total.value > 0),
    setTotal,
    clear,
    sync,
    markAllRead,
  };
}
