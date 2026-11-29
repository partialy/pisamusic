import { useMemo, useState } from "react";
import { Input } from "antd";
import { KeyOutlined } from "@ant-design/icons";
import type { GatewaySignConfig } from "../../types/config";
import { useAdminConfigWorkspace } from "../../state/AdminConfigWorkspaceContext";
import SystemSectionCard from "../../components/system/SystemSectionCard";

export default function SystemGatewayPage() {
  const {
    appConfig,
    appConfigServer,
    updateGatewaySign,
    saveConfigSections,
  } = useAdminConfigWorkspace();
  const [gatewaySignSaving, setGatewaySignSaving] = useState(false);

  const gatewaySignDirty = useMemo(
    () =>
      JSON.stringify(appConfig.bootstrap.gatewaySign ?? {}) !==
      JSON.stringify(appConfigServer.bootstrap.gatewaySign ?? {}),
    [appConfig.bootstrap.gatewaySign, appConfigServer.bootstrap.gatewaySign],
  );

  const handleSaveGatewaySign = async () => {
    const payload: GatewaySignConfig = {
      secret: (appConfig.bootstrap.gatewaySign?.secret ?? "").trim(),
      as: (appConfig.bootstrap.gatewaySign?.as ?? "").trim(),
    };
    if (!payload.secret || !payload.as) {
      window.alert("网关签名密钥(secret)和签名算法(as)不能为空");
      return;
    }
    await saveConfigSections(
      { bootstrap: { gatewaySign: payload } },
      setGatewaySignSaving,
      "保存网关签名失败",
    );
  };

  return (
    <div className="space-y-4">
      <SystemSectionCard
        title={
          <div className="flex items-center gap-2">
            <KeyOutlined className="text-slate-700 text-lg" />
            <span className="text-lg font-bold text-slate-800">网关签名配置</span>
          </div>
        }
        dirty={gatewaySignDirty}
        saving={gatewaySignSaving}
        saveText="保存签名配置"
        onSave={() => void handleSaveGatewaySign()}
      >
        <div className="space-y-4">
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1.5">
              签名密钥 (Secret)
            </label>
            <Input
              value={appConfig.bootstrap.gatewaySign?.secret ?? ""}
              onChange={(e) => updateGatewaySign("secret", e.target.value)}
              className="font-mono text-xs"
            />
          </div>
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1.5">
              签名算法标识 (as)
            </label>
            <Input
              value={appConfig.bootstrap.gatewaySign?.as ?? ""}
              onChange={(e) => updateGatewaySign("as", e.target.value)}
              className="font-mono text-xs"
            />
          </div>
        </div>
      </SystemSectionCard>
    </div>
  );
}
