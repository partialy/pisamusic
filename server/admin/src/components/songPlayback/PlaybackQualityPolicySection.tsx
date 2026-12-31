import { useNavigate } from "react-router-dom";
import { Alert, Button, Form, Input, Skeleton, Space } from "antd";
import { SaveOutlined, UndoOutlined } from "@ant-design/icons";
import type { PlaybackQualityPolicy } from "../../api/songPlayback";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";
import { usePolicyForm } from "./usePolicyForm";

const DEFAULT_WY_REAL_IP = "116.25.146.177";
const IPV4_REGEX =
  /^(?:(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$/;

export default function PlaybackQualityPolicySection({ editor }: { editor: DownloadPolicyEditor<PlaybackQualityPolicy> }) {
  const navigate = useNavigate();
  const [form] = Form.useForm<PlaybackQualityPolicy>();
  const { loading, draft, saving, error, dirty, change, save, reload } = editor;
  usePolicyForm(form, draft);

  function submit(value: PlaybackQualityPolicy) {
    void save({
      nonVipQualityCount: 5,
      lowestQualityRouteEnabled: Boolean(draft?.lowestQualityRouteEnabled),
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
                lowestQualityRouteEnabled: Boolean(draft?.lowestQualityRouteEnabled),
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
            保存
          </Button>
        </Space>
      </div>

      <div className="pisa-panel-body space-y-4">
        {error && <Alert type="error" showIcon message={error}
          action={!draft && <Button size="small" onClick={() => void reload()}>重试</Button>} />}
        {!draft && !error && <Skeleton active paragraph={{ rows: 3 }} />}
        {draft && (
          <>
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3.5 py-2.5 text-xs pisa-text-secondary">
              <span>播放音质路由限制与 VIP 音质特权已在「权限配置」中统一管理。</span>
              <Button size="small" type="link" className="!px-0" onClick={() => navigate("/permissions?tab=defaults")}>
                前往权限配置
              </Button>
            </div>
            <Form
              form={form}
              layout="vertical"
              onValuesChange={(_, value) =>
                change({
                  nonVipQualityCount: 5,
                  lowestQualityRouteEnabled: Boolean(draft.lowestQualityRouteEnabled),
                  wyRealIp: value.wyRealIp ?? "",
                })
              }
              onFinish={submit}
              disabled={!draft || loading || saving}
              style={{ maxWidth: 760 }}
            >
              <Form.Item
                name="wyRealIp"
                label="网易云统一 realIP"
                extra="留空表示不携带 realIP。"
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
          </>
        )}
      </div>
    </section>
  );
}
