import RawRecordProvider from "../components/rawRecord/RawRecordProvider";
import AdminDetailDrawerProvider from "../components/detail/AdminDetailDrawerProvider";
import { Suspense, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { Outlet, useLocation, useNavigate } from "react-router-dom";
import { Badge, ConfigProvider, Drawer, Modal, theme } from "antd";
import { CloudUploadOutlined } from "@ant-design/icons";
import zhCN from "antd/locale/zh_CN";
import "dayjs/locale/zh-cn";
import dayjs from "dayjs";
import { getAdminThemeConfig } from "../constants/theme";
import { loadTheme, saveTheme, type AdminThemeMode } from "../utils/themeStorage";
import { useAuth } from "../auth/AuthContext";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { useCloudMusicUploadQueue } from "../state/CloudMusicUploadQueueContext";
import { useReleasePublishQueue } from "../state/ReleasePublishQueueContext";
import { RELEASE_PLATFORM_LABELS } from "../utils/releaseFormHelpers";
import { AdminLayoutContext, type AdminPageActions } from "./AdminLayoutContext";
import { ADMIN_ROUTES, findAdminRouteByPath, type AdminRouteKey } from "../router/adminRoutes";
import type { AdminSearchResult } from "../router/adminSearch";
import { getAdminPageStateKeys, resolveAdminPageTab, LEGACY_ADMIN_PAGE_TABS, legacyAdminPageSearch, legacyRuntimeConfigTarget } from "../router/adminPageTabs";
import {
  getNextActiveTabAfterClose,
  readWorkspaceTabs,
  upsertRouteTab,
  writeWorkspaceTabs,
  type WorkspaceTab,
} from "../utils/workspaceTabs";
import JsonExportModal from "../components/modals/JsonExportModal";
import ChangePasswordModal from "../components/modals/ChangePasswordModal";
import CloudMusicUploadModal from "../components/modals/CloudMusicUploadModal";
import ReleasePublishQueueModal from "../components/modals/ReleasePublishQueueModal";
import CloudMusicMiniPlayer from "../components/cloudMusic/CloudMusicMiniPlayer";
import AdminShellHeader from "./AdminShellHeader";
import AdminSidebar from "./AdminSidebar";
import AdminTabBar from "./AdminTabBar";
import AdminCommandPalette from "./AdminCommandPalette";
import "./adminShell.css";
import "./adminPage.css";

dayjs.locale("zh-cn");

const NARROW_SHELL = "(max-width: 720px)";

function useNarrowShell() {
  const [narrow, setNarrow] = useState(() => window.matchMedia(NARROW_SHELL).matches);

  useEffect(() => {
    const media = window.matchMedia(NARROW_SHELL);
    const sync = () => setNarrow(media.matches);
    media.addEventListener("change", sync);
    sync();
    return () => media.removeEventListener("change", sync);
  }, []);

  return narrow;
}

type Props = {
  isDark: boolean;
  themeMode: AdminThemeMode;
  onThemeModeChange: (mode: AdminThemeMode) => void;
};

export default function AdminLayout({ isDark, themeMode, onThemeModeChange }: Props) {
  const { logout } = useAuth();
  const { pathname, search } = useLocation();
  const navigate = useNavigate();
  const [modal, modalContextHolder] = Modal.useModal();
  const { loadError, hydrated, refreshRemote, exportPayload } = useAdminConfigWorkspace();
  const { modalOpen: uploadModalOpen, stats: uploadStats, openQueueView } = useCloudMusicUploadQueue();
  const {
    tasks: releaseTasks,
    queueModalOpen: releaseQueueModalOpen,
    stats: releaseStats,
    openQueueModal: openReleaseQueueModal,
  } = useReleasePublishQueue();
  const activeReleaseTask = releaseTasks.find((item) => item.state === "running") ?? releaseTasks.find((item) => item.state === "queued");

  const currentRoute = findAdminRouteByPath(pathname, search) ?? ADMIN_ROUTES[0];
  const legacyRoute = LEGACY_ADMIN_PAGE_TABS.find(item => item.path === pathname.replace(/\/$/, ""));
  const currentSearch = pathname.replace(/\/$/, "") === "/runtime-config" ? legacyRuntimeConfigTarget(search).search
    : legacyRoute ? legacyAdminPageSearch(legacyRoute, search) : search;
  const activeStateKey = resolveAdminPageTab(currentRoute.key, currentSearch)?.key ?? currentRoute.key;
  const [themeColor, setThemeColor] = useState(() => loadTheme().themeColor);
  const [desktopNavOpen, setDesktopNavOpen] = useState(true);
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [showJsonModal, setShowJsonModal] = useState(false);
  const [showChangePasswordModal, setShowChangePasswordModal] = useState(false);
  const [searchOpen, setSearchOpen] = useState(false);
  const [pageActions, setPageActions] = useState<AdminPageActions | null>(null);
  const [tabs, setTabs] = useState<WorkspaceTab[]>(() =>
    upsertRouteTab(readWorkspaceTabs(), currentRoute, currentSearch),
  );
  const [dirtyTabs, setDirtyTabs] = useState<Set<AdminRouteKey>>(() => new Set());
  const visibleDirtyTabs = useMemo(() => new Set(ADMIN_ROUTES.filter(route => getAdminPageStateKeys(route.key).some(key => dirtyTabs.has(key))).map(route => route.key)), [dirtyTabs]);
  const [refreshVersions, setRefreshVersions] = useState<Partial<Record<AdminRouteKey, number>>>({});
  const tabStatesRef = useRef<Map<AdminRouteKey, unknown>>(new Map());
  const narrow = useNarrowShell();
  const workspace = useRef<HTMLElement>(null);

  const themeConfig = useMemo(() => getAdminThemeConfig(isDark, themeColor), [isDark, themeColor]);
  const shellStyles = useMemo(() => {
    const token = theme.getDesignToken(themeConfig);
    return {
      "--pisa-shell-accent": token.colorPrimary,
      "--pisa-shell-accent-text": token.colorPrimaryText,
      "--pisa-shell-accent-bg": token.colorPrimaryBg,
      "--pisa-shell-warning": token.colorWarningText,
    } as CSSProperties;
  }, [themeConfig]);

  useEffect(() => {
    if (!narrow) setMobileNavOpen(false);
  }, [narrow]);

  const openSearch = useCallback(() => {
    setMobileNavOpen(false);
    setSearchOpen(true);
  }, []);

  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      if (!event.isComposing && !event.altKey && (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        if (!event.repeat) openSearch();
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [openSearch]);

  useEffect(() => {
    setTabs((previous) => upsertRouteTab(previous, currentRoute, currentSearch));
  }, [currentRoute, currentSearch]);

  useEffect(() => {
    writeWorkspaceTabs(tabs);
  }, [tabs]);

  useLayoutEffect(() => {
    workspace.current?.scrollTo(0, 0);
  }, [pathname]);

  const registerPageActions = useCallback((actions: AdminPageActions | null) => {
    setPageActions(actions);
  }, []);

  const getTabState = useCallback(<T,>(key: AdminRouteKey): T | undefined => {
    return tabStatesRef.current.get(key) as T | undefined;
  }, []);

  const setTabState = useCallback(<T,>(key: AdminRouteKey, value: T) => {
    tabStatesRef.current.set(key, value);
  }, []);

  const clearTabState = useCallback((key: AdminRouteKey) => {
    tabStatesRef.current.delete(key);
  }, []);

  const setTabDirty = useCallback((key: AdminRouteKey, dirty: boolean) => {
    setDirtyTabs((previous) => {
      const hasKey = previous.has(key);
      if (hasKey === dirty) return previous;
      const next = new Set(previous);
      if (dirty) next.add(key);
      else next.delete(key);
      return next;
    });
  }, []);

  const confirmIfDirty = useCallback(
    (affectedKeys: AdminRouteKey[], actionLabel: string, onConfirm: () => void) => {
      const dirtyAffected = affectedKeys.filter((key) => visibleDirtyTabs.has(key));
      if (dirtyAffected.length === 0) {
        onConfirm();
        return;
      }
      const names = dirtyAffected
        .map((key) => tabs.find((tab) => tab.key === key)?.title ?? key)
        .join("、");
      modal.confirm({
        title: "存在未保存修改",
        content: `「${names}」有未保存的更改，确认${actionLabel}并放弃这些更改吗？`,
        okText: "放弃修改",
        okButtonProps: { danger: true },
        cancelText: "继续编辑",
        onOk: onConfirm,
      });
    },
    [visibleDirtyTabs, modal, tabs],
  );

  const cleanupTabs = useCallback((keys: AdminRouteKey[]) => {
    const stateKeys = new Set(keys.flatMap(getAdminPageStateKeys));
    for (const key of stateKeys) {
      tabStatesRef.current.delete(key);
    }
    setDirtyTabs((previous) => {
      let changed = false;
      const next = new Set(previous);
      for (const key of stateKeys) {
        if (next.delete(key)) changed = true;
      }
      return changed ? next : previous;
    });
  }, []);

  const handleSelectTab = useCallback(
    (tab: WorkspaceTab) => {
      const target = `${tab.path}${tab.search}`;
      const current = `${pathname}${search}`;
      if (target !== current) {
        navigate(target);
      }
    },
    [navigate, pathname, search],
  );

  const handleCloseTab = useCallback(
    (key: AdminRouteKey) => {
      const target = tabs.find((tab) => tab.key === key);
      if (!target?.closable) return;
      confirmIfDirty([key], "关闭标签", () => {
        const nextActive = getNextActiveTabAfterClose(tabs, key, currentRoute.key);
        setTabs((previous) => previous.filter((tab) => tab.key !== key));
        cleanupTabs([key]);
        if (nextActive) {
          navigate(`${nextActive.path}${nextActive.search}`, { replace: true });
        }
      });
    },
    [cleanupTabs, confirmIfDirty, currentRoute.key, navigate, tabs],
  );

  const handleCloseOthers = useCallback(() => {
    const closingKeys = tabs
      .filter((tab) => tab.closable && tab.key !== currentRoute.key)
      .map((tab) => tab.key);
    if (closingKeys.length === 0) return;
    confirmIfDirty(closingKeys, "关闭其他标签", () => {
      const closingSet = new Set(closingKeys);
      setTabs((previous) => previous.filter((tab) => !closingSet.has(tab.key)));
      cleanupTabs(closingKeys);
    });
  }, [cleanupTabs, confirmIfDirty, currentRoute.key, tabs]);

  const handleCloseRight = useCallback(() => {
    const activeIndex = tabs.findIndex((tab) => tab.key === currentRoute.key);
    if (activeIndex < 0) return;
    const closingKeys = tabs
      .slice(activeIndex + 1)
      .filter((tab) => tab.closable)
      .map((tab) => tab.key);
    if (closingKeys.length === 0) return;
    confirmIfDirty(closingKeys, "关闭右侧标签", () => {
      const closingSet = new Set(closingKeys);
      setTabs((previous) => previous.filter((tab) => !closingSet.has(tab.key)));
      cleanupTabs(closingKeys);
    });
  }, [cleanupTabs, confirmIfDirty, currentRoute.key, tabs]);

  const handleCloseAll = useCallback(() => {
    const closingKeys = tabs.filter((tab) => tab.closable).map((tab) => tab.key);
    if (closingKeys.length === 0) return;
    confirmIfDirty(closingKeys, "关闭全部标签", () => {
      const dashboardTab = tabs.find((tab) => tab.key === "dashboard") ?? tabs[0];
      setTabs(dashboardTab ? [dashboardTab] : []);
      cleanupTabs(closingKeys);
      if (currentRoute.key !== "dashboard") {
        navigate(dashboardTab ? `${dashboardTab.path}${dashboardTab.search}` : "/dashboard", {
          replace: true,
        });
      }
    });
  }, [cleanupTabs, confirmIfDirty, currentRoute.key, navigate, tabs]);

  const handleRefreshCurrent = useCallback(() => {
    const refresh = () => {
      if (pageActions?.refresh) {
        void pageActions.refresh();
        return;
      }
      cleanupTabs([currentRoute.key]);
      if (!currentRoute.hideGlobalActions) {
        void refreshRemote();
      }
      setRefreshVersions((previous) => ({
        ...previous,
        [currentRoute.key]: (previous[currentRoute.key] ?? 0) + 1,
      }));
    };
    if (pageActions?.refresh && resolveAdminPageTab(currentRoute.key, currentSearch)) {
      if (dirtyTabs.has(activeStateKey)) {
        modal.confirm({ title: "存在未保存修改", content: "刷新当前子页面将放弃该子页面的未保存内容，其他子页面不受影响。", okText: "放弃修改", cancelText: "继续编辑", okButtonProps: { danger: true }, onOk: refresh });
      } else refresh();
    } else confirmIfDirty([currentRoute.key], "刷新当前页", refresh);
  }, [activeStateKey, cleanupTabs, confirmIfDirty, currentRoute.hideGlobalActions, currentRoute.key, currentSearch, dirtyTabs, modal, pageActions, refreshRemote]);

  function changeThemeColor(color: string) {
    setThemeColor(color);
    saveTheme({ themeColor: color });
  }

  const layoutContextValue = useMemo(
    () => ({
      themeColor,
      registerPageActions,
      refreshCurrentPage: handleRefreshCurrent,
      getTabState,
      setTabState,
      clearTabState,
      setTabDirty,
    }),
    [themeColor, registerPageActions, handleRefreshCurrent, getTabState, setTabState, clearTabState, setTabDirty],
  );

  function selectSearchResult(result: AdminSearchResult) {
    const tab = tabs.find((item) => item.key === result.routeKey);
    setSearchOpen(false);
    if (result.section) {
      const params = new URLSearchParams(tab?.search);
      params.set("section", result.section);
      navigate({ pathname: result.path, search: params.toString() });
    } else if (tab) {
      handleSelectTab(tab);
    } else {
      navigate(result.path);
    }
  }

  const sidebar = <AdminSidebar
    currentRoute={currentRoute}
    onNavigate={() => setMobileNavOpen(false)}
    onOpenSearch={openSearch}
    getRouteSearch={(key) => tabs.find((tab) => tab.key === key)?.search ?? ""}
  />;
  const currentRefreshVersion = refreshVersions[currentRoute.key] ?? 0;

  return (
    <ConfigProvider locale={zhCN} componentSize="middle" theme={themeConfig}>
      {modalContextHolder}
      <AdminLayoutContext.Provider value={layoutContextValue}><RawRecordProvider><AdminDetailDrawerProvider>
        <div className="pisa-admin-shell" style={shellStyles}>
          {narrow ? (
            <Drawer
              open={mobileNavOpen}
              onClose={() => setMobileNavOpen(false)}
              placement="left"
              width="min(248px, 92vw)"
              closable={false}
              title="管理导航"
              styles={{ header: { display: "none" }, body: { ...shellStyles, padding: 0 } }}
            >
              <div id="pisa-admin-sidebar" className="pisa-shell-mobile-sidebar">{sidebar}</div>
            </Drawer>
          ) : (
            <aside id="pisa-admin-sidebar" className="pisa-shell-desktop-sidebar" hidden={!desktopNavOpen}>
              {sidebar}
            </aside>
          )}
          <div className="pisa-shell-main">
            <AdminShellHeader
              route={currentRoute}
              navOpen={narrow ? mobileNavOpen : desktopNavOpen}
              onToggleNav={() => narrow ? setMobileNavOpen((open) => !open) : setDesktopNavOpen((open) => !open)}
              onOpenSearch={openSearch}
              themeMode={themeMode}
              themeColor={themeColor}
              onThemeModeChange={onThemeModeChange}
              onThemeColorChange={changeThemeColor}
              configLoadFailed={hydrated && Boolean(loadError)}
              onRefresh={handleRefreshCurrent}
              onExport={() => {
                if (pageActions?.exportJson) void pageActions.exportJson();
                else setShowJsonModal(true);
              }}
              onChangePassword={() => setShowChangePasswordModal(true)}
              onLogout={logout}
            />
            <AdminTabBar
              tabs={tabs}
              activeKey={currentRoute.key}
              dirtyKeys={visibleDirtyTabs}
              onSelectTab={handleSelectTab}
              onCloseTab={handleCloseTab}
              onRefreshCurrent={handleRefreshCurrent}
              onCloseOthers={handleCloseOthers}
              onCloseRight={handleCloseRight}
              onCloseAll={handleCloseAll}
            />
            <main ref={workspace} className="pisa-shell-workspace" aria-label="工作区">
              <Suspense fallback={<div className="flex justify-center py-24 text-slate-500">加载中…</div>}>
                <Outlet key={`${currentRoute.key}:${currentRefreshVersion}`} />
              </Suspense>
            </main>
          </div>

          <AdminCommandPalette open={searchOpen} onClose={() => setSearchOpen(false)} onSelect={selectSearchResult} />

          {showJsonModal && (
            <JsonExportModal
              exportData={exportPayload}
              themeColor={themeColor}
              onClose={() => setShowJsonModal(false)}
            />
          )}

          {showChangePasswordModal && (
            <ChangePasswordModal
              themeColor={themeColor}
              onClose={() => setShowChangePasswordModal(false)}
              onSuccess={() => alert("密码已更新，请妥善保管新密码。")}
            />
          )}

          {/* Global Cloud Music Batch Upload & Queue Modal */}
          <CloudMusicUploadModal />
          <ReleasePublishQueueModal />

          <div className="pointer-events-none fixed bottom-5 left-3 right-3 z-50 flex flex-col items-end gap-2 sm:left-auto sm:right-5">
            <CloudMusicMiniPlayer />
            {!releaseQueueModalOpen && (releaseStats.active > 0 || releaseStats.failed > 0) && (
              <button
                type="button"
                onClick={openReleaseQueueModal}
                className="pointer-events-auto flex items-center gap-2.5 rounded-full border border-slate-200 bg-white/95 px-4 py-2.5 shadow-lg backdrop-blur-md hover:border-blue-400 hover:shadow-xl transition-all cursor-pointer"
              >
                <Badge
                  status={releaseStats.active > 0 ? "processing" : "error"}
                />
                <CloudUploadOutlined
                  className={releaseStats.active > 0 ? "text-blue-600 text-base" : "text-red-500 text-base"}
                />
                <span className="text-xs font-bold text-slate-800">
                  {releaseStats.active > 0
                    ? activeReleaseTask
                      ? `发布 ${RELEASE_PLATFORM_LABELS[activeReleaseTask.draft.platform]} ${activeReleaseTask.draft.version} (${activeReleaseTask.overallPercent}%)`
                      : `版本发布后台队列 (${releaseStats.active})`
                    : `版本发布有 ${releaseStats.failed} 项失败`}
                </span>
                <span className="text-[11px] text-blue-600 font-semibold">
                  查看
                </span>
              </button>
            )}

            {!uploadModalOpen && (uploadStats.active > 0 || uploadStats.failed > 0) && (
              <button
                type="button"
                onClick={openQueueView}
                className="pointer-events-auto flex items-center gap-2.5 rounded-full border border-slate-200 bg-white/95 px-4 py-2.5 shadow-lg backdrop-blur-md hover:border-blue-400 hover:shadow-xl transition-all cursor-pointer"
              >
                <Badge
                  status={uploadStats.active > 0 ? "processing" : "error"}
                />
                <CloudUploadOutlined
                  className={uploadStats.active > 0 ? "text-blue-600 text-base" : "text-red-500 text-base"}
                />
                <span className="text-xs font-bold text-slate-800">
                  {uploadStats.active > 0
                    ? `网盘音乐上传中 (${uploadStats.completed}/${uploadStats.total})`
                    : `上传队列有 ${uploadStats.failed} 项失败`}
                </span>
                <span className="text-[11px] text-blue-600 font-semibold">
                  查看
                </span>
              </button>
            )}
          </div>
        </div>
      </AdminDetailDrawerProvider></RawRecordProvider></AdminLayoutContext.Provider>
    </ConfigProvider>
  );
}
