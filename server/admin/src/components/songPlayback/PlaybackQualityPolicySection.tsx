import { useEffect, useState } from "react";
import { Button, Card, Form, Radio, Space, message } from "antd";
import { adminCardClasses } from "../../constants/theme";
import { fetchPlaybackQualityPolicy, savePlaybackQualityPolicy, type PlaybackQualityPolicy } from "../../api/songPlayback";

export default function PlaybackQualityPolicySection() {
  const [form] = Form.useForm<PlaybackQualityPolicy>();
  const [loading, setLoading] = useState(true);
  const [ready, setReady] = useState(false);
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    fetchPlaybackQualityPolicy().then(value => { form.setFieldsValue(value); setReady(true); })
      .catch(() => message.error("读取播放音质策略失败")).finally(() => setLoading(false));
  }, [form]);
  async function save(value: PlaybackQualityPolicy) {
    setSaving(true);
    try {
      form.setFieldsValue(await savePlaybackQualityPolicy(value));
      message.success("播放音质策略已保存");
    } catch (error) {
      message.error(error instanceof Error ? error.message : "保存播放音质策略失败");
    } finally { setSaving(false); }
  }
  return (
    <Card title="播放音质策略" bordered={false} className={adminCardClasses} loading={loading}>
      <Form form={form} layout="vertical" onFinish={value => void save(value)} disabled={!ready || saving}>
        <Form.Item name="nonVipQualityCount" label="非会员可用播放音质数量"
          extra="游客及普通用户按各音源音质目录顺序开放前 N 档，超限自动回退第一档。会员和下载音质不受限制。"
          rules={[{ required: true, type: "integer", min: 1, max: 4, message: "请选择 1~4 档" }]}>
          <Radio.Group options={[1, 2, 3, 4].map(value => ({ value, label: value + " 档" }))} />
        </Form.Item>
        <Space>
          <Button type="primary" htmlType="submit" loading={saving}>保存音质策略</Button>
          <Button onClick={() => form.setFieldsValue({ nonVipQualityCount: 1 })}>恢复默认值</Button>
        </Space>
      </Form>
    </Card>
  );
}
