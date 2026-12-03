import { DatePicker, Input, InputNumber, Switch } from "antd";
import dayjs from "dayjs";
import { useAppBasicsEditor } from "../../hooks/useAppBasicsEditor";
import SystemSettingsPage, { SystemConfigPanel } from "../../components/system/SystemSettingsPage";
import type { DesktopUpdaterConfig } from "../../types/config";

const DEFAULT_DESKTOP_UPDATER: DesktopUpdaterConfig = {
  enabled: true,
  feedBaseUrl: "https://pm.hs.partialy.cn/api/config/desktop-updates/win32/x64",
  checkOnStartup: true,
  startupDelayMs: 15000,
};

export default function SystemBootstrapPage() {
  const editor = useAppBasicsEditor("bootstrap");

  function updateDesktop(patch: Partial<DesktopUpdaterConfig>) {
    editor.change((previous) => ({
      ...previous,
      updater: { ...previous.updater, desktop: { ...(previous.updater?.desktop ?? DEFAULT_DESKTOP_UPDATER), ...patch } },
    }));
  }

  return (
    <SystemSettingsPage embedded title="启动与更新" description="管理启动配置的版本、更新时间和桌面自动更新策略。" editor={editor}>
      {(config) => {
        const desktop = config.updater?.desktop ?? DEFAULT_DESKTOP_UPDATER;
        return (
          <>
            <SystemConfigPanel title="启动配置" section="bootstrap-version">
              <div className="grid gap-4 sm:grid-cols-2">
                <div className="space-y-2">
                  <label htmlFor="bootstrap-version" className="font-medium pisa-text-primary">启动配置版本号</label>
                  <Input id="bootstrap-version" value={config.version} maxLength={100}
                    onChange={(event) => {
                      const version = event.target.value;
                      editor.change((previous) => ({ ...previous, version }));
                    }} className="pisa-mono" />
                </div>
                <div className="space-y-2">
                  <label htmlFor="bootstrap-updated-at" className="font-medium pisa-text-primary">配置更新时间</label>
                  <DatePicker id="bootstrap-updated-at" showTime={{ format: "HH:mm" }} format="YYYY-MM-DD HH:mm"
                    value={config.updatedAt ? dayjs(config.updatedAt) : null}
                    onChange={(value) => editor.change((previous) => ({ ...previous, updatedAt: value?.valueOf() ?? 0 }))}
                    className="w-full" placeholder="选择更新时间" />
                </div>
              </div>
            </SystemConfigPanel>
            <SystemConfigPanel title="桌面自动更新" section="desktop-updater">
              <div className="flex items-center justify-between gap-4">
                <label htmlFor="desktop-updater-enabled" className="font-medium pisa-text-primary">启用桌面自动更新</label>
                <Switch id="desktop-updater-enabled" checked={desktop.enabled} onChange={(enabled) => updateDesktop({ enabled })} />
              </div>
              <div className="max-w-3xl space-y-2">
                <label htmlFor="desktop-updater-url" className="font-medium pisa-text-primary">自动更新 Feed 地址</label>
                <Input id="desktop-updater-url" value={desktop.feedBaseUrl} maxLength={1000}
                  onChange={(event) => updateDesktop({ feedBaseUrl: event.target.value })}
                  placeholder={DEFAULT_DESKTOP_UPDATER.feedBaseUrl} className="pisa-mono" />
              </div>
              <div className="grid gap-4 sm:grid-cols-2">
                <div className="flex items-center gap-4">
                  <label htmlFor="desktop-updater-startup" className="font-medium pisa-text-primary">启动时自动检查</label>
                  <Switch id="desktop-updater-startup" checked={desktop.checkOnStartup}
                    onChange={(checkOnStartup) => updateDesktop({ checkOnStartup })} />
                </div>
                <div className="space-y-2">
                  <label htmlFor="desktop-updater-delay" className="font-medium pisa-text-primary">启动后延迟检查</label>
                  <InputNumber id="desktop-updater-delay" min={0} precision={0} value={desktop.startupDelayMs}
                    onChange={(value) => updateDesktop({ startupDelayMs: value ?? 0 })} suffix="毫秒" className="w-full" />
                </div>
              </div>
            </SystemConfigPanel>
          </>
        );
      }}
    </SystemSettingsPage>
  );
}
