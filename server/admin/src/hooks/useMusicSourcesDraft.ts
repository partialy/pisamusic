import { useCallback, useEffect, type SetStateAction } from "react";
import { message } from "antd";
import { MusicSourcesConflictError, requestMusicSources, saveMusicSources } from "../api/musicSources";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { MusicSourcesConfig, MusicSourcesResponse } from "../types/musicSources";
import { useAdminWorkspaceStore } from "./useAdminWorkspaceStore";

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

export function useMusicSourcesDraft(key: "musicSources" | "musicCache") {
  const { setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<Snapshot>(key, { loading: false, saving: false });

  const publish = useCallback((patch: Partial<Snapshot>) => {
    if (!update(patch)) return false;
    if ("baseline" in patch || "draft" in patch) setTabDirty(key, isDirty(read()));
    return true;
  }, [key, read, setTabDirty, update]);

  const reload = useCallback(async () => {
    const current = read();
    if (current.saving || current.loading) return;
    publish({ loading: true, error: undefined });
    try {
      const baseline = await requestMusicSources();
      if (read().draft === current.draft) publish({ baseline, draft: baseline.config });
    } catch (reason) {
      publish({ error: reason instanceof Error ? reason.message : "加载音源配置失败" });
    } finally {
      publish({ loading: false });
    }
  }, [publish, read]);

  useEffect(() => {
    if (!isDirty(read())) void reload();
  }, [read, reload]);

  function setDraft(edit: SetStateAction<MusicSourcesConfig | undefined>) {
    const previous = read().draft;
    const draft = typeof edit === "function" ? edit(previous) : edit;
    publish({ draft });
  }

  function discard() {
    publish({ draft: read().baseline?.config, error: undefined });
  }

  async function save() {
    const current = read();
    if (!current.baseline || !current.draft || current.saving || current.loading || !isDirty(current)) return;
    publish({ saving: true, error: undefined });
    try {
      const baseline = await saveMusicSources(current.draft, current.baseline.revision);
      const latestDraft = read().draft;
      if (publish({ baseline, draft: latestDraft === current.draft ? baseline.config : latestDraft })) {
        void message.success(key === "musicCache" ? "缓存配置已保存" : "音源配置已保存");
      }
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
