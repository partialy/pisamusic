import { DatabaseOutlined } from "@ant-design/icons";
import { useRowContextMenu, menuDivider, copyRowValue } from "../../hooks/useRowContextMenu";
import { useOpenRawRecord } from "../rawRecord/RawRecordProvider";
import { useOpenDetail } from "../detail/detailContext";
import { useCallback, useEffect, useRef, useState } from "react";
import {
  Avatar,
  Button,
  Input,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CopyOutlined,
  DeleteOutlined,
  MailOutlined,
  MobileOutlined,
  ReloadOutlined,
  SearchOutlined,
  UserOutlined,
} from "@ant-design/icons";
import { deleteVerificationCode, fetchVerificationCodes } from "../../api/client";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import type {
  VerificationCodeFilter,
  VerificationCodePurpose,
  VerificationCodeRecord,
  VerificationCodeStatus,
} from "../../types/config";
import { formatTimestamp } from "../../utils/date";

const { Text } = Typography;

type Props = {
  themeColor: string;
};

type VerificationCodesTabState = {
  filter: VerificationCodeFilter;
  offset: number;
  limit: number;
};

const DEFAULT_FILTER: VerificationCodeFilter = {
  channel: "all",
  purpose: "all",
  status: "all",
  keyword: "",
};

const PURPOSE_OPTIONS: Array<{ label: string; value: string }> = [
  { label: "全部验证类型", value: "all" },
  { label: "账号注册", value: "register" },
  { label: "快速登录", value: "login" },
  { label: "重置密码", value: "reset_password" },
  { label: "换绑邮箱", value: "profile_email" },
  { label: "绑定手机", value: "profile_phone" },
];

const CHANNEL_OPTIONS: Array<{ label: string; value: string }> = [
  { label: "全部通道", value: "all" },
  { label: "邮箱", value: "email" },
  { label: "手机号", value: "phone" },
];

const STATUS_OPTIONS: Array<{ label: string; value: string }> = [
  { label: "全部状态", value: "all" },
  { label: "已验证", value: "verified" },
  { label: "有效中", value: "sent" },
  { label: "已过期", value: "expired" },
  { label: "发送失败", value: "failed" },
];

const PURPOSE_TAG_MAP: Record<VerificationCodePurpose, { label: string; color: string }> = {
  register: { label: "注册", color: "cyan" },
  login: { label: "登录", color: "purple" },
  reset_password: { label: "重置密码", color: "red" },
  profile_email: { label: "换绑邮箱", color: "orange" },
  profile_phone: { label: "换绑手机", color: "geekblue" },
};

const PAGE_SIZE_DEFAULT = 20;

export default function VerificationCodesTab({ themeColor: _ }: Props) {
  const { registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<VerificationCodesTabState>("verificationCodes");

  const [items, setItems] = useState<VerificationCodeRecord[]>([]);
  const [total, setTotal] = useState(0);
  const [offset, setOffset] = useState<number>(() => savedState?.offset ?? 0);
  const [limit, setLimit] = useState<number>(() => savedState?.limit ?? PAGE_SIZE_DEFAULT);
  const [loading, setLoading] = useState(false);
  const [deletingId, setDeletingId] = useState<string | null>(null);

  const [activeFilter, setActiveFilter] = useState<VerificationCodeFilter>(
    () => savedState?.filter ?? DEFAULT_FILTER,
  );
  const [keyword, setKeyword] = useState<string>(() => savedState?.filter.keyword ?? "");

  const requestIdRef = useRef(0);

  useEffect(() => {
    setTabState<VerificationCodesTabState>("verificationCodes", {
      filter: activeFilter,
      offset,
      limit,
    });
  }, [activeFilter, limit, offset, setTabState]);

  const loadData = useCallback(async () => {
    const requestId = ++requestIdRef.current;
    setLoading(true);
    try {
      const data = await fetchVerificationCodes({
        ...activeFilter,
        offset,
        limit,
      });
      if (requestId !== requestIdRef.current) return;
      setItems(data.list);
      setTotal(data.total);
    } catch (err) {
      if (requestId !== requestIdRef.current) return;
      void message.error(err instanceof Error ? err.message : "获取验证码记录失败");
    } finally {
      if (requestId === requestIdRef.current) setLoading(false);
    }
  }, [activeFilter, offset, limit]);

  useEffect(() => {
    registerPageActions({ refresh: loadData });
    return () => registerPageActions(null);
  }, [loadData, registerPageActions]);

  useEffect(() => {
    void loadData();
  }, [loadData]);

  const applyFilter = (overrides?: Partial<VerificationCodeFilter>) => {
    setOffset(0);
    setActiveFilter((previous) => ({
      ...previous,
      keyword: keyword.trim(),
      ...overrides,
    }));
  };

  const handleReset = () => {
    setKeyword("");
    setOffset(0);
    setActiveFilter(DEFAULT_FILTER);
  };

  const handleDelete = async (record: VerificationCodeRecord) => {
    setDeletingId(record.id);
    try {
      await deleteVerificationCode(record.id);
      void message.success("验证码记录已删除");
      void loadData();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "删除失败");
    } finally {
      setDeletingId(null);
    }
  };

  const copyText = (text: string, tip = "已复制到剪贴板") => {
    if (!text) return;
    navigator.clipboard.writeText(text).then(
      () => void message.success(tip),
      () => void message.error("复制失败"),
    );
  };

  const renderStatusTag = (st: VerificationCodeStatus, errorMsg?: string) => {
    if (st === "verified") return <Tag color="success" style={{ marginInlineEnd: 0 }}>已验证</Tag>;
    if (st === "sent") return <Tag color="processing" style={{ marginInlineEnd: 0 }}>有效中</Tag>;
    if (st === "expired") return <Tag color="default" style={{ marginInlineEnd: 0 }}>已过期</Tag>;
    if (st === "failed") {
      return (
        <Tooltip title={errorMsg || "发送失败"}>
          <Tag color="error" style={{ marginInlineEnd: 0 }} className="cursor-help">
            发送失败
          </Tag>
        </Tooltip>
      );
    }
    return <Tag style={{ marginInlineEnd: 0 }}>{st}</Tag>;
  };

  const hasCustomFilter =
    activeFilter.channel !== "all" ||
    activeFilter.purpose !== "all" ||
    activeFilter.status !== "all" ||
    Boolean(activeFilter.keyword);

  const openRaw=useOpenRawRecord();
  const openDetail=useOpenDetail();
  const context=useRowContextMenu(items,`verification:${offset}:${limit}:${JSON.stringify(activeFilter)}`,loading,(record)=>[
    {key:"raw",label:"原始数据",icon:<DatabaseOutlined/>,run:()=>openRaw({entity:"verification-code",id:record.id})},
    {key:"user",label:"查看关联用户",icon:<UserOutlined/>,disabled:!record.userId,run:()=>record.userId&&openDetail({type:"user",id:record.userId})},
    {key:"device",label:"查看关联设备（类型未记录）",icon:<MobileOutlined/>,disabled:true,run:()=>{}},
    menuDivider("copy-separator"),
    {key:"copy-id",label:"复制记录 ID",icon:<CopyOutlined/>,run:()=>copyRowValue(record.id)},
    {key:"copy-target",label:"复制联系人",icon:<CopyOutlined/>,disabled:!record.target,run:()=>copyRowValue(record.target)},
    {key:"copy-code",label:"复制验证码",icon:<CopyOutlined/>,disabled:!record.code,run:()=>copyRowValue(record.code)},
    {key:"copy-ip",label:"复制客户端 IP",icon:<CopyOutlined/>,disabled:!record.clientIp,run:()=>copyRowValue(record.clientIp)},
    {key:"copy-device",label:"复制设备 ID",icon:<CopyOutlined/>,disabled:!record.deviceId,run:()=>copyRowValue(record.deviceId)},
    menuDivider("danger-separator"),
    {key:"delete",label:"删除验证码记录",icon:<DeleteOutlined/>,danger:true,disabled:deletingId!==null,run:()=>{context.modal.confirm({title:"确定删除此条验证码记录？",content:"删除后无法恢复",okText:"确定删除",cancelText:"取消",okButtonProps:{danger:true},onOk:()=>handleDelete(record)});}}
  ]);
  const columns: ColumnsType<VerificationCodeRecord> = [
    {
      title: "目标联系人",
      key: "target",
      width: 228,
      render: (_, record) => {
        const isEmail = record.channel === "email";
        return (
          <div className="flex items-center gap-1.5 min-w-0">
            {isEmail ? (
              <MailOutlined style={{ color: "var(--pisa-shell-accent, #1677ff)" }} className="shrink-0" />
            ) : (
              <MobileOutlined style={{ color: "var(--pisa-page-success)" }} className="shrink-0" />
            )}
            <Text strong ellipsis className="max-w-[156px]" title={record.target}>
              {record.target}
            </Text>
            <Tooltip title="复制联系人">
              <Button
                type="text"
                size="small"
                aria-label="复制联系人"
                icon={<CopyOutlined className="pisa-text-tertiary" style={{ fontSize: 12 }} />}
                onClick={() => copyText(record.target, "联系人已复制")}
              />
            </Tooltip>
          </div>
        );
      },
    },
    {
      title: "验证码",
      key: "code",
      width: 124,
      render: (_, record) => record.code ? (
        <div className="flex items-center gap-1 min-w-0">
          <Text strong className="pisa-mono">{record.code}</Text>
          <Tooltip title="复制验证码">
            <Button type="text" size="small" aria-label="复制验证码" icon={<CopyOutlined className="pisa-text-tertiary" style={{ fontSize: 12 }} />} onClick={() => copyText(record.code, "验证码已复制")} />
          </Tooltip>
        </div>
      ) : <span className="pisa-text-tertiary">-</span>,
    },
    {
      title: "验证类型",
      key: "purpose",
      width: 112,
      render: (_, record) => {
        const purposeConfig = PURPOSE_TAG_MAP[record.purpose] || {
          label: record.purpose,
          color: "default",
        };
        return (
          <Tag color={purposeConfig.color} style={{ marginInlineEnd: 0 }}>
            {purposeConfig.label}
          </Tag>
        );
      },
    },
    {
      title: "状态",
      key: "status",
      width: 100,
      align: "center",
      render: (_, record) => renderStatusTag(record.status, record.errorMessage),
    },
    {
      title: "触发用户",
      key: "user",
      width: 180,
      render: (_, record) => {
        if (!record.user) {
          return <span className="text-xs pisa-text-tertiary">游客 / 未登录</span>;
        }
        return (
          <Tooltip title={`用户 ID：${record.user.id} | 邮箱：${record.user.email}`}>
            <Space size={8} align="center" className="min-w-0">
              <Avatar
                size={24}
                src={record.user.avatarUrl}
                icon={!record.user.avatarUrl ? <UserOutlined /> : undefined}
                className="shrink-0"
                style={{ border: "1px solid var(--pisa-page-line)" }}
              >
                {!record.user.avatarUrl
                  ? (record.user.username || "?").slice(0, 1).toUpperCase()
                  : undefined}
              </Avatar>
              <Text strong ellipsis className="max-w-[116px] text-xs">
                {record.user.username}
              </Text>
            </Space>
          </Tooltip>
        );
      },
    },
    {
      title: "触发设备",
      key: "deviceId",
      width: 168,
      render: (_, record) => {
        if (!record.deviceId) return <span className="pisa-text-tertiary">-</span>;
        return (
          <div className="flex items-center gap-1 min-w-0">
            <Tooltip title={`完整设备 ID：${record.deviceId}`}>
              <span className="pisa-mono pisa-text-secondary truncate max-w-[116px]">
                {record.deviceId}
              </span>
            </Tooltip>
            <Tooltip title="复制设备 ID">
              <Button
                type="text"
                size="small"
                aria-label="复制设备 ID"
                icon={<CopyOutlined className="pisa-text-tertiary" style={{ fontSize: 12 }} />}
                onClick={() => copyText(record.deviceId, "设备 ID 已复制")}
              />
            </Tooltip>
          </div>
        );
      },
    },
    {
      title: "客户端 IP",
      dataIndex: "clientIp",
      key: "clientIp",
      width: 140,
      render: (ip: string) =>
        ip ? (
          <span className="pisa-mono pisa-text-secondary">{ip}</span>
        ) : (
          <span className="pisa-text-tertiary">-</span>
        ),
    },
    {
      title: "发送 / 验证时间",
      key: "time",
      width: 192,
      render: (_, record) => (
        <div className="pisa-mono leading-5">
          <div className="pisa-text-primary" title="发送时间">
            {formatTimestamp(record.createdAt)}
          </div>
          {record.verifiedAt ? (
            <div style={{ color: "var(--pisa-page-success)" }} title="验证时间">
              已验：{formatTimestamp(record.verifiedAt)}
            </div>
          ) : (
            <div className="pisa-text-tertiary" title="有效截止时间">
              截止：{formatTimestamp(record.expiresAt)}
            </div>
          )}
        </div>
      ),
    },
    {
      title: "操作",
      key: "action",
      width: 68,
      fixed: "right",
      align: "right",
      render: (_, record) => (
        <Tooltip title="删除验证码记录">
          <Popconfirm
            title="确定删除此条验证码记录？"
            description="删除后无法恢复"
            okText="确定删除"
            cancelText="取消"
            okButtonProps={{ danger: true, loading: deletingId === record.id }}
            onConfirm={() => void handleDelete(record)}
          >
            <Button
              type="link"
              danger
              size="small"
              aria-label="删除验证码记录"
              icon={<DeleteOutlined />}
              loading={deletingId === record.id}
            />
          </Popconfirm>
        </Tooltip>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">验证码记录</h1>
            <Tag style={{ marginInlineEnd: 0 }}>账号治理</Tag>
          </div>
          <p className="pisa-page-desc">
            查看邮箱与手机号验证码的发送、验证、过期与失败状态（不展示验证码明文）；筛选与分页跨标签保留
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} onClick={() => void loadData()} loading={loading}>
            刷新
          </Button>
        </div>
      </header>

      <section className="pisa-panel">
        <div className="pisa-panel-body">
          <div className="pisa-toolbar">
            <div className="pisa-toolbar-filters">
              <Select
                aria-label="发送通道"
                value={activeFilter.channel ?? "all"}
                onChange={(val) => applyFilter({ channel: val })}
                options={CHANNEL_OPTIONS}
                style={{ width: 120 }}
              />
              <Select
                aria-label="验证类型"
                value={activeFilter.purpose ?? "all"}
                onChange={(val) => applyFilter({ purpose: val })}
                options={PURPOSE_OPTIONS}
                style={{ width: 140 }}
              />
              <Select
                aria-label="验证状态"
                value={activeFilter.status ?? "all"}
                onChange={(val) => applyFilter({ status: val })}
                options={STATUS_OPTIONS}
                style={{ width: 120 }}
              />
              <Input
                placeholder="搜索邮箱 / 手机 / 设备 / 用户 / IP"
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
                onPressEnter={() => applyFilter()}
                allowClear
                onClear={() => applyFilter({ keyword: "" })}
                style={{ width: 248 }}
                prefix={<SearchOutlined className="pisa-text-tertiary" />}
              />
              <Button type="primary" onClick={() => applyFilter()}>
                查询
              </Button>
              {hasCustomFilter ? <Button onClick={handleReset}>重置</Button> : null}
            </div>

            <div className="pisa-toolbar-extra">
              <span className="text-xs pisa-text-tertiary">共 {total} 条记录</span>
            </div>
          </div>

          {context.contextHolder}{context.menu}
          <Table<VerificationCodeRecord>
            onRow={context.onRow}
            rowKey="id"
            columns={columns}
            dataSource={items}
            loading={loading}
            bordered
            size="middle"
            scroll={{ x: 1120 }}
            pagination={{
              current: Math.floor(offset / limit) + 1,
              pageSize: limit,
              total,
              showSizeChanger: true,
              pageSizeOptions: ["10", "20", "50", "100"],
              showTotal: (totalCount) => `共 ${totalCount} 条记录`,
              onChange: (page, pageSize) => {
                setOffset((page - 1) * pageSize);
                setLimit(pageSize);
              },
            }}
          />
        </div>
      </section>
    </div>
  );
}
