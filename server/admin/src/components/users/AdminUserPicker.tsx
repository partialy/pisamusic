import { useEffect, useMemo, useState, type Key } from "react";
import { Alert, Input, Space, Table, Tag, Typography, message } from "antd";
import type { ColumnsType } from "antd/es/table";
import { SearchOutlined } from "@ant-design/icons";
import type { AdminUserListItem } from "../../types/config";
import { fetchAdminUsers } from "../../api/client";
import { formatTimestamp } from "../../utils/date";

const PAGE_SIZE = 8;
const SEARCH_DEBOUNCE_MS = 300;

type AdminUserPickerProps = {
  selected: AdminUserListItem[];
  onChange: (users: AdminUserListItem[]) => void;
  refreshKey?: number;
  maxSelection?:number;
};

/**
 * 后台选人组件：服务端分页 + 关键字搜索，跨页保留勾选。
 * 通过 selected / onChange 受控，父级只关心最终选中的用户集合。
 */
export default function AdminUserPicker({
  selected,
  onChange,
  refreshKey = 0,
  maxSelection,
}: AdminUserPickerProps) {
  const [keyword, setKeyword] = useState("");
  const [appliedKeyword, setAppliedKeyword] = useState("");
  const [page, setPage] = useState(1);
  const [rows, setRows] = useState<AdminUserListItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setAppliedKeyword(keyword.trim());
      setPage(1);
    }, SEARCH_DEBOUNCE_MS);
    return () => window.clearTimeout(timer);
  }, [keyword]);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    fetchAdminUsers({ keyword: appliedKeyword || undefined, offset: (page - 1) * PAGE_SIZE, limit: PAGE_SIZE })
      .then((result) => {
        if (controller.signal.aborted) return;
        setRows(result.list);
        setTotal(result.total);
      })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted) {
          setError(reason instanceof Error ? reason.message : "加载用户列表失败");
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [appliedKeyword, page, refreshKey]);

  const selectedMap = useMemo(() => new Map(selected.map((user) => [user.id, user])), [selected]);

  /** 跨页合并勾选：保留非当前页已选项，移除被取消项，补入当前页新选项。 */
  const handleSelectionChange = (keys: Key[], pageRows: AdminUserListItem[]) => {
    const idSet = new Set(keys.map(String));
    const next = new Map(selectedMap);
    for (const id of [...next.keys()]) {
      if (!idSet.has(id)) next.delete(id);
    }
    for (const user of pageRows) {
      if (user) next.set(user.id, user);
    }
    if(maxSelection!==undefined&&next.size>maxSelection){message.warning("最多选择 "+maxSelection+" 位用户");return;}
    onChange([...next.values()]);
  };

  const columns: ColumnsType<AdminUserListItem> = [
    {
      title: "用户",
      key: "user",
      render: (_value, user) => (
        <div className="min-w-0">
          <div className="truncate font-medium pisa-text-primary">{user.nickname?.trim() || user.username || "未命名用户"}</div>
          <div className="truncate text-xs pisa-text-secondary">登录名：{user.username || "-"}</div>
          <div className="truncate pisa-mono pisa-text-tertiary">{user.id}</div>
        </div>
      ),
    },
    {
      title: "邮箱",
      dataIndex: "email",
      width: 210,
      ellipsis: true,
      render: (email: string) => <span className="pisa-mono pisa-text-secondary">{email || "—"}</span>,
    },
    {
      title: "当前 VIP",
      key: "vip",
      width: 200,
      render: (_value, user) => {
        const isVip = Boolean(
          user.vip || (user.vipEnabled && user.vipExpiresAt && user.vipExpiresAt > Date.now()),
        );
        return isVip ? (
          <Space size={4} wrap>
            <Tag color="gold" style={{ marginInlineEnd: 0 }}>
              VIP Lv{user.vipLevel ?? 1}
            </Tag>
            <span className="pisa-mono pisa-text-tertiary">
              {user.vipExpiresAt ? formatTimestamp(user.vipExpiresAt) : "—"}
            </span>
          </Space>
        ) : (
          <Tag style={{ marginInlineEnd: 0 }}>普通</Tag>
        );
      },
    },
  ];

  return (
    <div className="space-y-2.5">
      <Input
        allowClear
        prefix={<SearchOutlined className="pisa-text-tertiary" />}
        placeholder="搜索昵称、登录名、邮箱或用户 ID（支持跨页勾选）"
        value={keyword}
        onChange={(event) => setKeyword(event.target.value)}
      />
      {error ? <Alert showIcon type="error" message={error} /> : null}
      <Table<AdminUserListItem>
        size="small"
        bordered
        rowKey="id"
        loading={loading}
        columns={columns}
        dataSource={rows}
        scroll={{ x: 600, y: 232 }}
        rowSelection={{
          selectedRowKeys: selected.map((user) => user.id),
          preserveSelectedRowKeys: true,
          getCheckboxProps:user=>({disabled:maxSelection!==undefined&&selected.length>=maxSelection&&!selectedMap.has(user.id)}),
          onChange: handleSelectionChange,
        }}
        pagination={{
          current: page,
          pageSize: PAGE_SIZE,
          total,
          size: "small",
          showSizeChanger: false,
          showTotal: (count) => `共 ${count} 位用户`,
          onChange: setPage,
        }}
        locale={{ emptyText: appliedKeyword ? "没有匹配的用户" : "暂无用户" }}
      />
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Typography.Text type="secondary" className="text-xs">
          已选 {selected.length} 位用户
        </Typography.Text>
        {selected.length > 0 ? (
          <Typography.Link className="text-xs" onClick={() => onChange([])}>
            清空已选
          </Typography.Link>
        ) : null}
      </div>
      {selected.length > 0 ? (
        <div
          className="max-h-20 overflow-y-auto rounded-md p-2"
          style={{
            border: "1px solid var(--pisa-page-line)",
            background: "var(--pisa-page-subtle)",
          }}
        >
          <Space wrap size={[4, 4]}>
            {selected.map((user) => (
              <Tag
                key={user.id}
                closable
                style={{ marginInlineEnd: 0 }}
                onClose={() => onChange(selected.filter((item) => item.id !== user.id))}
              >
                {user.nickname?.trim() || user.username || user.email || user.id}
              </Tag>
            ))}
          </Space>
        </div>
      ) : null}
    </div>
  );
}
