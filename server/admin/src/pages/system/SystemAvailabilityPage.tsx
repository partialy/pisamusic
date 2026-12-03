import { Input, Switch } from "antd";
import { useAppBasicsEditor } from "../../hooks/useAppBasicsEditor";
import SystemSettingsPage, { SystemConfigPanel } from "../../components/system/SystemSettingsPage";

export default function SystemAvailabilityPage() {
  const editor = useAppBasicsEditor("availability");
  return (
    <SystemSettingsPage embedded title="应用可用性" description="设置移动端与桌面端能否进入应用，以及停服期间显示的提示。"
      editor={editor}>
      {(config) => (
        <SystemConfigPanel title="服务开关与维护提示" section="service-status">
          <div className="flex items-start justify-between gap-4">
            <div>
              <label htmlFor="availability-switch" className="font-medium pisa-text-primary">启用应用服务</label>
              <p className="mt-1 text-xs pisa-text-secondary">关闭并保存后，客户端启动时会显示维护提示。</p>
            </div>
            <Switch id="availability-switch" checked={config.appAvailable}
              onChange={(appAvailable) => editor.change((previous) => ({ ...previous, appAvailable }))} />
          </div>
          <div className="max-w-3xl space-y-2">
            <label htmlFor="availability-reason" className="font-medium pisa-text-primary">维护提示</label>
            <Input.TextArea id="availability-reason" rows={3} showCount maxLength={500} value={config.unavailableReason}
              onChange={(event) => {
                const unavailableReason = event.target.value;
                editor.change((previous) => ({ ...previous, unavailableReason }));
              }}
              placeholder="例如：系统例行维护中，请稍后再试。" />
          </div>
        </SystemConfigPanel>
      )}
    </SystemSettingsPage>
  );
}
