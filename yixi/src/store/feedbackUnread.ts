import { computed, readonly, ref, watch } from "vue";
import { useUserStore } from "./user";
import { FeedbackReadState } from "./feedbackReadState";
import electronAPI from "@/utils/electron";

type FeedbackItem = Awaited<ReturnType<ElectronIpc["getFeedbackDetail"]>>;
const total = ref(0);
const state = new FeedbackReadState();
const inFlight = new Map<string, Promise<boolean>>();
let accountGeneration = 0;
let accountId = "";
let watcherRegistered = false;

export function useFeedbackUnreadStore() {
  const user = useUserStore();
  function clear() {
    accountGeneration++;
    state.clear();
    total.value = 0;
    inFlight.clear();
  }

  if (!watcherRegistered) {
    watcherRegistered = true;
    watch(() => user.userInfo.id, id => {
      if (id !== accountId) {
        accountId = id;
        clear();
      }
    }, { immediate: true, flush: "sync" });
  }

  const generation = () => accountGeneration;
  const current = (expected: number) => expected === accountGeneration && !!accountId;

  async function sync(consume = false, fresh = false) {
    const expected = generation();
    const revision = state.revision;
    if (!current(expected)) return null;
    try {
      const data = await electronAPI.takeUnreadFeedbackReplies(consume, fresh);
      if (!data || !current(expected)) return null;
      if (!state.replace(revision, data.total, data.items.map(item => item.id))) return null;
      total.value = state.total;
      return data;
    } catch {
      return null;
    }
  }

  function applyConfirmed(item: FeedbackItem): FeedbackItem {
    return state.isConfirmed(item.id, item.repliedAt) ? { ...item, replyRead: true } : item;
  }

  function markRead(item: FeedbackItem): Promise<boolean> {
    const expected = generation();
    if (!current(expected)) return Promise.resolve(false);
    if (item.status !== "replied" || item.replyRead || state.isConfirmed(item.id, item.repliedAt)) return Promise.resolve(true);
    const existing = inFlight.get(item.id);
    if (existing) return existing;
    const task = (async () => {
      try {
        const marked = await electronAPI.markFeedbackRepliesRead({ ids: [item.id] });
        if (!current(expected)) return false;
        if (marked === 0) {
          const detail = await electronAPI.getFeedbackDetail(item.id);
          if (!current(expected) || !detail.replyRead || detail.repliedAt !== item.repliedAt) return false;
        } else if (marked !== 1) {
          return false;
        }
        state.confirm(item.id, item.repliedAt, marked === 1);
        total.value = state.total;
        // 精确对账跨端先读、摘要截断和首次打开列表的情形。
        void sync(false, true);
        return true;
      } catch {
        return false;
      }
    })();
    inFlight.set(item.id, task);
    void task.finally(() => { if (inFlight.get(item.id) === task) inFlight.delete(item.id); });
    return task;
  }

  return { total: readonly(total), hasUnread: computed(() => total.value > 0),
    clear, sync, generation, current, applyConfirmed, markRead };
}
