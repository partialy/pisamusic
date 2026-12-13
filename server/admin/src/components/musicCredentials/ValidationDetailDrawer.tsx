import { useEffect, useState } from "react";
import { Alert, Descriptions, Drawer, Skeleton, Tag, Typography } from "antd";
import { getValidationLogDetail, type ValidationLogDetail } from "../../api/musicCredentials";

const resultLabels: Record<string, string> = {
  passed: "校验通过",
  no_vip: "未开通会员",
  expired: "已过期",
  unknown: "待确认",
  started: "开始校验",
  approved: "已通过",
  rejected: "已拒绝",
};
const triggerLabels: Record<string, string> = {
  submit: "投稿",
  precheck: "预查",
  scheduled: "定时复检",
  manual_review: "人工审核",
  manual_recheck: "人工复检",
};
const sourceLabels: Record<string, string> = { "kg-lite": "KL", kg: "酷狗音乐", wy: "网易云音乐", qq: "QQ 音乐", migu: "咪咕音乐", fivesing: "5sing", qianqian: "千千音乐" };
const formatTime = (value?: number) => value ? new Date(value).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai", hour12: false }) : "—";

export default function ValidationDetailDrawer({ id, onClose }: { id?: string; onClose: () => void }) {
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string>();
  const [detail, setDetail] = useState<ValidationLogDetail>();

  useEffect(() => {
    if (!id) return;
    let active = true;
    setLoading(true);
    setError(undefined);
    setDetail(undefined);
    void getValidationLogDetail(id)
      .then((res) => { if (active) setDetail(res); })
      .catch((err: unknown) => { if (active) setError(err instanceof Error ? err.message : "加载校验详情失败"); })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [id]);

  return (
    <Drawer open={Boolean(id)} title="校验日志详情" width="min(680px, 100vw)" onClose={onClose}>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 16 }} />}
      {loading ? <Skeleton active /> : detail && (
        <div className="space-y-4">
          <Descriptions bordered size="small" column={{ xs: 1, sm: 2 }} items={[
            { key: "user", label: "用户", children: `${detail.display_name || detail.username || "未知"} (${detail.user_id})` },
            { key: "source", label: "音源", children: sourceLabels[detail.source ?? ""] ?? detail.source ?? "—" },
            { key: "trigger", label: "触发方式", children: triggerLabels[detail.trigger_type ?? ""] ?? detail.trigger_type ?? "—" },
            { key: "result", label: "校验结果", children: <Tag>{resultLabels[detail.result ?? ""] ?? detail.result ?? "未知"}</Tag> },
            { key: "credential", label: "凭据编号", children: detail.credential_id || "—" },
            { key: "actor", label: "操作人", children: detail.actor || "系统" },
            { key: "time", label: "时间", children: formatTime(detail.created_at) },
            { key: "reason", label: "说明", span: 2, children: detail.reason || "—" },
          ]} />
          <section className="pisa-panel">
            <div className="pisa-panel-head"><h3 className="pisa-panel-title">校验详情快照</h3></div>
            <div className="pisa-panel-body">
              {detail.detail ? (
                <pre className="pisa-mono m-0 overflow-auto text-xs">{JSON.stringify(detail.detail, null, 2)}</pre>
              ) : (
                <Typography.Text type="secondary">该记录无额外校验详情（仅包含基础结果）</Typography.Text>
              )}
            </div>
          </section>
        </div>
      )}
    </Drawer>
  );
}
