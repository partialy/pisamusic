import { DatabaseOutlined, CopyOutlined } from "@ant-design/icons";
import { useRowContextMenu, menuDivider, copyRowValue } from "../../hooks/useRowContextMenu";
import { useOpenRawRecord } from "../rawRecord/RawRecordProvider";
import DefaultAvatarAction from "../user/DefaultAvatarAction";
import { useNavigate } from "react-router-dom";
import { useEffect, useMemo, useState, type Key } from "react";
import {
  Avatar,
  Button,
  Input,
  Popconfirm,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CrownOutlined,
  GiftOutlined,
  AccountBookOutlined,
  DeleteOutlined,
  EditOutlined,
  EyeOutlined,
  MessageOutlined,
  SafetyOutlined,
  ReloadOutlined,
  SearchOutlined,
  UserOutlined,
} from "@ant-design/icons";
import type { AdminUserFilter, AdminUserListItem } from "../../types/config";
import type { DirectMessageTarget } from "../user/DirectMessageDrawer";
import { formatTimestamp } from "../../utils/date";

const { Text } = Typography;

type Props = {
  users: AdminUserListItem[];
  total: number;
  offset: number;
  limit: number;
  filter: AdminUserFilter;
  loading: boolean;
  deletingId: string | null;
  selectedUsers: AdminUserListItem[];
  themeColor: string;
  onSelectionChange: (users: AdminUserListItem[]) => void;
  onFilterChange: (filter: AdminUserFilter) => void;
  onPageChange: (offset: number) => void;
  onRefresh: () => void;
  onView: (user: AdminUserListItem) => void;
  onEdit: (user: AdminUserListItem) => void;
  onChangeRestriction: (user: AdminUserListItem) => void;
  onDelete: (user: AdminUserListItem) => void | Promise<void>;
  onMessage: (target: DirectMessageTarget) => void;
  onBatchVip: () => void;
  onBatchBenefit:()=>void;
  onBenefit:(user:AdminUserListItem)=>void;
};

export default function UserManagementTab({
  users,
  total,
  offset,
  limit,
  filter,
  loading,
  deletingId,
  selectedUsers,
  onSelectionChange,
  onFilterChange,
  onPageChange,
  onRefresh,
  onView,
  onEdit,
  onChangeRestriction,
  onDelete,
  onMessage,
  onBatchVip,
  onBatchBenefit,
  onBenefit,
}: Props) {
  const navigate = useNavigate();
  const [keyword, setKeyword] = useState(filter.keyword ?? "");

  useEffect(() => {
    setKeyword(filter.keyword ?? "");
  }, [filter.keyword]);

  const selectedMap = useMemo(
    () => new Map(selectedUsers.map((user) => [user.id, user])),
    [selectedUsers],
  );

  const handleTableSelectionChange = (keys: Key[], pageRows: AdminUserListItem[]) => {
    const keySet = new Set(keys.map(String));
    const next = new Map(selectedMap);
    for (const id of [...next.keys()]) {
      if (!keySet.has(id)) next.delete(id);
    }
    for (const user of pageRows) {
      if (user) next.set(user.id, user);
    }
    if(next.size>500){message.warning("单批最多 500 位用户");return;}
    onSelectionChange([...next.values()]);
  };

  const handleSearch = () => {
    onFilterChange({ keyword: keyword.trim() || undefined });
  };

  const handleReset = () => {
    setKeyword("");
    onFilterChange({});
  };

  const openRaw=useOpenRawRecord();
  const context=useRowContextMenu(users,`users:${offset}:${limit}:${filter.keyword??""}`,loading,(record)=>[
    {key:"detail",label:"用户详情",icon:<EyeOutlined/>,run:()=>onView(record)},
    {key:"edit",label:"编辑资料",icon:<EditOutlined/>,run:()=>onEdit(record)},
    {key:"restriction",label:"账号状态",icon:<SafetyOutlined/>,run:()=>onChangeRestriction(record)},
    {key:"message",label:"发送私信",icon:<MessageOutlined/>,run:()=>onMessage({kind:"user",id:record.id,label:record.nickname?.trim()||record.username||record.id})},
    {key:"benefit",label:"发放权益",icon:<GiftOutlined/>,run:()=>onBenefit(record)},
    {key:"ledger",label:"永久次数流水",icon:<AccountBookOutlined/>,run:()=>navigate("/download-quota?tab=extraLedger&subjectType=user&subjectKey="+encodeURIComponent(record.id))},
    menuDivider("raw-separator"),
    {key:"raw",label:"原始数据",icon:<DatabaseOutlined/>,run:()=>openRaw({entity:"user",id:record.id})},
    {key:"copy",label:"复制用户 ID",icon:<CopyOutlined/>,run:()=>copyRowValue(record.id)},
    menuDivider("danger-separator"),
    {key:"delete",label:"删除用户",icon:<DeleteOutlined/>,danger:true,disabled:deletingId!==null,run:()=>{context.modal.confirm({title:"确认删除该用户？",content:`确定删除 "${record.nickname?.trim()||record.username}"（登录名：${record.username}）吗？该账号的收藏与歌单数据将被级联删除。`,okText:"确定删除",cancelText:"取消",okButtonProps:{danger:true},onOk:()=>onDelete(record)});}}
  ]);
  const columns: ColumnsType<AdminUserListItem> = [
    {
      title: "用户",
      key: "user",
      width: 248,
      render: (_, record) => {
        const avatarSrc = record.avatarUrl || record.avatar;
        const displayName = record.nickname?.trim() || record.username || "未命名用户";
        return (
          <Space size={10} align="center" className="min-w-0">
            <Avatar
              size={34}
              src={avatarSrc}
              icon={!avatarSrc ? <UserOutlined /> : undefined}
              className="shrink-0"
              style={{ border: "1px solid var(--pisa-page-line)" }}
            >
              {!avatarSrc ? displayName.slice(0, 1).toUpperCase() : undefined}
            </Avatar>
            <div className="min-w-0 flex-1">
              <Text strong ellipsis className="block max-w-[172px]" title={displayName}>
                {displayName}
              </Text>
              <Text type="secondary" ellipsis className="block max-w-[172px] text-xs" title={record.username}>
                登录名：{record.username || "-"}
              </Text>
              <Tooltip title={record.id}>
                <Text type="secondary" className="pisa-mono block truncate max-w-[172px]">
                  {record.id}
                </Text>
              </Tooltip>
            </div>
          </Space>
        );
      },
    },
    {
      title: "邮箱",
      dataIndex: "email",
      key: "email",
      width: 220,
      ellipsis: true,
      render: (email: string) =>
        email ? (
          <Text copyable={{ text: email }} className="pisa-mono pisa-text-secondary">
            {email}
          </Text>
        ) : (
          <span className="pisa-text-tertiary">-</span>
        ),
    },
    {
      title: "VIP 状态",
      key: "vip",
      width: 176,
      render: (_, record) => {
        const isVip = Boolean(
          record.vip ||
            (record.vipEnabled && record.vipExpiresAt && record.vipExpiresAt > Date.now()),
        );
        return (
          <div className="min-w-0 space-y-0.5">
            {isVip ? (
              <>
                <Tag color="gold" style={{ marginInlineEnd: 0 }}>
                  VIP Lv{record.vipLevel ?? 1}
                </Tag>
                {record.vipExpiresAt ? (
                  <div className="pisa-mono pisa-text-tertiary">
                    至 {formatTimestamp(record.vipExpiresAt)}
                  </div>
                ) : null}
              </>
            ) : (
              <Tag style={{ marginInlineEnd: 0 }}>普通</Tag>
            )}
            {record.isContributor ? (
              <Tooltip title={`有效投稿账号 ${record.contributorSummary?.activeAccountCount ?? 0} 个 · 累计奖励 ${record.contributorSummary?.totalDownloadsEarned ?? 0} 次下载${record.contributorSummary?.level!=null?" · 萤火 Lv."+record.contributorSummary.level+" · 成长值 "+record.contributorSummary.growthValue+" · 请求 "+record.contributorSummary.totalRequestCount:""}`}>
                <Tag color="cyan" style={{ marginInlineEnd: 0 }}>投稿人</Tag>
              </Tooltip>
            ) : null}
          </div>
        );
      },
    },
    {
      title: "账号状态",
      key: "accountStatus",
      width: 155,
      render: (_, record) => {
        if (record.accountStatus !== "banned" || (record.banExpiresAt !== null && record.banExpiresAt <= Date.now())) {
          return <Tag color="green">正常</Tag>;
        }
        return record.banExpiresAt === null ? <Tag color="red">永久封禁</Tag> : (
          <div className="space-y-0.5">
            <Tag color="orange">临时封禁</Tag>
            <div className="pisa-mono pisa-text-tertiary">至 {formatTimestamp(record.banExpiresAt)}</div>
          </div>
        );
      },
    },
    {
      title: "同步版本",
      dataIndex: "syncVersion",
      key: "syncVersion",
      width: 96,
      align: "center",
      render: (version: number) => (
        <Tag color="blue" className="pisa-mono" style={{ marginInlineEnd: 0 }}>
          v{version}
        </Tag>
      ),
    },
    {
      title: "曲库统计",
      key: "stats",
      width: 292,
      render: (_, record) => (
        <Space size={[4, 4]} wrap>
          <Tag color="cyan" style={{ marginInlineEnd: 0 }}>
            歌曲 {record.stats.favoriteSongs}
          </Tag>
          <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>
            收藏歌单 {record.stats.favoritePlaylists}
          </Tag>
          <Tag color="purple" style={{ marginInlineEnd: 0 }}>
            自建 {record.stats.userPlaylists}
          </Tag>
          <Tag color="orange" style={{ marginInlineEnd: 0 }}>
            听歌 {record.stats.listeningTracks ?? 0}
          </Tag>
        </Space>
      ),
    },
    {
      title: "创建时间",
      dataIndex: "createdAt",
      key: "createdAt",
      width: 156,
      render: (ts: number) => (
        <span className="pisa-mono pisa-text-tertiary">{formatTimestamp(ts)}</span>
      ),
    },
    {
      title: "最后登录",
      dataIndex: "lastLoginAt",
      key: "lastLoginAt",
      width: 156,
      render: (ts: number | null) => (
        <span className="pisa-mono pisa-text-tertiary">{ts ? formatTimestamp(ts) : "-"}</span>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 235,
      align: "right",
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="发放权益"><Button type="link" size="small" aria-label="发放权益" icon={<GiftOutlined/>} onClick={()=>onBenefit(record)}/></Tooltip>
          <Tooltip title="永久次数流水"><Button aria-label="永久次数流水" type="link" size="small" icon={<AccountBookOutlined/>} onClick={()=>navigate("/download-quota?tab=extraLedger&subjectType=user&subjectKey="+encodeURIComponent(record.id))}/></Tooltip>
          <Tooltip title="用户详情">
            <Button
              type="link"
              size="small"
              aria-label="用户详情"
              icon={<EyeOutlined />}
              onClick={() => onView(record)}
            />
          </Tooltip>
          <Tooltip title="发送私信">
            <Button
              type="link"
              size="small"
              aria-label="发送私信"
              icon={<MessageOutlined />}
              onClick={() =>
                onMessage({
                  kind: "user",
                  id: record.id,
                  label: record.nickname?.trim() || record.username || record.id,
                })
              }
            />
          </Tooltip>
          <Tooltip title="编辑资料">
            <Button
              type="link"
              size="small"
              aria-label="编辑资料"
              icon={<EditOutlined />}
              onClick={() => onEdit(record)}
            />
          </Tooltip>
          <Tooltip title="账号状态">
            <Button type="link" size="small" aria-label="账号状态" icon={<SafetyOutlined />}
              onClick={() => onChangeRestriction(record)} />
          </Tooltip>
          <Tooltip title="删除用户">
            <Popconfirm
              title="确认删除该用户？"
              description={`确定删除 "${record.nickname?.trim() || record.username}"（登录名：${record.username}）吗？该账号的收藏与歌单数据将被级联删除。`}
              onConfirm={() => onDelete(record)}
              okText="确定删除"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button
                type="link"
                danger
                size="small"
                aria-label="删除用户"
                icon={<DeleteOutlined />}
                loading={deletingId === record.id}
              />
            </Popconfirm>
          </Tooltip>
        </Space>
      ),
    },
  ];

  const hasFilter = Boolean(filter.keyword);

  return (
    <div className="space-y-4">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h2 className="pisa-panel-title">用户列表</h2>
            <Tag style={{ marginInlineEnd: 0 }}>账号治理</Tag>
          </div>
          <p className="pisa-page-desc">
            管理注册账号资料、VIP 权益与曲库同步概览；可直接勾选列表用户或在弹窗内搜索勾选后批量发放权益
          </p>
        </div>

        <div className="pisa-page-actions">
          <DefaultAvatarAction onChanged={onRefresh} />
          <Button icon={<CrownOutlined />} onClick={onBatchVip}>批量取消 VIP</Button>
          <Button type="primary" icon={<GiftOutlined />} onClick={onBatchBenefit}>
            {selectedUsers.length > 0
              ? `批量权益 (${selectedUsers.length})`
              : "批量权益"}
          </Button>
          <Button icon={<ReloadOutlined />} onClick={onRefresh} loading={loading}>
            刷新
          </Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Input
                placeholder="搜索用户 ID、邮箱、登录名或昵称"
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
                onPressEnter={handleSearch}
                allowClear
                onClear={() => onFilterChange({})}
                style={{ width: 280 }}
              />
              <Button type="primary" onClick={handleSearch}>
                查询
              </Button>
              {hasFilter ? <Button onClick={handleReset}>重置</Button> : null}
            </div>

            <div className="pisa-toolbar-extra">
              {selectedUsers.length > 0 ? (
                <Space size={8}>
                  <Tag color="blue" style={{ marginInlineEnd: 0 }}>
                    已选 {selectedUsers.length} 人
                  </Tag>
                  <Button
                    type="link"
                    size="small"
                    style={{ paddingInline: 0 }}
                    onClick={() => onSelectionChange([])}
                  >
                    清空勾选
                  </Button>
                </Space>
              ) : null}
              <span className="text-xs pisa-text-tertiary">共 {total} 位用户</span>
            </div>
          </div>

          {context.contextHolder}{context.menu}
          <Table<AdminUserListItem>
            onRow={context.onRow}
            rowKey="id"
            columns={columns}
            dataSource={users}
            loading={loading}
            size="middle"
            scroll={{ x: 1704 }}
            bordered
            rowSelection={{
              selectedRowKeys: selectedUsers.map((user) => user.id),
              preserveSelectedRowKeys: true,
              getCheckboxProps:user=>({disabled:selectedUsers.length>=500&&!selectedMap.has(user.id)}),
              onChange: handleTableSelectionChange,
            }}
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total,
              showTotal: (t) => `共 ${t} 条记录`,
              showQuickJumper: true,
              onChange: (page) => onPageChange((page - 1) * limit),
            }}
          />
        </div>
      </section>
    </div>
  );
}
