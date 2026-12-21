import { lazy, useState } from "react";
import { Navigate, Route, Routes, useLocation } from "react-router-dom";
import { LEGACY_ADMIN_PAGE_TABS, legacyAdminPageSearch, legacyRuntimeConfigTarget } from "./router/adminPageTabs";
import { ConfigProvider } from "antd";
import zhCN from "antd/locale/zh_CN";
import { getAdminThemeConfig } from "./constants/theme";
import { AuthProvider } from "./auth/AuthContext";
import RequireAuth from "./auth/RequireAuth";
import AdminLayout from "./layouts/AdminLayout";
import { useAdminLayout } from "./layouts/AdminLayoutContext";
import { usePrefersDark } from "./hooks/usePrefersDark";
import { loadTheme, saveTheme, type AdminThemeMode } from "./utils/themeStorage";
import { AdminConfigWorkspaceProvider } from "./state/AdminConfigWorkspaceContext";
import { CloudMusicUploadQueueProvider } from "./state/CloudMusicUploadQueueContext";
import { ReleasePublishQueueProvider } from "./state/ReleasePublishQueueContext";
import InstallationGuard from "./auth/InstallationGuard";
import { CloudMusicPlayerProvider } from "./state/CloudMusicPlayerContext";
import LoginPage from "./components/LoginPage";

const DashboardTab = lazy(() => import("./components/tabs/DashboardTab"));
const InterfaceManagementPage = lazy(() => import("./pages/InterfaceManagementPage"));
const ApiDocsPage = lazy(() => import("./pages/ApiDocsPage"));
const WebsiteRecordsTab = lazy(() => import("./components/tabs/WebsiteRecordsTab"));
const CloudMusicManagementTab = lazy(() => import("./components/tabs/CloudMusicManagementTab"));
const VerificationCodesTab = lazy(() => import("./components/tabs/VerificationCodesTab"));
const ListeningLevelsTab = lazy(() => import("./components/tabs/ListeningLevelsTab"));
const SystemLogsPage = lazy(() => import("./pages/system/SystemLogsPage"));
const AuthConfigPage = lazy(() => import("./pages/system/AuthConfigPage"));
const WebsiteRateLimitPage = lazy(() => import("./pages/system/WebsiteRateLimitPage"));

const TaskCenterPage = lazy(() => import("./pages/tasks/TaskCenterPage"));
const NodeManagementPage = lazy(() => import("./pages/system/NodeManagementPage"));
const SystemStoragePage = lazy(() => import("./pages/system/SystemStoragePage"));
const UpdateManagementPage = lazy(() => import("./pages/UpdateManagementPage"));
const FileManagementPage = lazy(() => import("./pages/FileManagementPage"));
const QualityCatalogPage = lazy(() => import("./pages/QualityCatalogPage"));
const FeedbackPage = lazy(() => import("./pages/FeedbackPage"));
const SystemBasicsPage = lazy(() => import("./pages/system/SystemBasicsPage"));
const SystemGatewayToolsPage = lazy(() => import("./pages/system/SystemGatewayToolsPage"));
const ShareManagementPage = lazy(() => import("./pages/ShareManagementPage"));
const MusicSourcesPage = lazy(() => import("./pages/MusicSourcesPage"));
const ScheduledTasksPage = lazy(() => import("./pages/ScheduledTasksPage"));
const MusicCredentialsPage = lazy(() => import("./pages/MusicCredentialsPage"));
const MusicCredentialPoolPage = lazy(() => import("./pages/MusicCredentialPoolPage"));
const MusicLinkLogsPage = lazy(() => import("./pages/MusicLinkLogsPage"));
const MusicCacheManagementPage = lazy(() => import("./pages/MusicCacheManagementPage"));
const UserManagementPage = lazy(() => import("./pages/UserManagementPage"));
const ContentManagementPage = lazy(() => import("./pages/ContentManagementPage"));
const AnnouncementsManagementPage = lazy(() => import("./pages/AnnouncementsManagementPage"));
const NotificationCenterPage = lazy(() => import("./pages/NotificationCenterPage"));
const FaqManagementPage = lazy(() => import("./pages/FaqManagementPage"));
const SidebarMenuManagementPage = lazy(() => import("./pages/SidebarMenuManagementPage"));
const PlayerThemesPage = lazy(() => import("./pages/PlayerThemesPage"));
const LyricFontsPage = lazy(() => import("./pages/LyricFontsPage"));
const H5ConfigPage = lazy(() => import("./pages/H5ConfigPage"));
const DiscoverConfigPage = lazy(() => import("./pages/DiscoverConfigPage"));
const AppShareWorkspacePage = lazy(() => import("./pages/AppShareWorkspacePage"));
const PlaybackDownloadPage = lazy(() => import("./pages/users/PlaybackDownloadPage"));
const RedemptionCodesPage = lazy(() => import("./pages/RedemptionCodesPage"));
const CheckinManagementPage = lazy(() => import("./pages/CheckinManagementPage"));
const DynamicConfigPage = lazy(() => import("./pages/DynamicConfigPage"));
const EncryptionPage = lazy(() => import("./pages/EncryptionPage"));
const DatabaseMigrationPage = lazy(() => import("./pages/DatabaseMigrationPage"));
const DevicesPage = lazy(() => import("./pages/DevicesPage"));
const ImInboxPage = lazy(() => import("./pages/ImInboxPage"));
const ListenTogetherManagementPage = lazy(() => import("./pages/ListenTogetherManagementPage"));
const ClientLogOverviewPage = lazy(() => import("./pages/clientLogs/ClientLogOverviewPage"));
const ClientDiagnosticLogsPage = lazy(() => import("./pages/clientLogs/ClientDiagnosticLogsPage"));
const ClientFaultDiagnosticsPage = lazy(() => import("./pages/clientLogs/ClientFaultDiagnosticsPage"));
const ClientLogBatchesPage = lazy(() => import("./pages/clientLogs/ClientLogBatchesPage"));
const ClientLogConfigPage = lazy(() => import("./pages/clientLogs/ClientLogConfigPage"));

function LegacyAdminPageRedirect({ legacy }: { legacy: typeof LEGACY_ADMIN_PAGE_TABS[number] }) {
  const { search } = useLocation();
  return <Navigate to={{ pathname: legacy.parentPath, search: legacyAdminPageSearch(legacy, search) }} replace />;
}

function LegacyRuntimeConfigRedirect() {
  const { search } = useLocation();
  const target = legacyRuntimeConfigTarget(search);
  return <Navigate to={{ pathname: target.path, search: target.search }} replace />;
}

function DashboardRoute() {
  const { themeColor } = useAdminLayout();
  return <DashboardTab themeColor={themeColor} />;
}

function WebsiteRecordsRoute() {
  const { themeColor } = useAdminLayout();
  return <WebsiteRecordsTab themeColor={themeColor} />;
}

function CloudMusicRoute() {
  const { themeColor } = useAdminLayout();
  return <CloudMusicManagementTab themeColor={themeColor} />;
}

function VerificationCodesRoute() {
  const { themeColor } = useAdminLayout();
  return <VerificationCodesTab themeColor={themeColor} />;
}

function ListeningLevelsRoute() {
  const { themeColor } = useAdminLayout();
  return <ListeningLevelsTab themeColor={themeColor} />;
}

export default function App() {
  const [themeMode, setThemeMode] = useState(() => loadTheme().mode);
  const isDark = usePrefersDark(themeMode);

  function changeThemeMode(mode: AdminThemeMode) {
    setThemeMode(mode);
    saveTheme({ mode });
  }

  return (
    <ConfigProvider
      locale={zhCN}
      componentSize="middle"
      theme={getAdminThemeConfig(isDark)}
    >
      <InstallationGuard>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route element={<RequireAuth />}>
            <Route
              element={
                <AdminConfigWorkspaceProvider>
                  <CloudMusicUploadQueueProvider>
                    <ReleasePublishQueueProvider>
                      <CloudMusicPlayerProvider>
                        <AdminLayout isDark={isDark} themeMode={themeMode} onThemeModeChange={changeThemeMode} />
                      </CloudMusicPlayerProvider>
                    </ReleasePublishQueueProvider>
                  </CloudMusicUploadQueueProvider>
                </AdminConfigWorkspaceProvider>
              }
            >
              <Route index element={<Navigate to="/dashboard" replace />} />
              <Route path="/dashboard" element={<DashboardRoute />} />
              <Route path="/interface-management" element={<InterfaceManagementPage />} />
              <Route path="/api-docs" element={<ApiDocsPage />} />
              <Route path="/tasks" element={<TaskCenterPage />} />

              <Route path="/users" element={<UserManagementPage />} />
              <Route path="/vip-operations" element={<Navigate to="/users" replace />} />
              <Route path="/verification-codes" element={<VerificationCodesRoute />} />
              <Route path="/listening-levels" element={<ListeningLevelsRoute />} />
              <Route path="/download-quota" element={<PlaybackDownloadPage />} />
              <Route path="/devices" element={<DevicesPage />} />
              <Route path="/im-inbox" element={<ImInboxPage />} />
              <Route path="/messages" element={<Navigate to="/users" replace />} />

              <Route path="/music-sources" element={<MusicSourcesPage />} />
              <Route path="/scheduled-tasks" element={<ScheduledTasksPage />} />
              <Route path="/music-credentials" element={<MusicCredentialsPage />} />
              <Route path="/music-credential-pool" element={<MusicCredentialPoolPage />} />
              <Route path="/music-cache" element={<MusicCacheManagementPage />} />
              <Route path="/music-link-logs" element={<MusicLinkLogsPage />} />
              <Route path="/cloud-music" element={<CloudMusicRoute />} />
              <Route path="/files" element={<FileManagementPage />} />
              <Route path="/quality-catalog" element={<QualityCatalogPage />} />
              <Route path="/shares" element={<ShareManagementPage />} />
              <Route path="/listen-together" element={<ListenTogetherManagementPage />} />

              <Route path="/updates" element={<UpdateManagementPage />} />
              <Route path="/announcements" element={<AnnouncementsManagementPage />} />
              <Route path="/notifications" element={<NotificationCenterPage />} />
              <Route path="/faqs" element={<FaqManagementPage />} />
              <Route path="/content" element={<ContentManagementPage />} />
              <Route path="/sidebar-menus" element={<SidebarMenuManagementPage />} />
              <Route path="/player-themes" element={<PlayerThemesPage />} />
              <Route path="/lyric-fonts" element={<LyricFontsPage />} />
              <Route path="/business-pages" element={<H5ConfigPage />} />
              <Route path="/discover-config" element={<DiscoverConfigPage />} />
              <Route path="/system/discover" element={<Navigate to="/discover-config" replace />} />
              <Route path="/redemption-codes" element={<RedemptionCodesPage />} />
              <Route path="/checkin" element={<CheckinManagementPage />} />

              <Route path="/website-records" element={<WebsiteRecordsRoute />} />
              <Route path="/app-share-records" element={<AppShareWorkspacePage />} />
              <Route path="/feedback" element={<FeedbackPage />} />
              <Route path="/client-logs/overview" element={<ClientLogOverviewPage />} />
              <Route path="/client-logs/diagnostics" element={<ClientDiagnosticLogsPage />} />
              <Route path="/client-logs/faults" element={<ClientFaultDiagnosticsPage />} />
              <Route path="/client-logs/batches" element={<ClientLogBatchesPage />} />
              <Route path="/client-logs/config" element={<ClientLogConfigPage />} />

              <Route path="/system/basic" element={<SystemBasicsPage />} />
              {LEGACY_ADMIN_PAGE_TABS.map(legacy => <Route key={legacy.path} path={legacy.path} element={<LegacyAdminPageRedirect legacy={legacy} />} />)}
              <Route path="/system/gateway" element={<SystemGatewayToolsPage />} />
              <Route path="/system/nodes" element={<NodeManagementPage />} />
              <Route path="/system/storage" element={<SystemStoragePage />} />
              <Route path="/encryption" element={<EncryptionPage />} />
              <Route path="/dynamic-configs" element={<DynamicConfigPage />} />
              <Route path="/runtime-config" element={<LegacyRuntimeConfigRedirect />} />
              <Route path="/system/logs" element={<SystemLogsPage />} />
              <Route path="/system/auth" element={<AuthConfigPage />} />
              <Route path="/system/website-rate-limit" element={<WebsiteRateLimitPage />} />
              <Route path="/database-migration" element={<DatabaseMigrationPage />} />
            </Route>
          </Route>
          <Route path="*" element={<Navigate to="/dashboard" replace />} />
        </Routes>
      </AuthProvider>
      </InstallationGuard>
    </ConfigProvider>
  );
}
