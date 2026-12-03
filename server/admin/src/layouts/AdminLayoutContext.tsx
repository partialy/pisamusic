import { createContext, useContext } from "react";
import type { AdminRouteKey } from "../router/adminRoutes";

export type AdminPageActions = {
  refresh?: () => void | Promise<void>;
  exportJson?: () => void | Promise<void>;
};

export type AdminLayoutContextValue = {
  themeColor: string;
  registerPageActions: (actions: AdminPageActions | null) => void;
  refreshCurrentPage: () => void;
  getTabState: <T>(key: AdminRouteKey) => T | undefined;
  setTabState: <T>(key: AdminRouteKey, state: T) => void;
  clearTabState: (key: AdminRouteKey) => void;
  setTabDirty: (key: AdminRouteKey, dirty: boolean) => void;
};

export const AdminLayoutContext = createContext<AdminLayoutContextValue>({
  themeColor: "#1677ff",
  registerPageActions: () => {},
  refreshCurrentPage: () => {},
  getTabState: () => undefined,
  setTabState: () => {},
  clearTabState: () => {},
  setTabDirty: () => {},
});

export function useAdminLayout(): AdminLayoutContextValue {
  return useContext(AdminLayoutContext);
}
