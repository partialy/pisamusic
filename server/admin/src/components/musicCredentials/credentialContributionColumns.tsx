import { Space, Tag } from "antd";
import type { ColumnsType } from "antd/es/table";
import type { CredentialRow } from "../../api/musicCredentials";

const reviewLabels: Record<string, string> = { approved: "已通过", pending: "待审核", rejected: "已拒绝" };
const reviewColors: Record<string, string> = { approved: "success", pending: "processing", rejected: "error" };
const checkLabels: Record<string, string> = { passed: "有效会员", no_vip: "无会员", expired: "已过期", unknown: "待确认", manual: "人工", error_20028: "20028 异常" };
const checkColors: Record<string, string> = { passed: "success", no_vip: "error", expired: "error", unknown: "warning", manual: "blue", error_20028: "error" };
const formatTime = (value: number | null) => value ? new Date(value).toLocaleString("zh-CN", { hour12: false }) : "—";

export function buildCredentialContributionColumns(): ColumnsType<CredentialRow> {
  return [
    {
      title: "来源 / 投稿者",
      width: 180,
      render: (_, r) => {
        if (!r.contribution) return <Tag style={{ marginInlineEnd: 0 }}>管理员</Tag>;
        const c = r.contribution;
        const owner = c.displayName || c.username || c.userId;
        return (
          <Space direction="vertical" size={2}>
            <span className="text-xs font-medium">{owner}</span>
            <Space size={4} wrap>
              {c.withdrawnAt != null ? (
                <Tag color="default" style={{ marginInlineEnd: 0 }}>已撤回</Tag>
              ) : c.reviewStatus ? (
                <Tag color={reviewColors[c.reviewStatus] ?? "default"} style={{ marginInlineEnd: 0 }}>
                  {reviewLabels[c.reviewStatus] ?? c.reviewStatus}
                </Tag>
              ) : (
                <Tag color="gold" style={{ marginInlineEnd: 0 }}>历史投稿</Tag>
              )}
              {c.manualDisabled && <Tag color="red" style={{ marginInlineEnd: 0 }}>已停用</Tag>}
            </Space>
          </Space>
        );
      },
    },
    {
      title: "会员校验 / 今日调用",
      width: 185,
      render: (_, r) => {
        if (!r.contribution) return <span className="pisa-text-tertiary">—</span>;
        const c = r.contribution;
        return (
          <Space direction="vertical" size={2}>
            <Space size={4}>
              {c.checkStatus ? (
                <Tag color={checkColors[c.checkStatus] ?? "default"} style={{ marginInlineEnd: 0 }}>
                  {checkLabels[c.checkStatus] ?? c.checkStatus}
                </Tag>
              ) : null}
              <span className="pisa-mono text-xs">今日 {c.todayCount} 次</span>
            </Space>
            <span className="pisa-mono pisa-text-tertiary text-[11px]">下次巡检：{formatTime(c.nextCheckAt)}</span>
          </Space>
        );
      },
    },
  ];
}
