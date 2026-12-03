import { Alert, Button, Form, Input, InputNumber, Skeleton, Space } from "antd";
import { SaveOutlined, UndoOutlined } from "@ant-design/icons";
import type { GuestPlaybackPolicy } from "../../api/songPlayback";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";
import { usePolicyForm } from "./usePolicyForm";

export default function GuestPlaybackPolicySection({ editor }: { editor: DownloadPolicyEditor<GuestPlaybackPolicy> }) {
  const [form] = Form.useForm<GuestPlaybackPolicy>();
  const { loading, draft, saving, error, dirty, change, save, reload } = editor;
  usePolicyForm(form, draft);
  const limit = Form.useWatch("guestTotalLimit", form);
  const prompt = Form.useWatch("guestLimitMessage", form);

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">游客播放策略</h2>
        </div>
        <Space size={8}>
          <Button
            icon={<UndoOutlined />}
            disabled={!draft || loading || saving}
            onClick={() =>
              change({
                guestTotalLimit: 5,
                guestLimitMessage: "登录后可无限畅听，游客仅能播放{limit}首。",
              })
            }
          >
            恢复默认
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!draft || loading || !dirty}
            onClick={() => form.submit()}
          >
            保存播放策略
          </Button>
        </Space>
      </div>

      <div className="pisa-panel-body">
        {error && <Alert type="error" showIcon message={error} className="mb-3"
          action={!draft && <Button size="small" onClick={() => void reload()}>重试</Button>} />}
        {!draft && !error && <Skeleton active paragraph={{ rows: 4 }} />}
        {draft && (
          <Form
            form={form}
            layout="vertical"
            onValuesChange={(_, value) => change(value)}
            onFinish={(value) => void save(value)}
            disabled={!draft || loading || saving}
            style={{ maxWidth: 760 }}
          >
            <Form.Item
              name="guestTotalLimit"
              label="游客播放次数"
              extra="-1 表示不限次数，0 表示必须登录。每次成功取链扣除一次，包含服务端缓存命中。"
              rules={[
                {
                  required: true,
                  type: "integer",
                  min: -1,
                  max: 100000000,
                  message: "请输入 -1~100000000 的整数",
                },
              ]}
            >
              <InputNumber min={-1} max={100000000} precision={0} addonAfter="次" style={{ width: 220 }} />
            </Form.Item>
            <Form.Item
              name="guestLimitMessage"
              label="次数耗尽提示"
              extra="支持 {limit} 占位符，自动替换为当前次数。"
              rules={[
                { required: true, whitespace: true, max: 500, message: "请输入 1~500 字符的提示" },
              ]}
            >
              <Input.TextArea rows={2} maxLength={500} showCount />
            </Form.Item>
            <Alert
              type="info"
              showIcon
              message="提示预览"
              description={
                typeof prompt === "string" ? prompt.split("{limit}").join(String(limit ?? 5)) : ""
              }
            />
          </Form>
        )}
      </div>
    </section>
  );
}
