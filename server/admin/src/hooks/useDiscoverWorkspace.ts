import { useCallback, useEffect, type SetStateAction } from "react";
import { message } from "antd";
import { fetchDiscoverNativeLayout, saveDiscoverNativeLayout } from "../api/discoverNative";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { DiscoverNativeLayout } from "../types/discoverNative";
import { useAdminWorkspaceStore } from "./useAdminWorkspaceStore";

type DiscoverWorkspaceState = {
  baseline?: DiscoverNativeLayout;
  draft?: DiscoverNativeLayout;
  loading: boolean;
  saving: boolean;
  error?: string;
};

function isDirty({ baseline, draft }: DiscoverWorkspaceState): boolean {
  return baseline !== undefined && draft !== undefined && JSON.stringify(baseline) !== JSON.stringify(draft);
}

const initialState: DiscoverWorkspaceState = {
  loading: false,
  saving: false,
};

export function useDiscoverWorkspace() {
  const { registerPageActions, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<DiscoverWorkspaceState>(
    "systemDiscover",
    initialState,
  );

  const syncDirty = useCallback(() => {
    setTabDirty("systemDiscover", isDirty(read()));
  }, [read, setTabDirty]);

  const reload = useCallback(async () => {
    const cur = read();
    if (cur.loading || cur.saving) return;
    update({ loading: true, error: undefined });
    try {
      const baseline = await fetchDiscoverNativeLayout();
      if (update({ baseline, draft: baseline, loading: false, error: undefined })) {
        syncDirty();
      }
    } catch (reason) {
      update({
        loading: false,
        error: reason instanceof Error ? reason.message : "读取发现页配置失败",
      });
    }
  }, [read, syncDirty, update]);

  useEffect(() => {
    const cur = read();
    if (!isDirty(cur) && cur.draft === undefined) {
      void reload();
    }
    registerPageActions({ refresh: reload });
    return () => registerPageActions(null);
  }, [read, registerPageActions, reload]);

  const change = useCallback(
    (edit: SetStateAction<DiscoverNativeLayout>) => {
      const cur = read();
      if (cur.draft === undefined || cur.loading || cur.saving) return;
      const nextDraft = typeof edit === "function" ? edit(cur.draft) : edit;
      if (update({ draft: nextDraft })) {
        syncDirty();
      }
    },
    [read, syncDirty, update],
  );

  const save = useCallback(async () => {
    const cur = read();
    if (cur.loading || cur.saving || cur.draft === undefined || !isDirty(cur)) return;
    update({ saving: true, error: undefined });
    try {
      const { updatedAt: _omit, ...payload } = cur.draft;
      const saved = await saveDiscoverNativeLayout(payload);
      if (update({ baseline: saved, draft: saved, saving: false })) {
        syncDirty();
        void message.success("发现页配置已保存并发布");
      }
    } catch (reason) {
      update({
        saving: false,
        error: reason instanceof Error ? reason.message : "保存发现页配置失败",
      });
    }
  }, [read, syncDirty, update]);

  return {
    ...snapshot,
    dirty: isDirty(snapshot),
    change,
    save,
    reload,
  };
}
