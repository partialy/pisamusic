import { useMemo, useState } from "react";
import { Input } from "antd";
import { MailOutlined } from "@ant-design/icons";
import type { AppConfigJson } from "../../types/config";
import { useAdminConfigWorkspace } from "../../state/AdminConfigWorkspaceContext";
import { EmailProviderEditor } from "../../components/tabs/EmailProviderEditor";
import SystemSectionCard from "../../components/system/SystemSectionCard";

export default function SystemEmailPage() {
  const { appConfig, appConfigServer, updateSection, saveConfigSections } =
    useAdminConfigWorkspace();
  const [saving, setSaving] = useState(false);

  const dirty = useMemo(
    () => JSON.stringify(appConfig.email) !== JSON.stringify(appConfigServer.email),
    [appConfig.email, appConfigServer.email],
  );

  const updateEmail = (patch: Partial<AppConfigJson["email"]>) => {
    const next = { ...appConfig.email, ...patch };
    updateSection("email", "serviceUrl", next.serviceUrl);
    updateSection("email", "provider", next.provider);
    updateSection("email", "providers", next.providers);
  };

  const handleSave = async () => {
    await saveConfigSections({ email: appConfig.email }, setSaving, "保存邮件服务失败");
  };

  return (
    <SystemSectionCard
      title={
        <div className="flex items-center gap-2">
          <MailOutlined className="text-blue-500 text-lg" />
          <span className="text-lg font-bold text-slate-800">邮件服务</span>
        </div>
      }
      dirty={dirty}
      saving={saving}
      saveText="保存邮件服务"
      onSave={() => void handleSave()}
    >
      <div className="space-y-5">
        <div>
          <label className="block text-xs font-semibold text-slate-700 mb-1.5">
            邮件验证码服务网关地址
          </label>
          <Input
            value={appConfig.email.serviceUrl}
            onChange={(e) => updateEmail({ serviceUrl: e.target.value })}
            placeholder="https://gateway.partialy.cn/auth-service/api/send/email"
            className="font-mono text-xs"
          />
          <span className="text-[11px] text-slate-400 block mt-1">
            用于用户注册、验证码登录与资料邮箱换绑验证。
          </span>
        </div>

        <EmailProviderEditor email={appConfig.email} onChange={updateEmail} />
      </div>
    </SystemSectionCard>
  );
}
