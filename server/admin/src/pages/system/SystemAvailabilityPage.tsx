import { useMemo, useState } from "react";
import { Input, Switch, Typography } from "antd";
import { SettingOutlined } from "@ant-design/icons";
import { useAdminConfigWorkspace } from "../../state/AdminConfigWorkspaceContext";
import SystemSectionCard from "../../components/system/SystemSectionCard";

const { Text } = Typography;

export default function SystemAvailabilityPage() {
  const { appConfig, appConfigServer, updateSection, saveConfigSections } =
    useAdminConfigWorkspace();
  const [saving, setSaving] = useState(false);

  const dirty = useMemo(
    () =>
      JSON.stringify(appConfig.availability) !==
      JSON.stringify(appConfigServer.availability),
    [appConfig.availability, appConfigServer.availability],
  );

  const handleSave = async () => {
    await saveConfigSections(
      { availability: appConfig.availability },
      setSaving,
      "保存应用可用性失败",
    );
  };

  return (
    <SystemSectionCard
      title={
        <div className="flex items-center gap-2">
          <SettingOutlined className="text-blue-500 text-lg" />
          <span className="text-lg font-bold text-slate-800">应用可用性</span>
        </div>
      }
      dirty={dirty}
      saving={saving}
      saveText="保存可用性"
      onSave={() => void handleSave()}
    >
      <div className="space-y-5">
        <div className="flex items-center justify-between p-3.5 bg-slate-50/80 rounded-xl border border-slate-200">
          <div className="min-w-0">
            <Text strong className="text-sm text-slate-800 block">
              应用服务开关 (App Available)
            </Text>
            <span className="text-xs text-slate-500 block mt-0.5">
              关闭后，移动端与 PC 桌面端启动将显示维护提示并阻止进入。
            </span>
          </div>
          <Switch
            checked={appConfig.availability.appAvailable}
            onChange={(val) => updateSection("availability", "appAvailable", val)}
          />
        </div>

        {!appConfig.availability.appAvailable && (
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1.5">
              不可用原因提示文字
            </label>
            <Input
              value={appConfig.availability.unavailableReason}
              onChange={(e) =>
                updateSection("availability", "unavailableReason", e.target.value)
              }
              placeholder="例如: 系统例行维护中，请稍后再试..."
            />
          </div>
        )}
      </div>
    </SystemSectionCard>
  );
}
