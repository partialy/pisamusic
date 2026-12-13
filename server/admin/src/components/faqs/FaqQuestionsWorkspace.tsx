import RawRecordTable from "../table/RawRecordTable";

import { useCallback, useEffect, useRef, useState } from "react";
import { Alert, Button, Input, Select, Space, Tag, message } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import { getFaqQuestion, listFaqQuestions } from "../../api/faqs";
import type { FaqPage, QaQuestion, QaQuestionDetail, QaQuestionStatus } from "../../types/faq";
import { FaqQuestionEditor } from "./FaqQuestionEditor";

const questionLabels: Record<QaQuestionStatus, string> = {
  pending: "待回复", replied: "已私下回复", published: "已公开", unpublished: "已撤下",
};
type Filters = Parameters<typeof listFaqQuestions>[0];
const initialFilters: Filters = { offset: 0, limit: 20, keyword: "", status: "all" };

type Props = {
  active: boolean;
  refresh: number;
  onPublishedChange: () => void;
  onDirtyChange: (dirty: boolean) => void;
};

export function FaqQuestionsWorkspace({ active, refresh, onPublishedChange, onDirtyChange }: Props) {
  const [filters, setFilters] = useState(initialFilters);
  const [keyword, setKeyword] = useState("");
  const [page, setPage] = useState<FaqPage<QaQuestion>>();
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(false);
  const [detail, setDetail] = useState<QaQuestionDetail | null>(null);
  const [opening, setOpening] = useState<string | null>(null);
  const generation = useRef(0);
  const openLock = useRef(false);

  const reload = useCallback(async () => {
    const request = ++generation.current;
    setLoading(true);
    setError("");
    try {
      const result = await listFaqQuestions(filters);
      if (request !== generation.current) return;
      if (!result.list.length && result.offset > 0 && result.total <= result.offset) {
        setFilters(previous => ({ ...previous, offset: Math.max(0, Math.floor((result.total - 1) / previous.limit) * previous.limit) }));
      } else setPage(result);
    } catch (failure) {
      if (request === generation.current) setError(failure instanceof Error ? failure.message : "读取提问失败");
    } finally {
      if (request === generation.current) setLoading(false);
    }
  }, [filters]);

  useEffect(() => {
    if (active) void reload();
    return () => { generation.current++; };
  }, [active, refresh, reload]);

  async function open(item: QaQuestion) {
    if (openLock.current) return;
    openLock.current = true;
    setOpening(item.id);
    try { setDetail(await getFaqQuestion(item.id)); }
    catch (failure) { void message.error(failure instanceof Error ? failure.message : "读取提问详情失败"); }
    finally { openLock.current = false; setOpening(null); }
  }

  const columns: ColumnsType<QaQuestion> = [
    { title: "提问", dataIndex: "title", render: (title: string) => <span className="break-words font-medium">{title}</span> },
    { title: "状态", width: 122, render: (_, item) => (
      <Tag color={item.status === "published" ? "green" : item.status === "pending" ? "orange" : "default"}>{questionLabels[item.status]}</Tag>
    ) },
    { title: "提问时间", width: 172, render: (_, item) => new Date(item.askedAt).toLocaleString("zh-CN", { hour12: false }) },
    { title: "操作", width: 96, align: "right", render: (_, item) => (
      <Button type="link" onClick={() => void open(item)} disabled={Boolean(opening)} loading={opening === item.id}>处理</Button>
    ) },
  ];

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-body space-y-3">
        <Space wrap>
          <Input.Search aria-label="搜索用户提问" placeholder="搜索原始标题或描述" maxLength={100} allowClear
            value={keyword} onChange={event => setKeyword(event.target.value)}
            onSearch={value => setFilters(previous => ({ ...previous, keyword: value.trim(), offset: 0 }))} />
          <Select<QaQuestionStatus | "all"> aria-label="筛选提问状态" value={filters.status} style={{ width: 130 }}
            onChange={status => setFilters(previous => ({ ...previous, status, offset: 0 }))}
            options={[{ value: "all", label: "全部状态" }, ...Object.entries(questionLabels).map(([value, label]) => ({
              value: value as QaQuestionStatus, label,
            }))]} />
          <Button icon={<ReloadOutlined />} loading={loading} onClick={() => void reload()}>刷新</Button>
        </Space>
        {error && <Alert type="error" showIcon message={error} />}
        <RawRecordTable<QaQuestion> rawEntity="qa-question" rawActions={r=>[{key:"detail",label:"处理问题",disabled:Boolean(opening),run:()=>void open(r)}]} rowKey="id" size="middle" bordered scroll={{ x: 650 }} loading={loading} columns={columns}
          dataSource={page?.list ?? []} locale={{ emptyText: "暂无用户提问" }} pagination={{
            current: Math.floor(filters.offset / filters.limit) + 1, pageSize: filters.limit, total: page?.total ?? 0,
            showSizeChanger: true, onChange: (page, limit) => setFilters(previous => ({ ...previous, offset: (page - 1) * limit, limit })),
          }} />
      </div>
      {detail && <FaqQuestionEditor key={detail.id} initial={detail} onClose={() => setDetail(null)}
        onDirtyChange={onDirtyChange} onSaved={published => {
          void reload();
          if (published) onPublishedChange();
        }} />}
    </section>
  );
}
