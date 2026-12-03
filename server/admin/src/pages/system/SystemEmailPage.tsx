import { Input } from "antd";
import { useAppBasicsEditor } from "../../hooks/useAppBasicsEditor";
import { EmailProviderEditor } from "../../components/tabs/EmailProviderEditor";
import SystemSettingsPage, { SystemConfigPanel } from "../../components/system/SystemSettingsPage";

export default function SystemEmailPage() {
  const editor = useAppBasicsEditor("email");

  return (
    <SystemSettingsPage embedded title="邮件服务" description="管理验证码发信网关和默认邮件服务商。" editor={editor}>
      {(email) => (
        <>
          <SystemConfigPanel title="验证码发信网关" section="email-gateway">
            <div className="max-w-3xl space-y-2">
              <label htmlFor="email-service-url" className="font-medium pisa-text-primary">邮件验证码服务地址</label>
              <Input id="email-service-url" value={email.serviceUrl} maxLength={1000}
                onChange={(event) => {
                  const serviceUrl = event.target.value;
                  editor.change((previous) => ({ ...previous, serviceUrl }));
                }}
                placeholder="https://gateway.partialy.cn/auth-service/api/send/email"
                className="pisa-mono" />
              <p className="text-xs pisa-text-secondary">用于注册、验证码登录和邮箱换绑。</p>
            </div>
          </SystemConfigPanel>
          <SystemConfigPanel title="邮件服务商" section="email-providers">
            <EmailProviderEditor email={email} onChange={editor.change} />
          </SystemConfigPanel>
        </>
      )}
    </SystemSettingsPage>
  );
}
