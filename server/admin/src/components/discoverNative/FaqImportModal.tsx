import { useCallback, useEffect, useState } from "react";
import { ImportOutlined, SearchOutlined } from "@ant-design/icons";
import { Alert, Button, Input, Modal, Table, Tag } from "antd";
import type { ColumnsType } from "antd/es/table";
import { getFaqV2, listFaqs } from "../../api/faqs";
import { extractPmDocPlainText } from "../../shared/pmDoc/protocol";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { createDiscoverItemId, type DiscoverFaqItem } from "../../types/discoverNative";
import type { FaqSummary } from "../../types/faq";
import { ModalTitle } from "../ui/ModalTitle";

type Props = {
  open: boolean;
  onCancel: () => void;
  onImport: (item: DiscoverFaqItem) => void;
};

function sanitizeFaqPlainText(raw: string): string {
  const cleaned = raw.replace(/\s+/g, " ").trim();
  return cleaned.length <= 600 ? cleaned : `${cleaned.slice(0, 599)}…`;
}

export default function FaqImportModal({ open, onCancel, onImport }: Props) {
  const [loading, setLoading] = useState(false);
  const [importingId, setImportingId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [keyword, setKeyword] = useState("");
  const [offset, setOffset] = useState(0);
  const [total, setTotal] = useState(0);
  const [rows, setRows] = useState<FaqSummary[]>([]);

  const load = useCallback(async (nextOffset: number, nextKeyword: string) => {
    setLoading(true);
    setError(null);
    try {
      const page = await listFaqs({
        offset: nextOffset,
        limit: 8,
        keyword: nextKeyword.trim(),
        type: "all",
        visible: "all",
      });
      setRows(page.list);
      setTotal(page.total);
      setOffset(page.offset);
    } catch (err) {
      setError(err instanceof Error ? err.message : "加载 FAQ 列表失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!open) return;
    setOffset(0);
    void load(0, keyword);
  }, [open, load]);

  const handleImport = async (item: FaqSummary) => {
    if (importingId) return;
    setImportingId(item.id);
    try {
      const detail = await getFaqV2(item.id);
      const plain = detail.content ? extractPmDocPlainText(detail.content) : "";
      const answer = sanitizeFaqPlainText(plain || detail.answer || item.summary || "请查看常见问题详情");
      onImport({
        id: createDiscoverItemId("faq"),
        sourceFaqId: item.id,
        question: item.title.trim().slice(0, 120),
        answer,
      });
    } catch (err) {
      setError(err instanceof Error ? err.message : "读取 FAQ 详情失败");
    } finally {
      setImportingId(null);
    }
  };

  const columns: ColumnsType<FaqSummary> = [
    {
      title: "问题与摘要",
      key: "title",
      render: (_, item) => (
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-1.5">
            <Tag color={item.visible ? "green" : "default"} style={{ marginInlineEnd: 0 }}>
              {item.visible ? "公开" : "隐藏"}
            </Tag>
            <Tag color={item.type === "article" ? "geekblue" : "cyan"} style={{ marginInlineEnd: 0 }}>
              {item.type === "article" ? "图文" : "文字"}
            </Tag>
            <span className="font-medium">{item.title}</span>
          </div>
          {item.summary && (
            <div className="text-xs pisa-text-secondary line-clamp-2">{item.summary}</div>
          )}
        </div>
      ),
    },
    {
      title: "操作",
      key: "action",
      width: 96,
      align: "right",
      render: (_, item) => (
        <Button
          type="primary"
          size="small"
          icon={<ImportOutlined />}
          loading={importingId === item.id}
          onClick={() => void handleImport(item)}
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
          title="从 FAQ 管理导入纯文本摘要"
        />
      }
      onCancel={onCancel}
      footer={null}
      width={MODAL_WIDTH.md}
      destroyOnClose
    >
      <div className={`${MODAL_BODY_SCROLL_CLASS} space-y-3 pt-2`}>
        <Input.Search
          allowClear
          enterButton={<SearchOutlined />}
          placeholder="搜索问题标题或内容关键词"
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
          onSearch={(val) => void load(0, val)}
        />
        {error && <Alert type="error" showIcon message={error} />}
        <Table
          rowKey="id"
          size="small"
          bordered
          loading={loading}
          dataSource={rows}
          columns={columns}
          pagination={{
            current: Math.floor(offset / 8) + 1,
            pageSize: 8,
            total,
            showSizeChanger: false,
            onChange: (page) => void load((page - 1) * 8, keyword),
          }}
        />
      </div>
    </Modal>
  );
}
