import { useMemo, useState } from "react";
import { Input } from "antd";
import { ApiOutlined, KeyOutlined } from "@ant-design/icons";
import type { GatewaySignConfig } from "../../types/config";
import { generalEndpoints } from "../../types/musicSources";
import { useAdminConfigWorkspace } from "../../state/AdminConfigWorkspaceContext";
import SystemSectionCard from "../../components/system/SystemSectionCard";

export default function SystemGatewayPage() {
  const {
    appConfig,
    appConfigServer,
    updateEndpoint,
    updateGatewaySign,
    saveConfigSections,
  } = useAdminConfigWorkspace();
  const [endpointsSaving, setEndpointsSaving] = useState(false);
  const [gatewaySignSaving, setGatewaySignSaving] = useState(false);

  const endpoints = generalEndpoints(appConfig.bootstrap.endpoints);
  const endpointsDirty =
    JSON.stringify(endpoints) !==
    JSON.stringify(generalEndpoints(appConfigServer.bootstrap.endpoints));

  const gatewaySignDirty = useMemo(
    () =>
      JSON.stringify(appConfig.bootstrap.gatewaySign ?? {}) !==
      JSON.stringify(appConfigServer.bootstrap.gatewaySign ?? {}),
    [appConfig.bootstrap.gatewaySign, appConfigServer.bootstrap.gatewaySign],
  );

  const handleSaveEndpoints = async () => {
    await saveConfigSections(
      { bootstrap: { endpoints } },
      setEndpointsSaving,
      "保存端点配置失败",
    );
  };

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

      <SystemSectionCard
        title={
          <div className="flex items-center gap-2">
            <ApiOutlined className="text-emerald-600 text-lg" />
            <span className="text-lg font-bold text-slate-800">API 网关与服务端点</span>
          </div>
        }
        dirty={endpointsDirty}
        saving={endpointsSaving}
        saveText="保存端点配置"
        onSave={() => void handleSaveEndpoints()}
      >
        <div className="space-y-3">
          {Object.entries(endpoints).map(([key, value]) => (
            <div key={key}>
              <label className="block text-xs font-semibold text-slate-700 mb-1">{key}</label>
              <Input
                value={value}
                onChange={(e) => updateEndpoint(key, e.target.value)}
                className="font-mono text-xs"
              />
            </div>
          ))}
        </div>
      </SystemSectionCard>
    </div>
  );
}
