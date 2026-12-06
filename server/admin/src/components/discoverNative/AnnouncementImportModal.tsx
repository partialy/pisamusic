import { useEffect, useMemo, useState } from "react";
import { ImportOutlined, SearchOutlined } from "@ant-design/icons";
import { Alert, Button, Input, Modal, Table, Tag, Typography } from "antd";
import type { ColumnsType } from "antd/es/table";
import { fetchAnnouncements } from "../../api/client";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import type { Announcement } from "../../types/config";
import {
  createDiscoverItemId,
  extractAnnouncementPlainSummary,
  type DiscoverNoticeItem,
} from "../../types/discoverNative";
import { ModalTitle } from "../ui/ModalTitle";

type Props = {
  open: boolean;
  onCancel: () => void;
  onImport: (item: DiscoverNoticeItem) => void;
};

export default function AnnouncementImportModal({ open, onCancel, onImport }: Props) {
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [list, setList] = useState<Announcement[]>([]);
  const [keyword, setKeyword] = useState("");

  useEffect(() => {
    if (!open) return;
    let active = true;
    setLoading(true);
    setError(null);
    fetchAnnouncements()
      .then((rows) => {
        if (active) setList(rows);
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : "加载公告列表失败");
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [open]);

  const filtered = useMemo(() => {
    const q = keyword.trim().toLowerCase();
    if (!q) return list;
    return list.filter((ann) => {
      const summary = extractAnnouncementPlainSummary(ann, 200).toLowerCase();
      return (
        summary.includes(q) ||
        (ann.publisher ?? "").toLowerCase().includes(q) ||
        ann.id.toLowerCase().includes(q)
      );
    });
  }, [keyword, list]);

  const columns: ColumnsType<Announcement> = [
    {
      title: "公告摘要",
      key: "summary",
      render: (_, ann) => (
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-1.5">
            <Tag color={ann.enabled ? "green" : "default"} style={{ marginInlineEnd: 0 }}>
              {ann.enabled ? "已启用" : "已停用"}
            </Tag>
            {ann.publisher && (
              <Typography.Text type="secondary" className="text-xs">
                {ann.publisher}
              </Typography.Text>
            )}
            {ann.time && (
              <Typography.Text type="secondary" className="text-xs">
                · {ann.time}
              </Typography.Text>
            )}
          </div>
          <div className="text-sm">{extractAnnouncementPlainSummary(ann)}</div>
        </div>
      ),
    },
    {
      title: "操作",
      key: "action",
      width: 96,
      align: "right",
      render: (_, ann) => (
        <Button
          type="primary"
          size="small"
          icon={<ImportOutlined />}
          onClick={() => {
            onImport({
              id: createDiscoverItemId("notice"),
              sourceAnnouncementId: ann.id,
              badge: "公告",
              tone: "brand",
              title: extractAnnouncementPlainSummary(ann, 120),
              action: ann.gotoAction ?? { default: "pm://action/open_page?page=announcements" },
            });
          }}
        >
          导入
        </Button>
      ),
    },
  ];

  return (
    <Modal
      open={open}
      centered
      title={
        <ModalTitle
          icon={<ImportOutlined className="text-blue-500" />}
          title="从公告管理导入"
        />
      }
      onCancel={onCancel}
      footer={null}
      width={MODAL_WIDTH.md}
      destroyOnClose
    >
      <div className={`${MODAL_BODY_SCROLL_CLASS} space-y-3 pt-2`}>
        <Input
          allowClear
          prefix={<SearchOutlined />}
          placeholder="搜索公告正文、发布人或 ID"
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
        />
        {error && <Alert type="error" showIcon message={error} />}
        <Table
          rowKey="id"
          size="small"
          bordered
          loading={loading}
          dataSource={filtered}
          columns={columns}
          pagination={{ pageSize: 6, showSizeChanger: false }}
        />
      </div>
    </Modal>
  );
}
