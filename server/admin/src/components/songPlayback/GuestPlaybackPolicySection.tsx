import { useEffect, useState } from "react";
import { adminCardClasses } from "../../constants/theme";
import { Button, Card, Form, Input, InputNumber, Space, message, Alert } from "antd";
import { fetchGuestPlaybackPolicy, saveGuestPlaybackPolicy, type GuestPlaybackPolicy } from "../../api/songPlayback";
export default function GuestPlaybackPolicySection() {
  const [form] = Form.useForm<GuestPlaybackPolicy>();
  const [loading, setLoading] = useState(true);
  const [ready, setReady] = useState(false);
  const [saving, setSaving] = useState(false);
  const limit = Form.useWatch("guestTotalLimit", form);
  const prompt = Form.useWatch("guestLimitMessage", form);
  useEffect(() => {
    fetchGuestPlaybackPolicy().then(value => { form.setFieldsValue(value); setReady(true); })
      .catch(() => message.error("读取游客播放策略失败")).finally(() => setLoading(false));
  }, [form]);
  async function save(value: GuestPlaybackPolicy) {
    setSaving(true);
    try {
      form.setFieldsValue(await saveGuestPlaybackPolicy(value));
      message.success("游客播放策略已保存");
    } catch (error) {
      message.error(error instanceof Error ? error.message : "保存播放策略失败");
    } finally { setSaving(false); }
  }
  return (
    <Card title="游客播放策略" bordered={false} className={adminCardClasses} loading={loading}>
      <Form form={form} layout="vertical" onFinish={value => void save(value)} disabled={!ready || saving}>
        <Form.Item name="guestTotalLimit" label="游客播放次数" extra="-1 表示不限次数，0 表示必须登录。每次成功取链扣除一次，包含服务端缓存命中。" rules={[{ required: true, type: "integer", min: -1, max: 100000000, message: "请输入 -1~100000000 的整数" }]}>
          <InputNumber min={-1} max={100000000} precision={0} addonAfter="次" />
        </Form.Item>
        <Form.Item name="guestLimitMessage" label="次数耗尽提示" extra={'支持 {limit} 占位符，自动替换为当前次数。'} rules={[{ required: true, whitespace: true, max: 500, message: "请输入 1~500 字符的提示" }]}>
          <Input.TextArea rows={2} maxLength={500} showCount />
        </Form.Item>
        <Alert className="mb-4" type="info" message="提示预览" description={typeof prompt === "string" ? prompt.split("{limit}").join(String(limit ?? 5)) : ""} />
        <Space>
          <Button type="primary" htmlType="submit" loading={saving}>保存播放策略</Button>
          <Button onClick={() => form.setFieldsValue({ guestTotalLimit: 5, guestLimitMessage: "登录后可无限畅听，游客仅能播放{limit}首。" })}>恢复默认值</Button>
        </Space>
      </Form>
    </Card>
  );
}
