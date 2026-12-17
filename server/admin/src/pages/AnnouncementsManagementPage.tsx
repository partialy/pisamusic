import { useCallback, useEffect } from "react";
import { Modal, message } from "antd";
import type { Announcement, AnnouncementContent } from "../types/config";
import { validateAnnouncementDraft } from "../utils/announcementDraft";
import { getCurrentPlus8Time } from "../utils/date";
import { deleteAnnouncement, fetchAnnouncements, saveAnnouncement } from "../api/client";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import AnnouncementsTab, { type AnnouncementListState } from "../components/tabs/AnnouncementsTab";
import NoticeModal from "../components/modals/NoticeModal";

type NoticeDraft = {
  initial: Announcement;
  value: Announcement;
  isNew: boolean;
};

type Workspace = {
  items?: Announcement[];
  list: AnnouncementListState;
  loading: boolean;
  saving: boolean;
  deleting?: string;
  uploadingBlock?: number;
  notice?: NoticeDraft;
  listError?: string;
  saveError?: string;
};

const route = "announcements";
const defaultList: AnnouncementListState = { query: "", platform: "any", status: "any", page: 1 };

function isDirty(notice?: NoticeDraft) {
  return notice !== undefined && JSON.stringify(notice.initial) !== JSON.stringify(notice.value);
}

function newAnnouncement(): Announcement {
  const time = getCurrentPlus8Time();
  const sequence = Math.floor(Math.random() * 1000).toString().padStart(3, "0");
  return {
    id: `notice_${time.slice(0, 10).replace(/-/g, "")}_${sequence}`,
    content: { schemaVersion: 1, blocks: [{ type: "paragraph", inlines: [{ type: "text", text: "新公告内容..." }] }] },
    time,
    publisher: "PisaMusic Team",
    confirmText: "我知道了",
    showEveryTime: false,
    showGotoButton: false,
    gotoAction: null,
    enabled: true,
    announcementVersion: 3,
    platform: "all",
    versionRule: { mode: "all" },
    waitSeconds: 0,
  };
}

export default function AnnouncementsManagementPage() {
  const [modal, modalHolder] = Modal.useModal();
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { setAnnouncements, appConfigServer, hydrated, loadError } = useAdminConfigWorkspace();
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>(route, {
    list: defaultList, loading: false, saving: false,
  });
  const { items, list, loading, saving, deleting, uploadingBlock, notice, listError, saveError } = snapshot;

  const setNotice = useCallback((notice?: NoticeDraft) => {
    if (update({ notice, saveError: undefined })) {
      setTabDirty(route, isDirty(notice) || read().uploadingBlock !== undefined);
    }
  }, [read, setTabDirty, update]);

  const load = useCallback(async () => {
    const current = read();
    if (current.loading || current.saving || current.deleting || current.uploadingBlock !== undefined) return;
    update({ loading: true, listError: undefined });
    try {
      const items = await fetchAnnouncements();
      if (update({ items })) {
        setAnnouncements(items);
        setNotice();
      }
    } catch (error) {
      update({ listError: error instanceof Error ? error.message : "读取公告失败" });
    } finally {
      update({ loading: false });
    }
  }, [read, setAnnouncements, setNotice, update]);

  useEffect(() => {
    if (!read().notice) void load();
    registerPageActions({ refresh: load });
    return () => registerPageActions(null);
  }, [load, read, registerPageActions]);

  function edit(announcement?: Announcement) {
    const current = read();
    if (!current.items || current.loading || current.saving || current.deleting || current.notice) return;
    const value = announcement ?? newAnnouncement();
    setNotice({ initial: value, value, isNew: !announcement });
  }

  function change(value: Announcement) {
    const current = read();
    if (current.notice && !current.saving && value.id === current.notice.value.id) {
      setNotice({ ...current.notice, value });
    }
  }

  function changeContent(transform: (content: AnnouncementContent) => AnnouncementContent) {
    const current = read().notice;
    if (current && current.value.id === notice?.value.id) {
      change({ ...current.value, content: transform(current.value.content) });
    }
  }

  function changeUpload(uploadingBlock?: number) {
    const current = read().notice;
    if (current?.value.id === notice?.value.id && update({ uploadingBlock })) {
      setTabDirty(route, uploadingBlock !== undefined || isDirty(current));
    }
  }

  function closeEditor() {
    const current = read();
    if (current.saving || current.uploadingBlock !== undefined) return;
    if (!isDirty(current.notice)) {
      setNotice();
      return;
    }
    modal.confirm({
      title: "放弃未保存的公告修改？",
      okText: "放弃修改",
      cancelText: "继续编辑",
      onOk: () => setNotice(),
    });
  }

  async function save() {
    const { notice, saving, loading, uploadingBlock } = read();
    if (!notice || saving || loading || uploadingBlock !== undefined) return;
    const validation = validateAnnouncementDraft(notice.value);
    update({ saveError: validation });
    if (validation) return;

    update({ saving: true });
    try {
      const saved = await saveAnnouncement({
        ...notice.value,
        announcementVersion: 3,
        gotoAction: notice.value.gotoAction ?? null,
      }, notice.isNew);
      const replace = (items: Announcement[]) => notice.isNew
        ? [saved, ...items.filter(({ id }) => id !== saved.id)]
        : items.map((item) => item.id === saved.id ? saved : item);
      update({ items: replace(read().items ?? []) });
      setAnnouncements(replace);
      setNotice();
      void message.success("公告已保存");
    } catch (error) {
      update({ saveError: error instanceof Error ? error.message : "保存公告失败" });
    } finally {
      update({ saving: false });
    }
  }

  async function remove(target: Announcement) {
    const current = read();
    if (current.notice || current.loading || current.saving || current.deleting) return;
    update({ deleting: target.id, listError: undefined });
    try {
      await deleteAnnouncement(target.id);
      const keep = (items: Announcement[]) => items.filter(({ id }) => id !== target.id);
      update({ items: keep(read().items ?? []) });
      setAnnouncements(keep);
      void message.success("公告已删除");
    } catch (error) {
      update({ listError: error instanceof Error ? error.message : "删除公告失败" });
    } finally {
      update({ deleting: undefined });
    }
  }

  return (
    <>
      {modalHolder}
      <AnnouncementsTab announcements={items ?? []} list={list} onListChange={(list) => update({ list })}
        ready={items !== undefined} loading={loading} busy={saving || deleting !== undefined}
        deleting={deleting} error={listError} onRefresh={refreshCurrentPage}
        onAdd={() => edit()} onEdit={edit} onDelete={remove} />
      {notice && (
        <NoticeModal editing={notice.value} isNew={notice.isNew} saving={saving} error={saveError}
          releases={hydrated && !loadError ? appConfigServer.releases : undefined}
          uploadingBlock={uploadingBlock} onUploadStateChange={changeUpload}
          onClose={closeEditor} onChange={change} onContentChange={changeContent} onSave={() => void save()} />
      )}
    </>
  );
}
