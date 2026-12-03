import { useCallback, useEffect, useState, useSyncExternalStore } from "react";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { AdminRouteKey } from "../router/adminRoutes";

function createStore<T extends object>(initial: T) {
  let value = initial;
  const listeners = new Set<() => void>();
  return {
    read: () => value,
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    update(patch: Partial<T>) {
      value = { ...value, ...patch };
      listeners.forEach((listener) => listener());
    },
  };
}

export function useAdminWorkspaceStore<T extends object>(key: AdminRouteKey, initial: T) {
  const { getTabState, setTabState } = useAdminLayout();
  const [store] = useState(() => getTabState<ReturnType<typeof createStore<T>>>(key) ?? createStore(initial));
  const snapshot = useSyncExternalStore(store.subscribe, store.read);

  useEffect(() => {
    setTabState(key, store);
  }, [key, setTabState, store]);

  const update = useCallback((patch: Partial<T>) => {
    // 已关闭标签的请求仍可能返回，按工作区实例隔离结果。
    if (getTabState(key) !== store) return false;
    store.update(patch);
    return true;
  }, [getTabState, key, store]);

  return { snapshot, read: store.read, update };
}
