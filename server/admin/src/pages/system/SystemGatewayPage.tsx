import { useCallback } from "react";
import { Button, Form, Input, message } from "antd";
import { useNavigate } from "react-router-dom";
import { fetchAppConfig, saveAppConfigSections } from "../../api/client";
import SystemSettingsPage, { SystemConfigPanel } from "../../components/system/SystemSettingsPage";
import { useSystemSettingsEditor } from "../../hooks/useSystemSettingsEditor";
import { useAdminConfigWorkspace } from "../../state/AdminConfigWorkspaceContext";
import type { AppConfigJson, GatewaySignConfig } from "../../types/config";

async function loadGatewaySign(): Promise<GatewaySignConfig> {
  const { bootstrap } = await fetchAppConfig();
  if (!bootstrap) throw new Error("服务端未返回启动配置");
  return bootstrap.gatewaySign ?? { secret: "", as: "" };
}

export default function SystemGatewayPage() {
  const navigate = useNavigate();
  const { setAppConfig, setAppConfigServer } = useAdminConfigWorkspace();
  const persist = useCallback(async (gatewaySign: GatewaySignConfig) => {
    const result = await saveAppConfigSections({ bootstrap: { gatewaySign } });
    const saved = result.bootstrap?.gatewaySign;
    if (!saved) throw new Error("服务端未返回网关签名配置");
    const merge = (previous: AppConfigJson): AppConfigJson => ({
      ...previous,
      bootstrap: { ...previous.bootstrap, gatewaySign: saved },
    });
    setAppConfig(merge);
    setAppConfigServer(merge);
    return saved;
  }, [setAppConfig, setAppConfigServer]);
  const editor = useSystemSettingsEditor("systemGateway", "网关签名", loadGatewaySign, persist);

  function save() {
    if (!editor.draft) return;
    const draft = { secret: editor.draft.secret.trim(), as: editor.draft.as.trim() };
    if (!draft.secret || !draft.as) {
      void message.warning("请填写签名密钥和算法标识");
      return;
    }
    void editor.save(draft);
  }

  return (
    <SystemSettingsPage embedded title="网关与端点" description="管理服务端请求上游网关时使用的签名。" editor={editor} onSave={save}>
      {(draft) => (
        <>
          <SystemConfigPanel section="gateway-sign" title="网关签名">
            <Form layout="vertical" className="max-w-xl">
              <Form.Item label="签名密钥" htmlFor="gateway-secret">
                <Input.Password id="gateway-secret" autoComplete="off" maxLength={256} className="pisa-mono"
                  value={draft.secret} onChange={(event) => editor.change({ ...draft, secret: event.target.value })} />
              </Form.Item>
              <Form.Item label="签名算法标识" htmlFor="gateway-algorithm" className="!mb-0">
                <Input id="gateway-algorithm" maxLength={256} className="pisa-mono"
                  value={draft.as} onChange={(event) => editor.change({ ...draft, as: event.target.value })} />
              </Form.Item>
            </Form>
          </SystemConfigPanel>
          <SystemConfigPanel section="gateway-endpoints" title="音源端点">
            <Button onClick={() => navigate("/music-sources?section=source-domains")}>打开音源端点配置</Button>
          </SystemConfigPanel>
        </>
      )}
    </SystemSettingsPage>
  );
}
