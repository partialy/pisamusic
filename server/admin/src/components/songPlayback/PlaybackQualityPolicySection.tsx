import { Alert, Button, Form, Input, Skeleton, Space, Switch } from "antd";
import { SaveOutlined, UndoOutlined } from "@ant-design/icons";
import type { PlaybackQualityPolicy } from "../../api/songPlayback";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";
import { usePolicyForm } from "./usePolicyForm";

const DEFAULT_WY_REAL_IP = "116.25.146.177";
const IPV4_REGEX =
  /^(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$/;

export default function PlaybackQualityPolicySection({ editor }: { editor: DownloadPolicyEditor<PlaybackQualityPolicy> }) {
  const [form] = Form.useForm<PlaybackQualityPolicy>();
  const { loading, draft, saving, error, dirty, change, save, reload } = editor;
  usePolicyForm(form, draft);

  function submit(value: PlaybackQualityPolicy) {
    void save({
      nonVipQualityCount: 5,
      lowestQualityRouteEnabled: Boolean(value.lowestQualityRouteEnabled),
      wyRealIp: (value.wyRealIp ?? "").trim(),
    });
  }

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">播放路由策略</h2>
        </div>
        <Space size={8}>
          <Button
            icon={<UndoOutlined />}
            disabled={!draft || loading || saving}
            onClick={() =>
              change({
                nonVipQualityCount: 5,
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
            disabled={!draft || loading || !dirty}
            onClick={() => form.submit()}
          >
            保存音质策略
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
            onFinish={submit}
            disabled={!draft || loading || saving}
            style={{ maxWidth: 760 }}
          >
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
