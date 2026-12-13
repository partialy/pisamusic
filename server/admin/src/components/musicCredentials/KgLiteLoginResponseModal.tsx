import { Alert, Button, Modal, Tabs, Typography } from "antd";
import { ExperimentOutlined } from "@ant-design/icons";
import type { CredentialLoginResponse } from "../../api/credentialLogin";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";

const rawClass = "pisa-mono m-0 max-h-60 overflow-auto whitespace-pre-wrap break-all text-xs";

export default function KgLiteLoginResponseModal({ response, onClose }: { response: CredentialLoginResponse; onClose: () => void }) {
  return (
    <Modal open width={MODAL_WIDTH.lg} onCancel={onClose}
      title={<ModalTitle title="酷狗概念版登录响应" icon={<ExperimentOutlined />} />}
      footer={<Button onClick={onClose}>关闭</Button>}>
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <Alert type="info" message="原始响应含登录凭据。结束登录会话后清除本次临时内容。" />
        {response.cookie && <div>
          <Typography.Text strong>当前会话 Cookie</Typography.Text>
          <pre className={rawClass}>{response.cookie}</pre>
        </div>}
        <Tabs size="small" defaultActiveKey={response.steps.at(-1)?.path} items={response.steps.map(step => ({
          key: step.path,
          label: step.path + (step.status === null ? " · 未连接" : ` · HTTP ${step.status}`),
          children: <div className="space-y-2">
            {step.error && <Alert type="warning" showIcon message={step.error} />}
            <div>
              <Typography.Text strong>Set-Cookie（{step.setCookies.length} 条）</Typography.Text>
              <pre className={rawClass}>{step.setCookies.length ? step.setCookies.join("\n") : "上游未返回 Set-Cookie"}</pre>
            </div>
            <div>
              <Typography.Text strong>原始 JSON</Typography.Text>
              <pre className={rawClass}>{step.json ?? "上游未返回完整 JSON"}</pre>
            </div>
          </div>,
        }))} />
      </div>
    </Modal>
  );
}
