import { useCallback, useEffect, useState, useSyncExternalStore, type SetStateAction } from "react";
import { message } from "antd";
import { MusicSourcesConflictError, requestMusicSources, saveMusicSources } from "../api/musicSources";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { MusicSourcesConfig, MusicSourcesResponse } from "../types/musicSources";

type Snapshot = {
  baseline?: MusicSourcesResponse;
  draft?: MusicSourcesConfig;
  error?: string;
  loading: boolean;
  saving: boolean;
};

function isDirty({ baseline, draft }: Snapshot) {
  return Boolean(baseline && draft && JSON.stringify(baseline.config) !== JSON.stringify(draft));
}

function createEditor() {
  let snapshot: Snapshot = { loading: false, saving: false };
  const listeners = new Set<() => void>();
  return {
    read: () => snapshot,
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    update(patch: Partial<Snapshot>) {
      snapshot = { ...snapshot, ...patch };
      listeners.forEach((listener) => listener());
    },
  };
}

export function useMusicSourcesDraft(key: "musicSources" | "musicCache") {
  const { getTabState, setTabState, setTabDirty } = useAdminLayout();
  const [editor] = useState(() => getTabState<ReturnType<typeof createEditor>>(key) ?? createEditor());
  const snapshot = useSyncExternalStore(editor.subscribe, editor.read);

  const publish = useCallback((patch: Partial<Snapshot>) => {
    // 标签关闭后，迟到的请求结果不能更新新打开的标签。
    if (getTabState(key) !== editor) return;
    editor.update(patch);
    if ("baseline" in patch || "draft" in patch) setTabDirty(key, isDirty(editor.read()));
  }, [editor, getTabState, key, setTabDirty]);

  const reload = useCallback(async () => {
    const current = editor.read();
    if (current.saving || current.loading) return;
    publish({ loading: true, error: undefined });
    try {
      const baseline = await requestMusicSources();
      if (editor.read().draft === current.draft) publish({ baseline, draft: baseline.config });
    } catch (reason) {
      publish({ error: reason instanceof Error ? reason.message : "加载音源配置失败" });
    } finally {
      publish({ loading: false });
    }
  }, [editor, publish]);

  useEffect(() => {
    setTabState(key, editor);
    if (!isDirty(editor.read())) void reload();
  }, [editor, key, reload, setTabState]);

  function setDraft(update: SetStateAction<MusicSourcesConfig | undefined>) {
    const previous = editor.read().draft;
    const draft = typeof update === "function" ? update(previous) : update;
    publish({ draft });
  }

  function discard() {
    publish({ draft: editor.read().baseline?.config, error: undefined });
  }

  async function save() {
    const current = editor.read();
    if (!current.baseline || !current.draft || current.saving || current.loading || !isDirty(current)) return;
    publish({ saving: true, error: undefined });
    try {
      const baseline = await saveMusicSources(current.draft, current.baseline.revision);
      const latestDraft = editor.read().draft;
      publish({ baseline, draft: latestDraft === current.draft ? baseline.config : latestDraft });
      if (getTabState(key) === editor) void message.success(key === "musicCache" ? "缓存配置已保存" : "音源配置已保存");
    } catch (reason) {
      publish({ error: reason instanceof MusicSourcesConflictError
        ? "服务器上的配置已更新。当前草稿已保留，请核对后再刷新或重新编辑。"
        : reason instanceof Error ? reason.message : "保存配置失败" });
    } finally {
      publish({ saving: false });
    }
  }

  return { ...snapshot, dirty: isDirty(snapshot), setDraft, reload, discard, save };
}
