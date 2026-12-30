import RawRecordTable from "../table/RawRecordTable";
import { useEffect, useState } from "react";
import { Alert, Button, DatePicker, Input, Select, Space, Tag, Tooltip } from "antd";
import type { ColumnsType } from "antd/es/table";
import { EyeOutlined, SearchOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import { fetchSongDownloadRecords } from "../../api/songDownloads";
import { downloadSourceOptions } from "../../types/musicSources";
import type { SongDownloadRecordItem } from "../../types/songDownloads";
import { DEFAULT_MUSIC_COVER_URL, handleMusicCoverError, resolveSongCoverUrl } from "../../utils/songCover";
import SongDownloadRecordDetailDrawer from "./SongDownloadRecordDetailDrawer";

type RecordFilters = {
  keyword: string;
  source: string;
  platform: string;
  subjectType: string;
  page: number;
  dates: [string, string] | null;
};

export const DEFAULT_RECORD_FILTERS: RecordFilters = {
  keyword: "", source: "all", platform: "all", subjectType: "all", page: 1, dates: null,
};
const PAGE_SIZE = 20;
const DAY_FORMAT = "YYYY-MM-DD";

export default function SongDownloadRecordsTab({ filters, onFiltersChange, refreshVersion, fixedUserId }: {
  filters: RecordFilters;
  onFiltersChange: (filters: RecordFilters) => void;
  refreshVersion: number;
  fixedUserId?: string;
}) {
  const { keyword, source, platform, subjectType, page, dates } = filters;
  const [data, setData] = useState<Awaited<ReturnType<typeof fetchSongDownloadRecords>>>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [retry, setRetry] = useState(0);
  const [detailRecord, setDetailRecord] = useState<SongDownloadRecordItem>();
  const startDay = dates?.[0];
  const endDay = dates?.[1];

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(undefined);
    setData(undefined);
    void fetchSongDownloadRecords({
      keyword: keyword.trim() || undefined,
      source, platform,
      subjectType: fixedUserId ? "user" : subjectType,
      userId: fixedUserId,
      startDay, endDay,
      offset: (page - 1) * PAGE_SIZE,
      limit: PAGE_SIZE,
    })
      .then((data) => { if (active) setData(data); })
      .catch((error) => {
        if (active) setError(error instanceof Error ? error.message : "加载下载流水失败");
      })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [keyword, source, platform, subjectType, fixedUserId, startDay, endDay, page, refreshVersion, retry]);

  const allColumns: ColumnsType<SongDownloadRecordItem> = [
    {
      title: "时间",
      dataIndex: "createdAt",
      width: 165,
      render: (ts: number) => new Date(ts).toLocaleString("zh-CN"),
    },
    {
      title: "歌曲",
      render: (_v, r) => {
        const coverSrc = resolveSongCoverUrl(r.coverUrl, 240);
        return (
          <div className="flex items-center gap-2.5">
            <img
              src={coverSrc || DEFAULT_MUSIC_COVER_URL}
              alt=""
              className="h-9 w-9 shrink-0 rounded object-cover bg-[var(--pisa-page-subtle)]"
              onError={handleMusicCoverError}
            />
            <div className="min-w-0">
              <div className="font-medium pisa-text-primary truncate max-w-[220px]">{r.songName || "未知歌曲"}</div>
              <div className="text-xs pisa-text-secondary truncate max-w-[220px]">{r.singer || "未知歌手"}</div>
            </div>
          </div>
        );
      },
    },
    {
      title: "音源 / 音质",
      width: 150,
      render: (_v, r) => (
        <Space size={4}>
          <Tag>{r.source.toUpperCase()}</Tag>
          <span className="font-mono text-xs pisa-text-secondary">{r.qualityKey}</span>
        </Space>
      ),
    },
    {
      title: "端平台",
      dataIndex: "platform",
      width: 95,
      render: (p: string) => <Tag color={p === "android" ? "green" : "blue"}>{p === "android" ? "Android" : "PC"}</Tag>,
    },
    {
      key: "subject",
      title: "用户 / 设备",
      render: (_v, r) => (
        <div className="text-xs">
          {r.userId ? (
            <div>
              <Tag color="blue" className="!mr-1">账号</Tag>
              <span className="font-medium pisa-text-primary">{r.username || r.userId}</span>
            </div>
          ) : (
            <Tag color="purple">游客设备</Tag>
          )}
          <div className="pisa-text-tertiary mt-0.5 truncate max-w-[220px]">
            {r.deviceName || r.deviceId}
          </div>
        </div>
      ),
    },
    {
      title: "批次 ID",
      dataIndex: "batchId",
      width: 140,
      render: (id: string) => <span className="font-mono text-xs pisa-text-tertiary">{id.slice(0, 8)}…</span>,
    },
    {
      title: "操作",
      width: 72,
      fixed: "right",
      align: "center",
      render: (_v, r) => (
        <Tooltip title="查看下载详情">
          <Button
            type="link"
            size="small"
            icon={<EyeOutlined />}
            aria-label="查看下载详情"
            onClick={() => setDetailRecord(r)}
          />
        </Tooltip>
      ),
    },
  ];
  const columns = fixedUserId ? allColumns.filter((column) => column.key !== "subject") : allColumns;

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head"><h2 className="pisa-panel-title">{fixedUserId ? "该用户下载记录" : "下载记录"}</h2></div>
      <div className="pisa-panel-body space-y-3">
        <div className="pisa-toolbar-filters">
          <Input
            allowClear
            aria-label="搜索下载流水"
            placeholder={fixedUserId ? "歌名 / 歌手 / 专辑 / 歌曲 ID" : "歌名 / 歌手 / 用户名 / 设备 ID"}
            prefix={<SearchOutlined />}
            value={keyword}
            onChange={(event) => onFiltersChange({ ...filters, page: 1, keyword: event.target.value })}
            className="w-64 max-w-full"
          />
          <Select
            aria-label="下载音源"
            value={source}
            onChange={(source) => onFiltersChange({ ...filters, page: 1, source })}
            className="w-28"
            options={downloadSourceOptions}
          />
          <Select
            aria-label="下载平台"
            value={platform}
            onChange={(platform) => onFiltersChange({ ...filters, page: 1, platform })}
            className="w-28"
            options={[
              { value: "all", label: "全部平台" },
              { value: "desktop", label: "PC" },
              { value: "android", label: "Android" },
            ]}
          />
          {!fixedUserId && (
            <Select
              aria-label="下载主体"
              value={subjectType}
              onChange={(subjectType) => onFiltersChange({ ...filters, page: 1, subjectType })}
              className="w-32"
              options={[
                { value: "all", label: "全部主体" },
                { value: "user", label: "已登录账号" },
                { value: "device", label: "游客设备" },
              ]}
            />
          )}
          <DatePicker.RangePicker
            aria-label="下载日期范围（北京时间）"
            placeholder={["开始日期", "结束日期"]}
            value={dates ? [dayjs(dates[0]), dayjs(dates[1])] : null}
            onChange={(range) => onFiltersChange({
              ...filters,
              page: 1,
              dates: range?.[0] && range[1] ? [range[0].format(DAY_FORMAT), range[1].format(DAY_FORMAT)] : null,
            })}
            className="max-w-full"
          />
        </div>
        <p className="m-0 text-xs pisa-text-secondary">
          日期筛选按北京时间。每条记录对应一首下载歌曲{fixedUserId ? "，仅统计该账号的下载记录。" : "。"}
        </p>
        {error && <Alert type="error" showIcon message={error} action={<Button size="small" onClick={() => setRetry((value) => value + 1)}>重试</Button>} />}

        <RawRecordTable rawEntity="song-download" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setDetailRecord(r)}]}
          rowKey="id"
          size="middle"
          bordered
          scroll={{ x: 1000 }}
          loading={loading}
          columns={columns}
          dataSource={data?.list ?? []}
          pagination={{
            current: page,
            pageSize: PAGE_SIZE,
            total: data?.total ?? 0,
            showSizeChanger: false,
            onChange: (page) => onFiltersChange({ ...filters, page }),
            showTotal: (total) => "共 " + total + " 条下载记录",
          }}
        />
      </div>
      {detailRecord && <SongDownloadRecordDetailDrawer record={detailRecord} onClose={() => setDetailRecord(undefined)} />}
    </section>
  );
}
