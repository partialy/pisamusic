import {
  findAdminRouteByKey,
  type AdminRouteItem,
  type AdminRouteKey,
} from "../router/adminRoutes";

export const WORKSPACE_TABS_STORAGE_KEY = "pisa-admin-workspace-tabs";

export type WorkspaceTab = {
  key: AdminRouteKey;
  path: string;
  search: string;
  title: string;
  closable: boolean;
};

export function createWorkspaceTab(route: AdminRouteItem, search = ""): WorkspaceTab {
  return {
    key: route.key,
    path: route.path,
    search,
    title: route.title,
    closable: route.key !== "dashboard",
  };
}

function getDashboardTab(): WorkspaceTab {
  const dashboardRoute = findAdminRouteByKey("dashboard");
  if (dashboardRoute) {
    return createWorkspaceTab(dashboardRoute);
  }
  return {
    key: "dashboard",
    path: "/dashboard",
    search: "",
    title: "仪表盘",
    closable: false,
  };
}

export function normalizeWorkspaceTabs(rawTabs: unknown): WorkspaceTab[] {
  const dashboardTab = getDashboardTab();
  const seen = new Set<AdminRouteKey>(["dashboard"]);
  const result: WorkspaceTab[] = [dashboardTab];

  if (!Array.isArray(rawTabs)) {
    return result;
  }

  for (const item of rawTabs) {
    if (!item || typeof item !== "object") continue;
    const candidate = item as { key?: unknown; search?: unknown };
    if (typeof candidate.key !== "string") continue;
    const route = findAdminRouteByKey(candidate.key);
    if (!route) continue;
    const search = typeof candidate.search === "string" ? candidate.search : "";
    if (route.key === "dashboard") {
      result[0] = createWorkspaceTab(route, search);
      continue;
    }
    if (seen.has(route.key)) continue;
    seen.add(route.key);
    result.push(createWorkspaceTab(route, search));
  }

  return result;
}

export function readWorkspaceTabs(): WorkspaceTab[] {
  try {
    const raw = sessionStorage.getItem(WORKSPACE_TABS_STORAGE_KEY);
    if (!raw) return [getDashboardTab()];
    return normalizeWorkspaceTabs(JSON.parse(raw));
  } catch {
    return [getDashboardTab()];
  }
}

export function writeWorkspaceTabs(tabs: WorkspaceTab[]): void {
  try {
    const payload = tabs.map((tab) => ({
      key: tab.key,
      search: tab.search,
    }));
    sessionStorage.setItem(WORKSPACE_TABS_STORAGE_KEY, JSON.stringify(payload));
  } catch {
    // 忽略无痕模式或存储受限
  }
}

export function clearWorkspaceTabs(): void {
  try {
    sessionStorage.removeItem(WORKSPACE_TABS_STORAGE_KEY);
  } catch {
    // 忽略存储异常
  }
}

export function upsertRouteTab(
  tabs: WorkspaceTab[],
  route: AdminRouteItem,
  search: string,
): WorkspaceTab[] {
  const normalized = normalizeWorkspaceTabs(tabs);
  const existingIdx = normalized.findIndex((tab) => tab.key === route.key);
  if (existingIdx >= 0) {
    const existing = normalized[existingIdx];
    const nextSearch = search || existing.search;
    if (existing.search === nextSearch && existing.title === route.title && existing.path === route.path) {
      return normalized;
    }
    const next = [...normalized];
    next[existingIdx] = createWorkspaceTab(route, nextSearch);
    return next;
  }
  return [...normalized, createWorkspaceTab(route, search)];
}

export function syncActiveRouteSearch(
  tabs: WorkspaceTab[],
  route: AdminRouteItem,
  search: string,
): WorkspaceTab[] {
  const normalized = normalizeWorkspaceTabs(tabs);
  const existingIdx = normalized.findIndex((tab) => tab.key === route.key);
  if (existingIdx >= 0) {
    const existing = normalized[existingIdx];
    if (existing.search === search && existing.title === route.title && existing.path === route.path) {
      return normalized;
    }
    const next = [...normalized];
    next[existingIdx] = createWorkspaceTab(route, search);
    return next;
  }
  return [...normalized, createWorkspaceTab(route, search)];
}

export function getNextActiveTabAfterClose(
  tabs: WorkspaceTab[],
  closingKey: AdminRouteKey,
  activeKey: AdminRouteKey,
): WorkspaceTab | null {
  if (closingKey !== activeKey) {
    return null;
  }
  const idx = tabs.findIndex((tab) => tab.key === closingKey);
  if (idx < 0) {
    return tabs[0] ?? getDashboardTab();
  }
  const remaining = tabs.filter((tab) => tab.key !== closingKey);
  return remaining[idx] ?? remaining[idx - 1] ?? remaining[0] ?? getDashboardTab();
}
