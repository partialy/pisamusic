import { lazy, useState } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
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
import LoginPage from "./components/LoginPage";

const DashboardTab = lazy(() => import("./components/tabs/DashboardTab"));
const ApiDocsPage = lazy(() => import("./pages/ApiDocsPage"));
const WebsiteRecordsTab = lazy(() => import("./components/tabs/WebsiteRecordsTab"));
const CloudMusicManagementTab = lazy(() => import("./components/tabs/CloudMusicManagementTab"));
const VerificationCodesTab = lazy(() => import("./components/tabs/VerificationCodesTab"));
const ListeningLevelsTab = lazy(() => import("./components/tabs/ListeningLevelsTab"));
const RuntimeConfigTab = lazy(() => import("./components/tabs/RuntimeConfigTab"));

const TaskCenterPage = lazy(() => import("./pages/tasks/TaskCenterPage"));
const UserAssetsPage = lazy(() => import("./pages/users/UserAssetsPage"));
const DownloadPermissionsPage = lazy(() => import("./pages/users/DownloadPermissionsPage"));
const DownloadQuotaPage = lazy(() => import("./pages/users/DownloadQuotaPage"));
const SystemAvailabilityPage = lazy(() => import("./pages/system/SystemAvailabilityPage"));
const SystemEmailPage = lazy(() => import("./pages/system/SystemEmailPage"));
const SystemBootstrapPage = lazy(() => import("./pages/system/SystemBootstrapPage"));
const H5ApiProxyPage = lazy(() => import("./pages/system/H5ApiProxyPage"));
const SystemFeedbackFormPage = lazy(() => import("./pages/system/SystemFeedbackFormPage"));
const SystemDiscoverPage = lazy(() => import("./pages/system/SystemDiscoverPage"));
const SystemGatewayPage = lazy(() => import("./pages/system/SystemGatewayPage"));
const SystemStoragePage = lazy(() => import("./pages/system/SystemStoragePage"));
const DecryptToolPage = lazy(() => import("./pages/system/DecryptToolPage"));
const AppShareRecordsPage = lazy(() => import("./pages/AppShareRecordsPage"));
const AppSharePage = lazy(() => import("./pages/AppSharePage"));
const UpdateManagementPage = lazy(() => import("./pages/UpdateManagementPage"));
const FileManagementPage = lazy(() => import("./pages/FileManagementPage"));
const FeedbackManagementPage = lazy(() => import("./pages/FeedbackManagementPage"));
const FaultReportsPage = lazy(() => import("./pages/FaultReportsPage"));
const ShareManagementPage = lazy(() => import("./pages/ShareManagementPage"));
const MusicSourcesPage = lazy(() => import("./pages/MusicSourcesPage"));
const ScheduledTasksPage = lazy(() => import("./pages/ScheduledTasksPage"));
const MusicCredentialsPage = lazy(() => import("./pages/MusicCredentialsPage"));
const MusicLinkLogsPage = lazy(() => import("./pages/MusicLinkLogsPage"));
const MusicCacheManagementPage = lazy(() => import("./pages/MusicCacheManagementPage"));
const SongDownloadsPage = lazy(() => import("./pages/SongDownloadsPage"));
const UserManagementPage = lazy(() => import("./pages/UserManagementPage"));
const ContentManagementPage = lazy(() => import("./pages/ContentManagementPage"));
const AnnouncementsManagementPage = lazy(() => import("./pages/AnnouncementsManagementPage"));
const FaqManagementPage = lazy(() => import("./pages/FaqManagementPage"));
const SidebarMenuManagementPage = lazy(() => import("./pages/SidebarMenuManagementPage"));
const BusinessPagesPage = lazy(() => import("./pages/BusinessPagesPage"));
const RedemptionCodesPage = lazy(() => import("./pages/RedemptionCodesPage"));
const CheckinManagementPage = lazy(() => import("./pages/CheckinManagementPage"));
const DynamicConfigPage = lazy(() => import("./pages/DynamicConfigPage"));
const EncryptionPage = lazy(() => import("./pages/EncryptionPage"));
const DatabaseMigrationPage = lazy(() => import("./pages/DatabaseMigrationPage"));
const DevicesPage = lazy(() => import("./pages/DevicesPage"));
const ListenTogetherManagementPage = lazy(() => import("./pages/ListenTogetherManagementPage"));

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

function RuntimeConfigRoute() {
  const { themeColor } = useAdminLayout();
  return <RuntimeConfigTab themeColor={themeColor} />;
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
                      <AdminLayout isDark={isDark} themeMode={themeMode} onThemeModeChange={changeThemeMode} />
                    </ReleasePublishQueueProvider>
                  </CloudMusicUploadQueueProvider>
                </AdminConfigWorkspaceProvider>
              }
            >
              <Route index element={<Navigate to="/dashboard" replace />} />
              <Route path="/dashboard" element={<DashboardRoute />} />
              <Route path="/api-docs" element={<ApiDocsPage />} />
              <Route path="/tasks" element={<TaskCenterPage />} />

              <Route path="/users" element={<UserManagementPage />} />
              <Route path="/user-assets" element={<UserAssetsPage />} />
              <Route path="/vip-operations" element={<Navigate to="/users" replace />} />
              <Route path="/verification-codes" element={<VerificationCodesRoute />} />
              <Route path="/listening-levels" element={<ListeningLevelsRoute />} />
              <Route path="/download-permissions" element={<DownloadPermissionsPage />} />
              <Route path="/download-quota" element={<DownloadQuotaPage />} />
              <Route path="/devices" element={<DevicesPage />} />
              <Route path="/messages" element={<Navigate to="/users" replace />} />

              <Route path="/music-sources" element={<MusicSourcesPage />} />
              <Route path="/scheduled-tasks" element={<ScheduledTasksPage />} />
              <Route path="/music-credentials" element={<MusicCredentialsPage />} />
              <Route path="/music-cache" element={<MusicCacheManagementPage />} />
              <Route path="/music-link-logs" element={<MusicLinkLogsPage />} />
              <Route path="/cloud-music" element={<CloudMusicRoute />} />
              <Route path="/files" element={<FileManagementPage />} />
              <Route path="/shares" element={<ShareManagementPage />} />
              <Route path="/listen-together" element={<ListenTogetherManagementPage />} />

              <Route path="/updates" element={<UpdateManagementPage />} />
              <Route path="/announcements" element={<AnnouncementsManagementPage />} />
              <Route path="/faqs" element={<FaqManagementPage />} />
              <Route path="/content" element={<ContentManagementPage />} />
              <Route path="/app-share" element={<AppSharePage />} />
              <Route path="/sidebar-menus" element={<SidebarMenuManagementPage />} />
              <Route path="/business-pages" element={<BusinessPagesPage />} />
              <Route path="/redemption-codes" element={<RedemptionCodesPage />} />
              <Route path="/checkin" element={<CheckinManagementPage />} />

              <Route path="/website-records" element={<WebsiteRecordsRoute />} />
              <Route path="/app-share-records" element={<AppShareRecordsPage />} />
              <Route path="/song-downloads" element={<SongDownloadsPage />} />
              <Route path="/feedback" element={<FeedbackManagementPage />} />
              <Route path="/fault-reports" element={<FaultReportsPage />} />

              <Route path="/system/availability" element={<SystemAvailabilityPage />} />
              <Route path="/system/email" element={<SystemEmailPage />} />
              <Route path="/system/bootstrap" element={<SystemBootstrapPage />} />
              <Route path="/system/h5-api-proxy" element={<H5ApiProxyPage />} />
              <Route path="/system/feedback-form" element={<SystemFeedbackFormPage />} />
              <Route path="/system/discover" element={<SystemDiscoverPage />} />
              <Route path="/system/gateway" element={<SystemGatewayPage />} />
              <Route path="/system/storage" element={<SystemStoragePage />} />
              <Route path="/encryption" element={<EncryptionPage />} />
              <Route path="/decrypt-tool" element={<DecryptToolPage />} />
              <Route path="/dynamic-configs" element={<DynamicConfigPage />} />
              <Route path="/runtime-config" element={<RuntimeConfigRoute />} />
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
