import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { Alert, Button, Input, Select, Space, Table, Tag, Tooltip } from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  EditOutlined,
  PlusOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import {
  fetchQuotaStates,
  fetchSubjectQuotaDetail,
} from "../../api/songDownloads";
import type {
  AdminQuotaStateItem,
  QuotaDimensionSnapshot,
  QuotaTargetRef,
  SongDownloadTierSource,
} from "../../types/songDownloads";
import QuotaOverrideModal from "./QuotaOverrideModal";
import QuotaTargetPickerModal from "./QuotaTargetPickerModal";

function formatDim(dim: QuotaDimensionSnapshot): string {
  if (dim.limit === null) return `已用 ${dim.used} / 不限`;
  return `余 ${dim.remaining} / ${dim.limit}（用 ${dim.used}）`;
}

function toTargetRef(item: AdminQuotaStateItem): QuotaTargetRef {
  return {
    subjectType: item.subjectType,
    subjectKey: item.subjectKey,
    displayName: item.displayName,
    secondaryLabel: item.secondaryLabel,
  };
}

const TIER_BADGE_MAP: Record<SongDownloadTierSource, { label: string; color: string }> = {
  override: { label: "独立覆盖", color: "gold" },
  vip: { label: "VIP档", color: "magenta" },
  standard: { label: "大众档", color: "blue" },
  guest: { label: "游客档", color: "default" },
};

type QuotaFilters = { subjectType: string; keyword: string; page: number };
export const DEFAULT_QUOTA_FILTERS: QuotaFilters = { subjectType: "all", keyword: "", page: 1 };
const PAGE_SIZE = 20;

export default function SongDownloadQuotaTab({ filters, onFiltersChange, refreshVersion }: {
  filters: QuotaFilters;
  onFiltersChange: (filters: QuotaFilters) => void;
  refreshVersion: number;
}) {
  const { subjectType, keyword, page } = filters;
  const [data, setData] = useState<Awaited<ReturnType<typeof fetchQuotaStates>>>();
  const [loadingRows, setLoadingRows] = useState(true);
  const [listError, setListError] = useState<string>();
  const [retry, setRetry] = useState(0);
  const [pickerOpen, setPickerOpen] = useState(false);
  const [selectedTableTargets, setSelectedTableTargets] = useState<Map<string, QuotaTargetRef>>(new Map());
  const [editingSingle, setEditingSingle] = useState<AdminQuotaStateItem | null>(null);
  const [editingBatch, setEditingBatch] = useState<QuotaTargetRef[]>([]);
  const [openingDetail, setOpeningDetail] = useState(false);
  const [detailError, setDetailError] = useState<{ target: QuotaTargetRef; message: string }>();
  const detailRequest = useRef(0);
  const rows = data?.list ?? [];
  const total = data?.total ?? 0;

  useEffect(() => {
    let active = true;
    setLoadingRows(true);
    setListError(undefined);
    setData(undefined);
    void fetchQuotaStates({
      subjectType,
      keyword: keyword.trim() || undefined,
      offset: (page - 1) * PAGE_SIZE,
      limit: PAGE_SIZE,
    })
      .then((data) => { if (active) setData(data); })
      .catch((error) => {
        if (active) setListError(error instanceof Error ? error.message : "加载配额列表失败");
      })
      .finally(() => { if (active) setLoadingRows(false); });
    return () => { active = false; };
  }, [subjectType, keyword, page, refreshVersion, retry]);

  useEffect(() => () => { detailRequest.current++; }, []);

  const openConfigForTargets = async (targets: QuotaTargetRef[]) => {
    if (targets.length === 0 || openingDetail) return;
    const request = ++detailRequest.current;
    setDetailError(undefined);
    if (targets.length === 1) {
      const [target] = targets;
      setOpeningDetail(true);
      try {
        const detail = await fetchSubjectQuotaDetail(target.subjectType, target.subjectKey);
        if (request !== detailRequest.current) return;
        setEditingBatch([]);
        setEditingSingle(detail);
      } catch (error) {
        if (request === detailRequest.current) {
          setDetailError({ target, message: error instanceof Error ? error.message : "读取主体配额失败" });
        }
      } finally {
        if (request === detailRequest.current) setOpeningDetail(false);
      }
      return;
    }
    setEditingSingle(null);
    setEditingBatch(targets);
  };

  const handlePickerConfirm = async (targets: QuotaTargetRef[]) => {
    setPickerOpen(false);
    await openConfigForTargets(targets);
  };

  const columns: ColumnsType<AdminQuotaStateItem> = [
    {
      title: "主体",
      render: (_v, r) => {
        const badge = r.tierSource ? TIER_BADGE_MAP[r.tierSource] : null;
        return (
          <div>
            <Space size={6}>
              <Tag color={r.subjectType === "user" ? "blue" : "purple"}>
                {r.subjectType === "user" ? "账号" : "设备"}
              </Tag>
              <span className="font-medium pisa-text-primary">{r.displayName}</span>
              {badge && <Tag color={badge.color}>{badge.label}</Tag>}
            </Space>
            <div className="mt-0.5 break-all pisa-mono text-xs pisa-text-tertiary">{r.subjectKey}</div>
          </div>
        );
      },
    },
    {
      title: "额外次数",
      width: 100,
      align: "right",
      render: (_v, r) => (
        <Link className="text-xs font-medium text-[var(--pisa-page-success)]" to={"/download-quota?tab=extraLedger&subjectType="+r.subjectType+"&subjectKey="+encodeURIComponent(r.subjectKey)}>{r.extraRemaining ?? 0}</Link>
      ),
    },
    { title: "每日", width: 160, render: (_v, r) => <span className="text-xs">{formatDim(r.daily)}</span> },
    { title: "每周", width: 160, render: (_v, r) => <span className="text-xs">{formatDim(r.weekly)}</span> },
    { title: "每月", width: 160, render: (_v, r) => <span className="text-xs">{formatDim(r.monthly)}</span> },
    { title: "总计", width: 160, render: (_v, r) => <span className="text-xs">{formatDim(r.total)}</span> },
    {
      title: "操作",
      width: 72,
      fixed: "right",
      align: "center",
      render: (_v, r) => (
        <Tooltip title="配置下载配额">
          <Button
            type="link"
            size="small"
            aria-label="配置下载配额"
            icon={<EditOutlined />}
            disabled={openingDetail}
            onClick={() => void openConfigForTargets([toTargetRef(r)])}
          />
        </Tooltip>
      ),
    },
  ];

  const selectedCount = selectedTableTargets.size;

  return (
    <div className="space-y-4">
      <section className="pisa-panel">
        <div className="pisa-panel-head">
          <div>
            <h2 className="pisa-panel-title">用户与设备用量</h2>
            <p className="pisa-page-desc">查看主体用量和独立覆盖。默认规则在 <Link to="/download-quota">播放与下载</Link> 维护。</p>
          </div>
          <div className="pisa-page-actions">
            <Button type="primary" icon={<PlusOutlined />} loading={openingDetail} onClick={() => setPickerOpen(true)}>
              选择用户 / 设备配置
            </Button>
          </div>
        </div>
        <div className="pisa-panel-body space-y-3">
          <div className="pisa-toolbar !mb-0">
            <div className="pisa-toolbar-filters">
              <Input
                allowClear
                aria-label="搜索配额用量"
                placeholder="搜索用户名 / 邮箱 / 设备名 / ID"
                prefix={<SearchOutlined />}
                value={keyword}
                onChange={(event) => onFiltersChange({ ...filters, page: 1, keyword: event.target.value })}
                className="w-64 max-w-full"
              />
              <Select
                value={subjectType}
                aria-label="配额主体"
                onChange={(subjectType) => onFiltersChange({ ...filters, page: 1, subjectType })}
                className="w-28"
                options={[
                  { value: "all", label: "全部主体" },
                  { value: "user", label: "账号" },
                  { value: "device", label: "游客设备" },
                ]}
              />
            </div>

            {selectedCount > 0 && (
              <Space>
                <Button size="small" onClick={() => setSelectedTableTargets(new Map())}>
                  取消勾选
                </Button>
                <Button
                  size="small"
                  loading={openingDetail}
                  onClick={() => void openConfigForTargets([...selectedTableTargets.values()])}
                >
                  批量配置已选 ({selectedCount})
                </Button>
              </Space>
            )}
          </div>

          {listError && <Alert type="error" showIcon message={listError} action={<Button size="small" onClick={() => setRetry((value) => value + 1)}>重试列表</Button>} />}
          {detailError && <Alert type="error" showIcon message={detailError.message} action={
            <Button size="small" onClick={() => void openConfigForTargets([detailError.target])}>重试读取配额</Button>
          } />}

          <Table
            rowKey={(r) => `${r.subjectType}:${r.subjectKey}`}
            size="middle"
            bordered
            scroll={{ x: 1100 }}
            loading={loadingRows}
            columns={columns}
            dataSource={rows}
            rowSelection={{
              selectedRowKeys: rows
                .map((r) => `${r.subjectType}:${r.subjectKey}`)
                .filter((k) => selectedTableTargets.has(k)),
              onSelect: (record, selected) => {
                const key = `${record.subjectType}:${record.subjectKey}`;
                setSelectedTableTargets((prev) => {
                  const next = new Map(prev);
                  if (selected) next.set(key, toTargetRef(record));
                  else next.delete(key);
                  return next;
                });
              },
              onSelectAll: (selected) => {
                setSelectedTableTargets((prev) => {
                  const next = new Map(prev);
                  for (const row of rows) {
                    const key = `${row.subjectType}:${row.subjectKey}`;
                    if (selected) next.set(key, toTargetRef(row));
                    else next.delete(key);
                  }
                  return next;
                });
              },
            }}
            pagination={{
              current: page,
              pageSize: PAGE_SIZE,
              total,
              showSizeChanger: false,
              onChange: (page) => onFiltersChange({ ...filters, page }),
              showTotal: (t) => `共 ${t} 条`,
            }}
          />
        </div>
      </section>

      <QuotaTargetPickerModal
        open={pickerOpen}
        onClose={() => setPickerOpen(false)}
        onConfirm={(targets) => void handlePickerConfirm(targets)}
      />

      <QuotaOverrideModal
        open={Boolean(editingSingle) || editingBatch.length > 1}
        target={editingSingle}
        batchTargets={editingBatch}
        onClose={() => {
          setEditingSingle(null);
          setEditingBatch([]);
        }}
        onSaved={() => {
          setSelectedTableTargets(new Map());
          setRetry((value) => value + 1);
        }}
      />
    </div>
  );
}
