import { useEffect, useMemo, useState } from "react";
import { Alert, Input, Space, Table, Tag, Typography } from "antd";
import type { ColumnsType } from "antd/es/table";
import type { AdminUserListItem } from "../../types/config";
import { fetchAdminUsers } from "../../api/client";
import { formatTimestamp } from "../../utils/date";

const PAGE_SIZE = 10;
const SEARCH_DEBOUNCE_MS = 350;

type AdminUserPickerProps = {
  selected: AdminUserListItem[];
  onChange: (users: AdminUserListItem[]) => void;
};

/**
 * 后台选人组件：服务端分页 + 关键字搜索，跨页保留勾选。
 * 通过 selected / onChange 受控，父级只关心最终选中的用户集合。
 */
export default function AdminUserPicker({ selected, onChange }: AdminUserPickerProps) {
  const [keyword, setKeyword] = useState("");
  const [appliedKeyword, setAppliedKeyword] = useState("");
  const [page, setPage] = useState(1);
  const [rows, setRows] = useState<AdminUserListItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    const timer = setTimeout(() => {
      setAppliedKeyword(keyword.trim());
      setPage(1);
    }, SEARCH_DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [keyword]);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    fetchAdminUsers({ keyword: appliedKeyword, offset: (page - 1) * PAGE_SIZE, limit: PAGE_SIZE })
      .then(result => {
        if (controller.signal.aborted) return;
        setRows(result.list);
        setTotal(result.total);
      })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : "加载用户列表失败");
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [appliedKeyword, page]);

  const selectedMap = useMemo(() => new Map(selected.map(user => [user.id, user])), [selected]);

  /** 跨页合并勾选：保留非当前页已选项，移除被取消项，补入当前页新选项。 */
  const handleSelectionChange = (keys: React.Key[], pageRows: AdminUserListItem[]) => {
    const idSet = new Set(keys.map(String));
    const next = new Map(selectedMap);
    for (const id of [...next.keys()]) if (!idSet.has(id)) next.delete(id);
    for (const user of pageRows) next.set(user.id, user);
    onChange([...next.values()]);
  };

  const columns: ColumnsType<AdminUserListItem> = [
    {
      title: "用户",
      key: "user",
      render: (_value, user) => <div className="min-w-0">
        <div className="truncate font-medium">{user.username}</div>
        <div className="truncate font-mono text-xs text-slate-400">{user.id}</div>
      </div>,
    },
    {
      title: "邮箱",
      dataIndex: "email",
      width: 210,
      ellipsis: true,
      render: (email: string) => <span className="font-mono text-xs">{email || "—"}</span>,
    },
    {
      title: "当前 VIP",
      key: "vip",
      width: 190,
      render: (_value, user) => user.vip
        ? <Space size={4} wrap>
          <Tag color="gold">VIP Lv{user.vipLevel ?? 1}</Tag>
          <span className="text-xs text-slate-500">{user.vipExpiresAt ? formatTimestamp(user.vipExpiresAt) : "—"}</span>
        </Space>
        : <Tag>普通</Tag>,
    },
  ];

  return <div className="space-y-2">
    <Input
      allowClear
      placeholder="搜索用户名、邮箱或用户 ID"
      value={keyword}
      onChange={event => setKeyword(event.target.value)}
    />
    {error && <Alert showIcon type="error" message={error} />}
    <Table<AdminUserListItem>
      size="small"
      bordered
      rowKey="id"
      loading={loading}
      columns={columns}
      dataSource={rows}
      scroll={{ x: 620, y: 220 }}
      rowSelection={{
        selectedRowKeys: selected.map(user => user.id),
        preserveSelectedRowKeys: true,
        onChange: handleSelectionChange,
      }}
      pagination={{
        current: page,
        pageSize: PAGE_SIZE,
        total,
        size: "small",
        showSizeChanger: false,
        showTotal: count => `共 ${count} 位用户`,
        onChange: setPage,
      }}
      locale={{ emptyText: appliedKeyword ? "没有匹配的用户" : "暂无用户" }}
    />
    <div className="flex flex-wrap items-center gap-2">
      <Typography.Text type="secondary" className="text-xs">已选 {selected.length} 人</Typography.Text>
      {selected.length > 0 && <Typography.Link className="text-xs" onClick={() => onChange([])}>清空</Typography.Link>}
    </div>
    {selected.length > 0 && <Space wrap size={4}>
      {selected.map(user => <Tag key={user.id} closable
        onClose={() => onChange(selected.filter(item => item.id !== user.id))}>
        {user.username || user.email || user.id}
      </Tag>)}
    </Space>}
  </div>;
}
