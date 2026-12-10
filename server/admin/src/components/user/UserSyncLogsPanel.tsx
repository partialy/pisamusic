import { Button, Input, Select, Space, Table, Tag, Typography } from "antd";
import type { ColumnsType } from "antd/es/table";
import { ReloadOutlined, SearchOutlined } from "@ant-design/icons";
import type {
  AdminUserSyncLogFilter,
  AdminUserSyncLogItem,
  AdminUserSyncLogsPage,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";

const { Text } = Typography;

type Props = {
  page: AdminUserSyncLogsPage;
  loading: boolean;
  filter: AdminUserSyncLogFilter;
  onFilterChange: (next: AdminUserSyncLogFilter) => void;
  onPageChange: (offset: number) => void;
  onPageSizeChange?: (limit: number) => void;
  onRefresh: () => void;
};

function itemTypeTag(itemType: string) {
  switch (itemType) {
    case "favorite_song":
      return <Tag color="cyan" style={{ marginInlineEnd: 0 }}>收藏歌曲</Tag>;
    case "favorite_playlist":
      return <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>收藏歌单</Tag>;
    case "user_playlist":
      return <Tag color="purple" style={{ marginInlineEnd: 0 }}>自建歌单</Tag>;
    case "playlist_track":
      return <Tag color="blue" style={{ marginInlineEnd: 0 }}>歌单曲目</Tag>;
    default:
      return <Tag style={{ marginInlineEnd: 0 }}>{itemType || "-"}</Tag>;
  }
}

export default function UserSyncLogsPanel({
  page,
  loading,
  filter,
  onFilterChange,
  onPageChange,
  onPageSizeChange,
  onRefresh,
}: Props) {
  const columns: ColumnsType<AdminUserSyncLogItem> = [
    {
      title: "版本",
      dataIndex: "version",
      key: "version",
      width: 84,
      render: (version: number) => (
        <Tag color="cyan" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
          v{version}
        </Tag>
      ),
    },
    {
      title: "动作",
      dataIndex: "action",
      key: "action",
      width: 80,
      align: "center",
      render: (action: string) =>
        action === "delete" ? (
          <Tag color="error" style={{ marginInlineEnd: 0 }}>删除</Tag>
        ) : (
          <Tag color="success" style={{ marginInlineEnd: 0 }}>写入</Tag>
        ),
    },
    {
      title: "类型",
      dataIndex: "itemType",
      key: "itemType",
      width: 100,
      render: (itemType: string) => itemTypeTag(itemType),
    },
    {
      title: "摘要 / 键值",
      key: "itemKey",
      ellipsis: true,
      render: (_, item) => (
        <div className="min-w-0">
          <div className="text-xs font-medium pisa-text-primary truncate">
            {item.summary || "-"}
          </div>
          <Text copyable={{ text: item.itemKey }} className="pisa-mono pisa-text-tertiary">
            {item.itemKey}
          </Text>
        </div>
      ),
    },
    {
      title: "设备 / 操作 ID",
      key: "deviceOp",
      width: 196,
      ellipsis: true,
      render: (_, item) => (
        <div className="min-w-0">
          <div className="pisa-mono pisa-text-secondary truncate">{item.deviceId || "-"}</div>
          <Text copyable={{ text: item.opId }} className="pisa-mono pisa-text-tertiary">
            {item.opId}
          </Text>
        </div>
      ),
    },
    {
      title: "客户端时间 / 落库时间",
      key: "time",
      width: 176,
      render: (_, item) => (
        <div className="pisa-mono leading-5">
          <div className="pisa-text-secondary truncate">{item.clientUpdatedAt || "-"}</div>
          <div className="pisa-text-tertiary">{formatTimestamp(item.serverUpdatedAt)}</div>
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-3">
      <div className="pisa-toolbar" style={{ marginBottom: 0 }}>
        <div className="pisa-toolbar-filters">
          <Select
            aria-label="变更类型"
            size="small"
            value={filter.itemType || "all"}
            style={{ width: 120 }}
            onChange={(value) => onFilterChange({ ...filter, itemType: value })}
            options={[
              { value: "all", label: "全部类型" },
              { value: "favorite_song", label: "收藏歌曲" },
              { value: "favorite_playlist", label: "收藏歌单" },
              { value: "user_playlist", label: "自建歌单" },
              { value: "playlist_track", label: "歌单曲目" },
            ]}
          />
          <Select
            aria-label="变更动作"
            size="small"
            value={filter.action || "all"}
            style={{ width: 100 }}
            onChange={(value) => onFilterChange({ ...filter, action: value })}
            options={[
              { value: "all", label: "全部动作" },
              { value: "upsert", label: "写入" },
              { value: "delete", label: "删除" },
            ]}
          />
          <Input
            size="small"
            allowClear
            placeholder="设备 ID"
            style={{ width: 144 }}
            value={filter.deviceId || ""}
            onChange={(e) => onFilterChange({ ...filter, deviceId: e.target.value })}
          />
          <Input
            size="small"
            allowClear
            prefix={<SearchOutlined className="pisa-text-tertiary" />}
            placeholder="搜索 itemKey / opId"
            style={{ width: 204 }}
            value={filter.keyword || ""}
            onChange={(e) => onFilterChange({ ...filter, keyword: e.target.value })}
          />
        </div>
        <div className="pisa-toolbar-extra">
          <Space size={6} wrap>
            <Tag color="cyan" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
              当前 v{page.syncVersion}
            </Tag>
            <Tag className="pisa-mono" style={{ marginInlineEnd: 0 }}>
              日志下限 v{page.syncLogFloor}
            </Tag>
            <Button size="small" icon={<ReloadOutlined />} onClick={onRefresh} loading={loading}>
              刷新
            </Button>
          </Space>
        </div>
      </div>

      <Table<AdminUserSyncLogItem>
        rowKey="version"
        columns={columns}
        dataSource={page.list}
        loading={loading}
        size="small"
        bordered
        scroll={{ x: 860 }}
        expandable={{
          expandedRowRender: (record) => (
            <pre
              className="m-0 max-h-48 overflow-auto rounded-md p-2.5 pisa-mono pisa-text-secondary whitespace-pre-wrap break-all"
              style={{
                border: "1px solid var(--pisa-page-line)",
                background: "var(--pisa-page-subtle)",
              }}
            >
              {record.payloadJson}
            </pre>
          ),
        }}
        pagination={{
          current: Math.floor(page.offset / page.limit) + 1,
          pageSize: page.limit,
          total: page.total,
          showTotal: (total) => `共 ${total} 条变更日志`,
          showQuickJumper: true,
          showSizeChanger: Boolean(onPageSizeChange),
          pageSizeOptions: [10,20,50,100],
          onChange: (nextPage,size) => size!==page.limit&&onPageSizeChange?onPageSizeChange(size):onPageChange((nextPage-1)*page.limit),
        }}
      />
    </div>
  );
}
