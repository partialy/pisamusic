import { useEffect, useState } from "react";
import { Alert, Button, Segmented, Skeleton, Space, Table, Tag, Typography, message } from "antd";
import {
  getContributionLoginMode,
  saveContributionLoginMode,
  type ContributionLoginModeInfo,
  type ContributionLoginModePreviewSource,
  type GlobalContributionLoginMode,
} from "../../api/musicCredentials";

const SOURCE_LABELS: Record<ContributionLoginModePreviewSource["source"], string> = {
  kg: "酷狗音乐（KG）",
  "kg-lite": "酷狗概念版（KL）",
  wy: "网易云音乐（WY）",
  qq: "QQ 音乐（QQ）",
};

const MODE_OPTIONS: { label: string; value: GlobalContributionLoginMode }[] = [
  { label: "两种均开放（推荐）", value: "both" },
  { label: "仅本地登录", value: "client_login" },
  { label: "仅远程登录", value: "server_login" },
  { label: "全部关闭", value: "disabled" },
];

function previewSource(row: ContributionLoginModePreviewSource, mode: GlobalContributionLoginMode) {
  const local = (row.source === "kg" || row.source === "kg-lite") && (mode === "both" || mode === "client_login");
  const remote = (mode === "both" || mode === "server_login") && row.remoteConfigured;
  return { ...row, local, remote };
}

export default function ContributionLoginModePanel({ version }: { version: number }) {
  const [data, setData] = useState<ContributionLoginModeInfo>();
  const [selected, setSelected] = useState<GlobalContributionLoginMode>("server_login");
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    getContributionLoginMode(controller.signal)
      .then((res) => {
        setData(res);
        setSelected(res.loginMode);
      })
      .catch(() => {
        if (!controller.signal.aborted) message.error("无法读取萤火登录模式配置");
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [version]);

  const dirty = !!data && selected !== data.loginMode;
  const previewRows = (data?.sources ?? []).map((row) => previewSource(row, selected));

  async function save() {
    if (!dirty || saving) return;
    setSaving(true);
    try {
      const saved = await saveContributionLoginMode(selected);
      setData(saved);
      setSelected(saved.loginMode);
      message.success("萤火全局登录模式已保存");
    } catch (error) {
      message.error(error instanceof Error ? error.message : "保存萤火登录模式失败");
    } finally {
      setSaving(false);
    }
  }

  return (
    <section className="pisa-panel mb-4">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">萤火全局登录模式</h2>
          <Typography.Text type="secondary" className="text-xs">
            统一控制客户端萤火授权入口；远程登录可用性仍受各音源服务地址与开关约束。
          </Typography.Text>
        </div>
        <Space wrap>
          <Button type="primary" disabled={!dirty} loading={saving} onClick={() => void save()}>
            保存模式
          </Button>
          <Button disabled={!dirty || saving} onClick={() => data && setSelected(data.loginMode)}>
            撤销
          </Button>
        </Space>
      </div>
      <div className="pisa-panel-body space-y-3">
        {loading ? (
          <Skeleton active paragraph={{ rows: 2 }} />
        ) : data ? (
          <>
            {!data.explicit && (
              <Alert
                type="info"
                showIcon
                message="当前使用历史兼容推导模式，保存后将写入全局配置 musicCredentials.contribution.loginMode。"
              />
            )}
            <Segmented<GlobalContributionLoginMode>
              block
              aria-label="萤火全局登录模式"
              disabled={saving}
              options={MODE_OPTIONS}
              value={selected}
              onChange={(v) => setSelected(v)}
            />
            <Table<ContributionLoginModePreviewSource>
              size="small"
              rowKey="source"
              pagination={false}
              dataSource={previewRows}
              columns={[
                { title: "音源", dataIndex: "source", render: (v: ContributionLoginModePreviewSource["source"]) => SOURCE_LABELS[v] },
                {
                  title: "本地登录（官方直连）",
                  render: (_, r) =>
                    r.source === "kg" || r.source === "kg-lite" ? (
                      <Tag color={r.local ? "success" : "default"}>{r.local ? "开放" : "关闭"}</Tag>
                    ) : (
                      <Tag>暂不支持</Tag>
                    ),
                },
                {
                  title: "远程登录（Server 会话）",
                  render: (_, r) => (
                    <Space size={4}>
                      <Tag color={r.remote ? "processing" : "default"}>{r.remote ? "开放" : "关闭"}</Tag>
                      {!r.remoteConfigured && <Typography.Text type="secondary" className="text-xs">未配置服务地址或未开启投稿</Typography.Text>}
                    </Space>
                  ),
                },
              ]}
            />
          </>
        ) : null}
      </div>
    </section>
  );
}
