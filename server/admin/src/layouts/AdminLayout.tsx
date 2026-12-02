import { Suspense, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { Outlet, useLocation } from "react-router-dom";
import { Badge, ConfigProvider, Drawer, theme } from "antd";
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
import { AdminLayoutContext, type AdminPageActions } from "./AdminLayoutContext";
import { ADMIN_ROUTES, findAdminRouteByPath } from "../router/adminRoutes";
import JsonExportModal from "../components/modals/JsonExportModal";
import ChangePasswordModal from "../components/modals/ChangePasswordModal";
import CloudMusicUploadModal from "../components/modals/CloudMusicUploadModal";
import ReleasePublishQueueModal from "../components/modals/ReleasePublishQueueModal";
import AdminShellHeader from "./AdminShellHeader";
import AdminSidebar from "./AdminSidebar";
import "./adminShell.css";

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
  const { pathname } = useLocation();
  const { loadError, hydrated, refreshRemote, exportPayload } = useAdminConfigWorkspace();
  const { modalOpen: uploadModalOpen, stats: uploadStats, openQueueView } = useCloudMusicUploadQueue();
  const {
    tasks: releaseTasks,
    queueModalOpen: releaseQueueModalOpen,
    stats: releaseStats,
    openQueueModal: openReleaseQueueModal,
  } = useReleasePublishQueue();
  const activeReleaseTask = releaseTasks.find((item) => item.state === "running") ?? releaseTasks.find((item) => item.state === "queued");

  const currentRoute = findAdminRouteByPath(pathname) ?? ADMIN_ROUTES[0];
  const [themeColor, setThemeColor] = useState(() => loadTheme().themeColor);
  const [desktopNavOpen, setDesktopNavOpen] = useState(true);
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [showJsonModal, setShowJsonModal] = useState(false);
  const [showChangePasswordModal, setShowChangePasswordModal] = useState(false);
  const [pageActions, setPageActions] = useState<AdminPageActions | null>(null);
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

  useLayoutEffect(() => {
    workspace.current?.scrollTo(0, 0);
  }, [pathname]);

  const registerPageActions = useCallback((actions: AdminPageActions | null) => {
    setPageActions(actions);
  }, []);

  function changeThemeColor(color: string) {
    setThemeColor(color);
    saveTheme({ themeColor: color });
  }

  const sidebar = <AdminSidebar currentRoute={currentRoute} onNavigate={() => setMobileNavOpen(false)} />;

  return (
    <ConfigProvider locale={zhCN} componentSize="middle" theme={themeConfig}>
      <AdminLayoutContext.Provider value={{ themeColor, registerPageActions }}>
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
              themeMode={themeMode}
              themeColor={themeColor}
              onThemeModeChange={onThemeModeChange}
              onThemeColorChange={changeThemeColor}
              configLoadFailed={hydrated && Boolean(loadError)}
              onRefresh={() => void (pageActions?.refresh ?? refreshRemote)()}
              onExport={() => {
                if (pageActions?.exportJson) void pageActions.exportJson();
                else setShowJsonModal(true);
              }}
              onChangePassword={() => setShowChangePasswordModal(true)}
              onLogout={logout}
            />
            <div className="pisa-shell-tab-strip">
              <span className="pisa-shell-current-tab" aria-current="page">{currentRoute.title}</span>
            </div>
            <main ref={workspace} className="pisa-shell-workspace" aria-label="工作区">
              <Suspense fallback={<div className="flex justify-center py-24 text-slate-500">加载中…</div>}>
                <Outlet />
              </Suspense>
            </main>
          </div>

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

          {/* Global Floating Queue Status Pills when modals are closed */}
          {((!uploadModalOpen && (uploadStats.active > 0 || uploadStats.failed > 0)) ||
            (!releaseQueueModalOpen && (releaseStats.active > 0 || releaseStats.failed > 0))) && (
            <div className="fixed bottom-5 right-5 z-50 flex flex-col items-end gap-2">
              {!releaseQueueModalOpen && (releaseStats.active > 0 || releaseStats.failed > 0) && (
                <button
                  type="button"
                  onClick={openReleaseQueueModal}
                  className="flex items-center gap-2.5 rounded-full border border-slate-200 bg-white/95 px-4 py-2.5 shadow-lg backdrop-blur-md hover:border-blue-400 hover:shadow-xl transition-all cursor-pointer"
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
                        ? `发布 ${activeReleaseTask.draft.platform === "desktop" ? "PC" : "Android"} ${activeReleaseTask.draft.version} (${activeReleaseTask.overallPercent}%)`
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
                  className="flex items-center gap-2.5 rounded-full border border-slate-200 bg-white/95 px-4 py-2.5 shadow-lg backdrop-blur-md hover:border-blue-400 hover:shadow-xl transition-all cursor-pointer"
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
          )}
        </div>
      </AdminLayoutContext.Provider>
    </ConfigProvider>
  );
}
