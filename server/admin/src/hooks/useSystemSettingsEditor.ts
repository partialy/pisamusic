import { useCallback, useEffect, type SetStateAction } from "react";
import { message } from "antd";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { AdminRouteKey } from "../router/adminRoutes";
import { useAdminWorkspaceStore } from "./useAdminWorkspaceStore";

type EditorState<T> = { baseline?: T; draft?: T; loading: boolean; saving: boolean; error?: string };

export type SystemSettingsEditor<T> = EditorState<T> & {
  dirty: boolean;
  change: (edit: SetStateAction<T>) => void;
  save: (value?: T) => Promise<void>;
};

function isDirty<T>({ baseline, draft }: EditorState<T>) {
  return baseline !== undefined && draft !== undefined && JSON.stringify(baseline) !== JSON.stringify(draft);
}

export function useSystemSettingsEditor<T>(
  route: AdminRouteKey,
  name: string,
  load: () => Promise<T>,
  persist: (draft: T) => Promise<T>,
): SystemSettingsEditor<T> {
  const { registerPageActions, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<EditorState<T>>(route, { loading: false, saving: false });

  const setValues = useCallback((patch: Pick<EditorState<T>, "draft" | "baseline">) => {
    if (!update(patch)) return false;
    setTabDirty(route, isDirty(read()));
    return true;
  }, [read, route, setTabDirty, update]);

  const reload = useCallback(async () => {
    if (read().loading || read().saving) return;
    update({ loading: true, error: undefined });
    try {
      const baseline = await load();
      setValues({ baseline, draft: baseline });
    } catch (reason) {
      update({ error: reason instanceof Error ? reason.message : `读取${name}失败` });
    } finally {
      update({ loading: false });
    }
  }, [load, name, read, setValues, update]);

  useEffect(() => {
    if (!isDirty(read())) void reload();
    registerPageActions({ refresh: reload });
    return () => registerPageActions(null);
  }, [read, registerPageActions, reload]);

  function change(edit: SetStateAction<T>) {
    const { baseline, draft, loading, saving } = read();
    if (draft === undefined || loading || saving) return;
    setValues({ baseline, draft: typeof edit === "function" ? (edit as (previous: T) => T)(draft) : edit });
  }

  async function save(value?: T) {
    const current = read();
    const draft = value ?? current.draft;
    if (current.loading || current.saving || draft === undefined || !isDirty(current)) return;
    update({ saving: true, error: undefined });
    try {
      const baseline = await persist(draft);
      if (setValues({ baseline, draft: baseline })) void message.success(`${name}已保存`);
    } catch (reason) {
      update({ error: reason instanceof Error ? reason.message : `保存${name}失败` });
    } finally {
      update({ saving: false });
    }
  }

  return { ...snapshot, dirty: isDirty(snapshot), change, save };
}
