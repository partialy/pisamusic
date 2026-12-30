import { useEffect, useState } from "react";
import { Alert, Button, Descriptions, Drawer, Skeleton, Tag, Typography } from "antd";
import type { DescriptionsProps } from "antd";
import { fetchAdminWebsiteDownloadDetail, fetchAdminWebsiteVisitDetail } from "../../api/client";
import type { AdminWebsiteDownloadDetail, AdminWebsiteVisitDetail, WebsiteRecordType } from "../../types/config";
import { RELEASE_PLATFORM_LABELS, RELEASE_PLATFORM_TAG_COLORS } from "../../utils/releaseFormHelpers";
import { formatTimestamp } from "../../utils/date";

type Detail =
  | { type: "visit"; record: AdminWebsiteVisitDetail }
  | { type: "download"; record: AdminWebsiteDownloadDetail };

function CopyValue({ value }: { value: string | null | undefined }) {
  return <Typography.Text copyable={value ? { text: value } : undefined} className="pisa-mono break-all">{value || "—"}</Typography.Text>;
}

function describeDetail(detail: Detail): DescriptionsProps["items"] {
  const record = detail.record;
  const common = [
    { key: "id", label: "记录 ID", children: <CopyValue value={record.id} /> },
    { key: "domain", label: "域名", children: record.domain ? <CopyValue value={record.domain} /> : "未知域名" },
    { key: "createdAt", label: detail.type === "visit" ? "访问时间" : "下载时间", children: formatTimestamp(record.createdAt) },
    { key: "ip", label: "IP 地址", children: <CopyValue value={record.ipAddress} /> },
    { key: "referrer", label: "来源页面", children: <CopyValue value={record.referrer} /> },
  ];
  if (detail.type === "visit") {
    const visit = detail.record;
    return [
      ...common,
      { key: "day", label: "访问日期", children: visit.visitDay },
      { key: "path", label: "访问路径", children: <CopyValue value={visit.path || "/"} /> },
      { key: "visitor", label: "访客哈希", children: <CopyValue value={visit.visitorHash} /> },
      { key: "language", label: "语言", children: visit.language || "—" },
      { key: "timezone", label: "时区", children: visit.timezone || "—" },
      { key: "screen", label: "屏幕分辨率", children: visit.screenWidth + " × " + visit.screenHeight + " px" },
    ];
  }
  const download = detail.record;
  return [
    ...common,
    { key: "day", label: "下载日期", children: download.downloadDay },
    { key: "platform", label: "平台", children: <Tag color={RELEASE_PLATFORM_TAG_COLORS[download.platform]}>{RELEASE_PLATFORM_LABELS[download.platform]}</Tag> },
    { key: "version", label: "版本号", children: download.version || "—" },
    { key: "file", label: "文件记录 ID", children: <CopyValue value={download.fileRecordId} /> },
  ];
}

export default function WebsiteRecordDetailDrawer({ recordType, id, onClose }: {
  recordType: WebsiteRecordType;
  id: string;
  onClose: () => void;
}) {
  const [detail, setDetail] = useState<Detail>();
  const [error, setError] = useState<string>();
  const [retry, setRetry] = useState(0);

  useEffect(() => {
    let current = true;
    async function load() {
      try {
        const next: Detail = recordType === "visit"
          ? { type: "visit", record: await fetchAdminWebsiteVisitDetail(id) }
          : { type: "download", record: await fetchAdminWebsiteDownloadDetail(id) };
        if (current) setDetail(next);
      } catch (reason) {
        if (current) setError(reason instanceof Error ? reason.message : "记录详情加载失败");
      }
    }
    void load();
    return () => { current = false; };
  }, [id, recordType, retry]);

  return (
    <Drawer
      open
      width="min(100vw, 520px)"
      title={recordType === "visit" ? "访问记录详情" : "下载记录详情"}
      onClose={onClose}
    >
      {error ? (
        <Alert type="error" showIcon message={error} action={<Button size="small" onClick={() => {
          setError(undefined);
          setRetry((value) => value + 1);
        }}>重试</Button>} />
      ) : detail ? (
        <div className="space-y-4">
          <Descriptions bordered size="small" column={1} items={describeDetail(detail)} />
          <section>
            <h3 className="mb-2 text-sm font-medium pisa-text-primary">浏览器标识</h3>
            <div className="break-all rounded-md bg-[var(--pisa-page-subtle)] p-3">
              <CopyValue value={detail.record.userAgent} />
            </div>
          </section>
        </div>
      ) : <Skeleton active />}
    </Drawer>
  );
}
