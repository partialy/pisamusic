import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Form, Input, InputNumber, Skeleton, Space, message } from "antd";
import { SaveOutlined, UndoOutlined } from "@ant-design/icons";
import {
  fetchGuestPlaybackPolicy,
  saveGuestPlaybackPolicy,
  type GuestPlaybackPolicy,
} from "../../api/songPlayback";

type Props = {
  refreshKey?: number;
};

export default function GuestPlaybackPolicySection({ refreshKey = 0 }: Props) {
  const [form] = Form.useForm<GuestPlaybackPolicy>();
  const [loading, setLoading] = useState(true);
  const [ready, setReady] = useState(false);
  const [saving, setSaving] = useState(false);
  const limit = Form.useWatch("guestTotalLimit", form);
  const prompt = Form.useWatch("guestLimitMessage", form);

  const loadPolicy = useCallback(() => {
    setLoading(true);
    fetchGuestPlaybackPolicy()
      .then((value) => {
        form.setFieldsValue(value);
        setReady(true);
      })
      .catch(() => void message.error("读取游客播放策略失败"))
      .finally(() => setLoading(false));
  }, [form]);

  useEffect(() => {
    loadPolicy();
  }, [loadPolicy, refreshKey]);

  async function save(value: GuestPlaybackPolicy) {
    setSaving(true);
    try {
      form.setFieldsValue(await saveGuestPlaybackPolicy(value));
      void message.success("游客播放策略已保存");
    } catch (error) {
      void message.error(error instanceof Error ? error.message : "保存播放策略失败");
    } finally {
      setSaving(false);
    }
  }

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">游客播放策略</h2>
        </div>
        <Space size={8}>
          <Button
            icon={<UndoOutlined />}
            disabled={!ready || saving}
            onClick={() =>
              form.setFieldsValue({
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
            disabled={!ready || loading}
            onClick={() => form.submit()}
          >
            保存播放策略
          </Button>
        </Space>
      </div>

      <div className="pisa-panel-body">
        {loading && !ready ? (
          <Skeleton active paragraph={{ rows: 4 }} />
        ) : (
          <Form
            form={form}
            layout="vertical"
            onFinish={(value) => void save(value)}
            disabled={!ready || saving}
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
