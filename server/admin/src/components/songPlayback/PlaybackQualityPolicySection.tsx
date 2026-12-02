import { useCallback, useEffect, useState } from "react";
import { Button, Form, Input, Radio, Skeleton, Space, Switch, message } from "antd";
import { SaveOutlined, UndoOutlined } from "@ant-design/icons";
import {
  fetchPlaybackQualityPolicy,
  savePlaybackQualityPolicy,
  type PlaybackQualityPolicy,
} from "../../api/songPlayback";

const DEFAULT_WY_REAL_IP = "116.25.146.177";
const IPV4_REGEX =
  /^(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$/;

type Props = {
  refreshKey?: number;
};

export default function PlaybackQualityPolicySection({ refreshKey = 0 }: Props) {
  const [form] = Form.useForm<PlaybackQualityPolicy>();
  const [loading, setLoading] = useState(true);
  const [ready, setReady] = useState(false);
  const [saving, setSaving] = useState(false);

  const loadPolicy = useCallback(() => {
    setLoading(true);
    fetchPlaybackQualityPolicy()
      .then((value) => {
        form.setFieldsValue(value);
        setReady(true);
      })
      .catch(() => void message.error("读取播放音质策略失败"))
      .finally(() => setLoading(false));
  }, [form]);

  useEffect(() => {
    loadPolicy();
  }, [loadPolicy, refreshKey]);

  async function save(value: PlaybackQualityPolicy) {
    setSaving(true);
    try {
      const payload: PlaybackQualityPolicy = {
        nonVipQualityCount: value.nonVipQualityCount,
        lowestQualityRouteEnabled: Boolean(value.lowestQualityRouteEnabled),
        wyRealIp: (value.wyRealIp ?? "").trim(),
      };
      form.setFieldsValue(await savePlaybackQualityPolicy(payload));
      void message.success("播放音质策略已保存");
    } catch (error) {
      void message.error(error instanceof Error ? error.message : "保存播放音质策略失败");
    } finally {
      setSaving(false);
    }
  }

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">播放音质策略</h2>
        </div>
        <Space size={8}>
          <Button
            icon={<UndoOutlined />}
            disabled={!ready || saving}
            onClick={() =>
              form.setFieldsValue({
                nonVipQualityCount: 1,
                lowestQualityRouteEnabled: false,
                wyRealIp: DEFAULT_WY_REAL_IP,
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
            保存音质策略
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
              name="nonVipQualityCount"
              label="非会员可用播放音质数量"
              extra="游客及普通用户按各音源音质目录顺序开放前 N 档（选 5 档表示不锁定全部音质），超限自动回退第一档。会员和下载音质不受限制。"
              rules={[{ required: true, type: "integer", min: 1, max: 5, message: "请选择 1~5 档" }]}
            >
              <Radio.Group
                options={[
                  { value: 1, label: "1 档" },
                  { value: 2, label: "2 档" },
                  { value: 3, label: "3 档" },
                  { value: 4, label: "4 档" },
                  { value: 5, label: "5 档（不锁定）" },
                ]}
              />
            </Form.Item>
            <Form.Item
              name="lowestQualityRouteEnabled"
              label="全局最低档播放路由"
              valuePropName="checked"
              extra="开启后，除网盘和 Spotify 外的所有音源，非 VIP 播放取链均直接路由到最低档位以最大化利用缓存，前端 UI 不暴露且仍可自由选档；VIP 与下载不受影响。"
            >
              <Switch checkedChildren="开启" unCheckedChildren="关闭" />
            </Form.Item>
            <Form.Item
              name="wyRealIp"
              label="网易云统一 realIP"
              extra="下发给双端并由服务端统一注入网易云取链请求，保证 PC、手机端与官网试听共享服务端缓存。留空表示不携带 realIP。"
              className="!mb-0"
              rules={[
                {
                  validator: (_, raw: string) => {
                    const trimmed = (raw ?? "").trim();
                    if (!trimmed || IPV4_REGEX.test(trimmed)) return Promise.resolve();
                    return Promise.reject(new Error("请输入合法的 IPv4 地址或留空"));
                  },
                },
              ]}
            >
              <Input placeholder={DEFAULT_WY_REAL_IP} allowClear style={{ maxWidth: 320 }} />
            </Form.Item>
          </Form>
        )}
      </div>
    </section>
  );
}
