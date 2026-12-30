import { useState } from "react";
import { Button, Empty, Segmented, Space, message } from "antd";
import { CopyOutlined } from "@ant-design/icons";
import type { CredentialDiagnosticSnapshotState } from "../../api/musicCredentials";
import { formatBeijingTime } from "./VipDetailTable";

function formatJson(raw: string | null | undefined): string {
  if (!raw) return "";
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
}

export default function DiagnosticSnapshotPanel({ snapshot }: { snapshot: CredentialDiagnosticSnapshotState }) {
  const [tab, setTab] = useState<"current" | "previous">("current");
  const [msg, contextHolder] = message.useMessage();
  const activeRaw = tab === "current" ? snapshot.current : snapshot.previous;
  const formatted = formatJson(activeRaw);

  async function copyActive() {
    if (!formatted) return;
    try {
      await navigator.clipboard.writeText(formatted);
      msg.success("已复制 JSON");
    } catch {
      msg.error("复制失败");
    }
  }

  return (
    <section className="space-y-2" aria-label="检测识别快照">
      {contextHolder}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Space size={8} wrap>
          <Segmented
            size="small"
            value={tab}
            onChange={(value) => setTab(value as "current" | "previous")}
            options={[
              { label: "当前状态", value: "current" },
              { label: "上一状态", value: "previous" },
            ]}
          />
          <span className="pisa-mono pisa-text-tertiary text-xs">
            更新时间：{snapshot.updatedAt ? formatBeijingTime(snapshot.updatedAt) : "—"}
          </span>
        </Space>
        <Button size="small" icon={<CopyOutlined />} disabled={!formatted} onClick={() => void copyActive()}>
          复制 JSON
        </Button>
      </div>
      {formatted ? (
        <pre className="pisa-mono whitespace-pre-wrap break-all max-h-80 overflow-auto select-text m-0 p-3 rounded-lg bg-[var(--pisa-surface-subtle)] border border-[var(--pisa-border-subtle)] text-xs">
          {formatted}
        </pre>
      ) : (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={tab === "current" ? "暂无当前识别快照" : "暂无上一状态快照"}
        />
      )}
    </section>
  );
}
