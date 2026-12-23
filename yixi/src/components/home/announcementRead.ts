import { ref } from "vue";
import electronAPI from "@/utils/electron";

type Notice = { id: string; showEveryTime?: boolean };
const CONFIRMED_SETTING_KEY = "home-announcement-confirmed-ids";

export function createAnnouncementReadManager(deps: {
  readStored: () => Promise<unknown>;
  persist: (ids: string[]) => Promise<unknown>;
  send: (id: string) => Promise<unknown>;
  report: (error: unknown, id: string) => void;
}) {
  const confirmedIds = ref<string[]>([]);
  const sessionIds = ref<string[]>([]);
  const pending = new Map<string, Promise<boolean>>();
  let writeTail: Promise<unknown> = Promise.resolve();

  async function load() {
    const value = await deps.readStored();
    const ids = Array.isArray(value) ? value.filter((id): id is string => typeof id === "string" && id.length > 0) : [];
    confirmedIds.value = [...new Set([...confirmedIds.value, ...ids])];
    return [...confirmedIds.value];
  }

  function isRead(notice: Notice) {
    return notice.showEveryTime ? sessionIds.value.includes(notice.id) : confirmedIds.value.includes(notice.id);
  }

  function confirm(notice: Notice): Promise<boolean> {
    if (isRead(notice)) return Promise.resolve(true);
    const existing = pending.get(notice.id);
    if (existing) return existing;
    const { id, showEveryTime } = notice;
    const task = Promise.resolve().then(async () => {
      try {
        await deps.send(id);
        if (showEveryTime) {
          sessionIds.value = [...new Set([...sessionIds.value, id])];
        } else {
          const write = writeTail.then(async () => {
            await load();
            const ids = [...new Set([...confirmedIds.value, id])];
            await deps.persist(ids);
            confirmedIds.value = ids;
          });
          writeTail = write.catch(() => {});
          await write;
        }
        return true;
      } catch (error) {
        deps.report(error, id);
        return false;
      }
    }).finally(() => pending.delete(id));
    pending.set(id, task);
    return task;
  }

  async function markAll(notices: Notice[]) {
    const targets = [...new Map(notices.filter(notice => !isRead(notice)).map(notice => [notice.id, notice])).values()];
    let failed = 0;
    for (const notice of targets) if (!await confirm(notice)) failed++;
    return { marked: targets.length - failed, failed };
  }

  return { load, isRead, confirm, markAll };
}

const manager = createAnnouncementReadManager({
  readStored: async () => (await electronAPI.getSetting<string[]>(CONFIRMED_SETTING_KEY))?.value,
  persist: async ids => {
    const result = await electronAPI.setSetting(CONFIRMED_SETTING_KEY, [...ids], 1);
    if (!result) throw new Error("公告已读状态保存失败");
  },
  send: async id => {
    const result = await electronAPI.markAnnouncementRead(id);
    if (!result?.recorded || result.announcementId !== id) throw new Error("公告已读回执未确认");
  },
  report: (error, announcementId) => {
    void electronAPI.reportError(error, { scope: "announcement", action: "markRead", announcementId });
  },
});

export const loadAnnouncementReadState = manager.load;
export const isAnnouncementRead = manager.isRead;
export const confirmAnnouncementRead = manager.confirm;
export const markAllAnnouncementsRead = manager.markAll;
