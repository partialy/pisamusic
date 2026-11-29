import { useMemo, useState } from "react";
import { Card, DatePicker, Input, InputNumber, Space, Switch } from "antd";
import { DesktopOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { useAdminConfigWorkspace } from "../../state/AdminConfigWorkspaceContext";
import SystemSectionCard from "../../components/system/SystemSectionCard";

const DEFAULT_DESKTOP_UPDATER = {
  enabled: true,
  feedBaseUrl: "https://pm.hs.partialy.cn/api/config/desktop-updates/win32/x64",
  checkOnStartup: true,
  startupDelayMs: 15000,
};

export default function SystemBootstrapPage() {
  const { appConfig, appConfigServer, updateSection, saveConfigSections } =
    useAdminConfigWorkspace();
  const [saving, setSaving] = useState(false);

  const dirty = useMemo(() => {
    const pick = (config: typeof appConfig) => ({
      version: config.bootstrap.version,
      updatedAt: config.bootstrap.updatedAt,
      updater: config.bootstrap.updater,
    });
    return JSON.stringify(pick(appConfig)) !== JSON.stringify(pick(appConfigServer));
  }, [appConfig, appConfigServer]);

  const desktopUpdater = appConfig.bootstrap.updater?.desktop ?? DEFAULT_DESKTOP_UPDATER;

  const updateDesktopUpdater = (patch: Partial<typeof desktopUpdater>) => {
    updateSection("bootstrap", "updater", {
      ...(appConfig.bootstrap.updater ?? {}),
      desktop: { ...desktopUpdater, ...patch },
    });
  };

  const handleSave = async () => {
    await saveConfigSections(
      {
        bootstrap: {
          version: appConfig.bootstrap.version,
          updatedAt: appConfig.bootstrap.updatedAt,
          updater: appConfig.bootstrap.updater,
        },
      },
      setSaving,
      "保存启动与更新配置失败",
    );
  };

  return (
    <SystemSectionCard
      title={
        <div className="flex items-center gap-2">
          <DesktopOutlined className="text-purple-500 text-lg" />
          <span className="text-lg font-bold text-slate-800">启动与更新</span>
        </div>
      }
      dirty={dirty}
      saving={saving}
      saveText="保存启动与更新"
      onSave={() => void handleSave()}
    >
      <div className="space-y-5">
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1.5">
              启动配置版本号 (Version)
            </label>
            <Input
              value={appConfig.bootstrap.version}
              onChange={(e) => updateSection("bootstrap", "version", e.target.value)}
              className="font-mono text-xs"
            />
          </div>
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1.5">
              配置更新时间
            </label>
            <DatePicker
              showTime={{ format: "HH:mm" }}
              format="YYYY-MM-DD HH:mm"
              value={appConfig.bootstrap.updatedAt ? dayjs(appConfig.bootstrap.updatedAt) : null}
              onChange={(val) =>
                updateSection("bootstrap", "updatedAt", val ? val.valueOf() : 0)
              }
              className="w-full font-mono"
              placeholder="选择更新时间"
            />
          </div>
        </div>

        <Card
          size="small"
          bordered={false}
          title={
            <div className="flex items-center justify-between w-full gap-2">
              <Space>
                <DesktopOutlined className="text-purple-500" />
                <span className="text-xs font-bold text-slate-700">PC 桌面端自动更新下发</span>
              </Space>
              <Switch
                checked={desktopUpdater.enabled}
                onChange={(val) => updateDesktopUpdater({ enabled: val })}
              />
            </div>
          }
          className="rounded-xl border border-slate-200 bg-slate-50/50"
        >
          <div className="space-y-3">
            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1">
                自动更新 Feed 地址
              </label>
              <Input
                value={desktopUpdater.feedBaseUrl}
                onChange={(e) => updateDesktopUpdater({ feedBaseUrl: e.target.value })}
                className="font-mono text-xs"
                placeholder={DEFAULT_DESKTOP_UPDATER.feedBaseUrl}
              />
            </div>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 items-center">
              <div className="flex items-center justify-between px-3 py-2 rounded-lg bg-white border border-slate-200">
                <span className="text-xs text-slate-700 font-medium">启动时自动检查</span>
                <Switch
                  checked={desktopUpdater.checkOnStartup}
                  onChange={(val) => updateDesktopUpdater({ checkOnStartup: val })}
                />
              </div>
              <div>
                <span className="text-xs text-slate-700 font-medium">启动延迟检查 (毫秒)</span>
                <InputNumber
                  min={0}
                  value={desktopUpdater.startupDelayMs}
                  onChange={(val) => updateDesktopUpdater({ startupDelayMs: Number(val) || 0 })}
                  className="w-full font-mono text-xs"
                />
              </div>
            </div>
          </div>
        </Card>
      </div>
    </SystemSectionCard>
  );
}
