import { Suspense, useCallback, useEffect, useMemo, useState, type ReactNode } from "react";
import { Outlet, useLocation, useNavigate } from "react-router-dom";
import {
  Avatar,
  Badge,
  Button,
  ConfigProvider,
  Drawer,
  Layout,
  Menu,
  type MenuProps,
  Popover,
  Space,
  Tag,
  Typography,
} from "antd";
import {
  AlertOutlined,
  ApiOutlined,
  AppstoreOutlined,
  BgColorsOutlined,
  BugOutlined,
  CalendarOutlined,
  CloudUploadOutlined,
  ControlOutlined,
  CustomerServiceOutlined,
  DashboardOutlined,
  DatabaseOutlined,
  DesktopOutlined,
  DownloadOutlined,
  ExportOutlined,
  FileTextOutlined,
  FolderOutlined,
  GiftOutlined,
  GlobalOutlined,
  KeyOutlined,
  LogoutOutlined,
  MenuOutlined,
  MessageOutlined,
  MobileOutlined,
  NotificationOutlined,
  ReloadOutlined,
  RocketOutlined,
  SafetyCertificateOutlined,
  SafetyOutlined,
  SettingOutlined,
  ShareAltOutlined,
  SlidersOutlined,
  TeamOutlined,
  TrophyOutlined,
  UserOutlined,
} from "@ant-design/icons";
import zhCN from "antd/locale/zh_CN";
import "dayjs/locale/zh-cn";
import dayjs from "dayjs";
import { bgPresets, colorPresets, getAdminThemeConfig } from "../constants/theme";
import { loadTheme, saveTheme } from "../utils/themeStorage";
import { usePrefersDark } from "../hooks/usePrefersDark";
import { useAuth } from "../auth/AuthContext";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { useCloudMusicUploadQueue } from "../state/CloudMusicUploadQueueContext";
import { useReleasePublishQueue } from "../state/ReleasePublishQueueContext";
import {
  AdminLayoutContext,
  type AdminPageActions,
} from "./AdminLayoutContext";
import {
  ADMIN_GROUP_KEYS,
  ADMIN_ROUTES,
  ADMIN_SUBGROUP_KEYS,
  GROUP_TITLE_MAP,
  SUBGROUP_TITLE_MAP,
  findAdminRouteByKey,
  findAdminRouteByPath,
  type AdminRouteKey,
} from "../router/adminRoutes";
import JsonExportModal from "../components/modals/JsonExportModal";
import ChangePasswordModal from "../components/modals/ChangePasswordModal";
import CloudMusicUploadModal from "../components/modals/CloudMusicUploadModal";
import ReleasePublishQueueModal from "../components/modals/ReleasePublishQueueModal";

dayjs.locale("zh-cn");

const { Text } = Typography;

function tabFallback() {
  return (
    <div className="flex items-center justify-center py-24 text-slate-500 font-semibold animate-fade-in-up">
      加载中…
    </div>
  );
}

const initialTheme = loadTheme();

export default function AdminLayout() {
  const isDark = usePrefersDark();
  const { logout } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();
  const { loadError, hydrated, refreshRemote, exportPayload } = useAdminConfigWorkspace();
  const { modalOpen: uploadModalOpen, stats: uploadStats, openQueueView } = useCloudMusicUploadQueue();
  const {
    tasks: releaseTasks,
    queueModalOpen: releaseQueueModalOpen,
    stats: releaseStats,
    openQueueModal: openReleaseQueueModal,
  } = useReleasePublishQueue();
  const activeReleaseTask = releaseTasks.find((item) => item.state === "running") ?? releaseTasks.find((item) => item.state === "queued");

  const [themeColor, setThemeColor] = useState(initialTheme.themeColor);
  const [bgIndex, setBgIndex] = useState(initialTheme.bgIndex);
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [showJsonModal, setShowJsonModal] = useState(false);
  const [showChangePasswordModal, setShowChangePasswordModal] = useState(false);
  const [pageActions, setPageActions] = useState<AdminPageActions | null>(null);

  const currentRoute = useMemo(
    () => findAdminRouteByPath(location.pathname) ?? ADMIN_ROUTES[0],
    [location.pathname],
  );
  const currentTab = currentRoute.key;

  const [openKeys, setOpenKeys] = useState<string[]>(() => [
    ...ADMIN_GROUP_KEYS,
    ...ADMIN_SUBGROUP_KEYS,
  ]);

  useEffect(() => {
    const keys: string[] = [];
    if (currentRoute.groupKey) keys.push(currentRoute.groupKey);
    if (currentRoute.subGroupKey) keys.push(currentRoute.subGroupKey);
    if (keys.length === 0) return;
    setOpenKeys((prev) => {
      const next = [...prev];
      let changed = false;
      for (const key of keys) {
        if (!next.includes(key)) {
          next.push(key);
          changed = true;
        }
      }
      return changed ? next : prev;
    });
  }, [currentRoute.groupKey, currentRoute.subGroupKey]);

  useEffect(() => {
    saveTheme({ themeColor, bgIndex });
  }, [themeColor, bgIndex]);

  const registerPageActions = useCallback((actions: AdminPageActions | null) => {
    setPageActions(actions);
  }, []);

  const menuItems: MenuProps["items"] = useMemo(() => {
    const leaf = (key: AdminRouteKey, icon: ReactNode) => {
      const route = findAdminRouteByKey(key);
      return { key, icon, label: route?.title ?? key };
    };

    return [
      leaf("dashboard", <DashboardOutlined />),
      leaf("apiDocs", <ApiOutlined />),
      leaf("tasks", <CloudUploadOutlined />),
      {
        key: "account_group",
        icon: <TeamOutlined />,
        label: GROUP_TITLE_MAP.account_group,
        children: [
          {
            key: "account_identity",
            icon: <UserOutlined />,
            label: SUBGROUP_TITLE_MAP.account_identity,
            children: [
              leaf("users", <UserOutlined />),
              leaf("userAssets", <UserOutlined />),
              leaf("vipOperations", <TrophyOutlined />),
              leaf("verificationCodes", <KeyOutlined />),
              leaf("listeningLevels", <TrophyOutlined />),
            ],
          },
          {
            key: "account_permission",
            icon: <SafetyOutlined />,
            label: SUBGROUP_TITLE_MAP.account_permission,
            children: [
              leaf("downloadPermissions", <SafetyOutlined />),
              leaf("downloadQuota", <DownloadOutlined />),
            ],
          },
          {
            key: "account_device",
            icon: <DesktopOutlined />,
            label: SUBGROUP_TITLE_MAP.account_device,
            children: [
              leaf("devices", <DesktopOutlined />),
              leaf("messages", <MessageOutlined />),
            ],
          },
        ],
      },
      {
        key: "content_group",
        icon: <CustomerServiceOutlined />,
        label: GROUP_TITLE_MAP.content_group,
        children: [
          {
            key: "content_assets",
            icon: <FolderOutlined />,
            label: SUBGROUP_TITLE_MAP.content_assets,
            children: [
              leaf("musicSources", <CustomerServiceOutlined />),
              leaf("cloudMusic", <CloudUploadOutlined />),
              leaf("files", <FolderOutlined />),
            ],
          },
          {
            key: "content_interaction",
            icon: <ShareAltOutlined />,
            label: SUBGROUP_TITLE_MAP.content_interaction,
            children: [
              leaf("shares", <ShareAltOutlined />),
              leaf("listenTogether", <TeamOutlined />),
            ],
          },
        ],
      },
      {
        key: "operation_group",
        icon: <RocketOutlined />,
        label: GROUP_TITLE_MAP.operation_group,
        children: [
          {
            key: "operation_publish",
            icon: <CloudUploadOutlined />,
            label: SUBGROUP_TITLE_MAP.operation_publish,
            children: [
              leaf("update", <CloudUploadOutlined />),
              leaf("announcements", <NotificationOutlined />),
              leaf("content", <FileTextOutlined />),
              leaf("appShare", <ShareAltOutlined />),
            ],
          },
          {
            key: "operation_display",
            icon: <BgColorsOutlined />,
            label: SUBGROUP_TITLE_MAP.operation_display,
            children: [
              leaf("sidebarMenus", <MenuOutlined />),
              leaf("businessPages", <MobileOutlined />),
            ],
          },
          {
            key: "operation_growth",
            icon: <RocketOutlined />,
            label: SUBGROUP_TITLE_MAP.operation_growth,
            children: [
              leaf("redemptionCodes", <GiftOutlined />),
              leaf("checkin", <CalendarOutlined />),
            ],
          },
        ],
      },
      {
        key: "analytics_group",
        icon: <AlertOutlined />,
        label: GROUP_TITLE_MAP.analytics_group,
        children: [
          {
            key: "analytics_traffic",
            icon: <GlobalOutlined />,
            label: SUBGROUP_TITLE_MAP.analytics_traffic,
            children: [
              leaf("websiteRecords", <GlobalOutlined />),
              leaf("appShareRecords", <ShareAltOutlined />),
            ],
          },
          {
            key: "analytics_download",
            icon: <DownloadOutlined />,
            label: SUBGROUP_TITLE_MAP.analytics_download,
            children: [leaf("songDownloads", <DownloadOutlined />)],
          },
          {
            key: "analytics_feedback",
            icon: <MessageOutlined />,
            label: SUBGROUP_TITLE_MAP.analytics_feedback,
            children: [
              leaf("feedback", <MessageOutlined />),
              leaf("faultReports", <BugOutlined />),
            ],
          },
        ],
      },
      {
        key: "system_group",
        icon: <SettingOutlined />,
        label: GROUP_TITLE_MAP.system_group,
        children: [
          {
            key: "system_app",
            icon: <AppstoreOutlined />,
            label: SUBGROUP_TITLE_MAP.system_app,
            children: [
              leaf("systemAvailability", <SettingOutlined />),
              leaf("systemEmail", <NotificationOutlined />),
              leaf("systemBootstrap", <DesktopOutlined />),
              leaf("systemDiscover", <GlobalOutlined />),
            ],
          },
          {
            key: "system_gateway",
            icon: <ApiOutlined />,
            label: SUBGROUP_TITLE_MAP.system_gateway,
            children: [
              leaf("systemGateway", <ApiOutlined />),
              leaf("encryption", <SafetyCertificateOutlined />),
              leaf("decryptTool", <KeyOutlined />),
            ],
          },
          {
            key: "system_runtime",
            icon: <DatabaseOutlined />,
            label: SUBGROUP_TITLE_MAP.system_runtime,
            children: [
              leaf("dynamicConfig", <ControlOutlined />),
              leaf("runtimeConfig", <SlidersOutlined />),
              leaf("databaseMigration", <DatabaseOutlined />),
            ],
          },
        ],
      },
    ];
  }, []);

  const handleMenuClick: MenuProps["onClick"] = ({ key }) => {
    const route = findAdminRouteByKey(key);
    if (route) {
      navigate(route.path);
      setMobileNavOpen(false);
    }
  };

  const themePanel = (
    <div className="w-64 p-2 space-y-4">
      <div>
        <Text strong className="text-xs text-slate-500 uppercase tracking-wider block mb-2">
          背景色调
        </Text>
        <div className="grid grid-cols-4 gap-2">
          {bgPresets.map((bg, idx) => (
            <button
              key={idx}
              type="button"
              onClick={() => {
                setBgIndex(idx);
                saveTheme({ themeColor, bgIndex: idx });
              }}
              className={`h-7 rounded-lg border-2 transition-all ${
                bgIndex === idx ? "border-slate-800 scale-110 shadow-sm" : "border-transparent hover:scale-105"
              } bg-gradient-to-r ${bg.base}`}
            />
          ))}
        </div>
      </div>

      <div>
        <Text strong className="text-xs text-slate-500 uppercase tracking-wider block mb-2">
          主色调 (Theme Color)
        </Text>
        <div className="grid grid-cols-4 gap-2">
          {colorPresets.map((color) => (
            <button
              key={color}
              type="button"
              onClick={() => {
                setThemeColor(color);
                saveTheme({ themeColor: color, bgIndex });
              }}
              className={`h-7 rounded-lg border-2 transition-all ${
                themeColor === color ? "border-slate-800 scale-110 shadow-sm" : "border-transparent hover:scale-105"
              }`}
              style={{ backgroundColor: color }}
            />
          ))}
          <div
            className={`relative h-7 rounded-lg overflow-hidden border-2 transition-all cursor-pointer ${
              !colorPresets.includes(themeColor)
                ? "border-slate-800 scale-110 shadow-sm"
                : "border-slate-200 hover:border-slate-400"
            }`}
          >
            <div className="absolute inset-0 bg-gradient-to-tr from-red-500 via-green-500 to-blue-500 pointer-events-none" />
            <div className="absolute inset-0.5 bg-white rounded-md pointer-events-none flex items-center justify-center">
              <div className="w-3.5 h-3.5 rounded-sm" style={{ backgroundColor: themeColor }} />
            </div>
            <input
              type="color"
              value={colorPresets.includes(themeColor) ? "#ffffff" : themeColor}
              onChange={(e) => {
                setThemeColor(e.target.value);
                saveTheme({ themeColor: e.target.value, bgIndex });
              }}
              className="absolute inset-[-10px] w-12 h-12 opacity-0 cursor-pointer"
            />
          </div>
        </div>
      </div>
    </div>
  );

  const sidebarContent = (
    <div className="flex h-full flex-col justify-between">
      <div className="flex flex-col min-h-0 flex-1">
        {/* Top Branding */}
        <div className="flex h-16 shrink-0 items-center justify-between px-5 border-b border-slate-200/80 bg-white/40">
          <div className="flex items-center gap-2.5 min-w-0">
            <Avatar
              shape="square"
              size={32}
              src="/pisamusic_icon_1024.png"
              className="rounded-lg shadow-2xs border border-slate-200/80 shrink-0 bg-white p-0.5"
            />
            <span className="font-extrabold text-base tracking-tight text-slate-800 truncate">
              PisaAdmin
            </span>
          </div>

          <Popover content={themePanel} trigger="click" placement="bottomRight">
            <Button
              type="text"
              shape="circle"
              size="small"
              icon={<BgColorsOutlined />}
              title="切换主题与配色"
            />
          </Popover>
        </div>

        {/* Ant Design Menu */}
        <div className="flex-1 overflow-y-auto py-2">
          <Menu
            mode="inline"
            selectedKeys={[currentTab]}
            openKeys={openKeys}
            onOpenChange={setOpenKeys}
            onClick={handleMenuClick}
            items={menuItems}
            className="!border-r-0 !bg-transparent font-medium"
          />
        </div>
      </div>

      {/* Sider Footer */}
      <div className="p-3 shrink-0 border-t border-slate-200/80 bg-white/40 space-y-2">
        <div className="flex items-center justify-between px-1">
          <Badge
            status="processing"
            color="green"
            text={<span className="text-[11px] text-slate-500 font-medium">运行状态</span>}
          />
          <Tag color="success" className="!mr-0 font-bold font-mono text-[10px]">
            Production
          </Tag>
        </div>
        <div className="flex gap-2 pt-0.5">
          <Button
            size="small"
            icon={<KeyOutlined />}
            className="flex-1 text-xs"
            onClick={() => {
              setShowChangePasswordModal(true);
              setMobileNavOpen(false);
            }}
          >
            修改密码
          </Button>
          <Button
            size="small"
            danger
            icon={<LogoutOutlined />}
            className="flex-1 text-xs"
            onClick={logout}
          >
            退出
          </Button>
        </div>
      </div>
    </div>
  );

  return (
    <ConfigProvider
      locale={zhCN}
      componentSize="middle"
      theme={getAdminThemeConfig(isDark, themeColor)}
    >
      <AdminLayoutContext.Provider value={{ themeColor, registerPageActions }}>
        <div className="relative min-h-dvh w-full font-sans text-slate-800 dark:text-slate-100">
          {/* Background Gradients */}
          <div
            className={`fixed inset-0 z-[-1] bg-gradient-to-br ${bgPresets[bgIndex].base} ${bgPresets[bgIndex].darkBase} transition-colors duration-700`}
          >
            <div
              className={`absolute top-[-10%] left-[-10%] w-96 h-96 ${bgPresets[bgIndex].blob1} rounded-full mix-blend-multiply dark:mix-blend-screen filter blur-3xl opacity-70 dark:opacity-40 animate-[pulse_8s_ease-in-out_infinite] transition-colors duration-700`}
            />
            <div
              className={`absolute top-[20%] right-[-10%] w-96 h-96 ${bgPresets[bgIndex].blob2} rounded-full mix-blend-multiply dark:mix-blend-screen filter blur-3xl opacity-70 dark:opacity-40 animate-[pulse_10s_ease-in-out_infinite_reverse] transition-colors duration-700`}
            />
            <div
              className={`absolute bottom-[-20%] left-[20%] w-96 h-96 ${bgPresets[bgIndex].blob3} rounded-full mix-blend-multiply dark:mix-blend-screen filter blur-3xl opacity-70 dark:opacity-40 animate-[pulse_9s_ease-in-out_infinite] transition-colors duration-700`}
            />
          </div>

          <Layout className="min-h-dvh bg-transparent">
            {/* Mobile Drawer Navigation */}
            <Drawer
              open={mobileNavOpen}
              onClose={() => setMobileNavOpen(false)}
              placement="left"
              width={240}
              styles={{ body: { padding: 0 } }}
              className="lg:hidden"
            >
              {sidebarContent}
            </Drawer>

            {/* Desktop Sider */}
            <Layout.Sider
              width={240}
              theme={isDark ? "dark" : "light"}
              className="!hidden lg:!flex !fixed !inset-y-0 !left-0 !z-20 !bg-white/70 dark:!bg-slate-900/75 !backdrop-blur-2xl !border-r !border-slate-200/80 dark:!border-slate-700/70 !shadow-sm flex-col"
            >
              {sidebarContent}
            </Layout.Sider>

            {/* Main Layout Area */}
            <Layout className="min-w-0 flex-1 lg:ml-[240px] bg-transparent flex flex-col min-h-dvh">
              <Layout.Header className="sticky top-0 z-10 flex h-16 shrink-0 items-center justify-between border-b border-slate-200/80 dark:border-slate-700/70 bg-white/70 dark:bg-slate-900/75 px-4 backdrop-blur-xl sm:px-8">
                <div className="flex min-w-0 items-center gap-3">
                  <Button
                    type="text"
                    icon={<MenuOutlined />}
                    className="lg:hidden shrink-0"
                    onClick={() => setMobileNavOpen(true)}
                  />
                  <div className="min-w-0 flex items-center gap-2">
                    {currentRoute.groupTitle && (
                      <>
                        <span className="text-slate-400 text-sm font-medium">
                          {currentRoute.groupTitle}
                        </span>
                        <span className="text-slate-300 text-xs">/</span>
                      </>
                    )}
                    {currentRoute.subGroupTitle && (
                      <>
                        <span className="text-slate-400 text-sm font-medium">
                          {currentRoute.subGroupTitle}
                        </span>
                        <span className="text-slate-300 text-xs">/</span>
                      </>
                    )}
                    <span className="truncate text-lg font-bold text-slate-800">
                      {currentRoute.title}
                    </span>
                    {hydrated && loadError && !currentRoute.hideGlobalActions && (
                      <Tag color="warning" className="!mr-0 text-xs">
                        配置加载失败 (已使用本地默认)
                      </Tag>
                    )}
                  </div>
                </div>

                {!currentRoute.hideGlobalActions && (
                  <Space>
                    <Button
                      icon={<ReloadOutlined />}
                      onClick={() => {
                        if (pageActions?.refresh) {
                          void pageActions.refresh();
                        } else {
                          void refreshRemote();
                        }
                      }}
                    >
                      重新拉取
                    </Button>
                    <Button
                      type="primary"
                      icon={<ExportOutlined />}
                      onClick={() => {
                        if (pageActions?.exportJson) {
                          void pageActions.exportJson();
                        } else {
                          setShowJsonModal(true);
                        }
                      }}
                    >
                      导出 JSON 配置
                    </Button>
                  </Space>
                )}
              </Layout.Header>

              <Layout.Content className="relative flex-1 min-w-0 p-4">
                <div className="w-full pb-10">
                  <Suspense fallback={tabFallback()}>
                    <Outlet />
                  </Suspense>
                </div>
              </Layout.Content>
            </Layout>
          </Layout>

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
