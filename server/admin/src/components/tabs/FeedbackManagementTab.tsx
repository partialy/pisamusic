import { useEffect, useState } from "react";
import {
  Avatar,
  Badge,
  Button,
  Card,
  Image,
  Input,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  CheckCircleOutlined,
  DeleteOutlined,
  EyeOutlined,
  PictureOutlined,
  RedoOutlined,
  ReloadOutlined,
  SearchOutlined,
} from "@ant-design/icons";
import type {
  AdminFeedbackFilter,
  AdminFeedbackListItem,
  FeedbackFormTypeOption,
  FeedbackStatus,
} from "../../types/config";
import {
  DEFAULT_FEEDBACK_TYPE_OPTIONS,
  FEEDBACK_STATUS_COLORS,
  feedbackStatusLabel,
  feedbackTypeLabel,
  feedbackTypeSelectOptions,
  formatFeedbackTime,
} from "../../utils/feedback";

const { Text } = Typography;

type Props = {
  items: AdminFeedbackListItem[];
  total: number;
  offset: number;
  limit: number;
  filter: AdminFeedbackFilter;
  loading: boolean;
  updatingId: string | null;
  deletingId?: string | null;
  themeColor: string;
  typeOptions?: FeedbackFormTypeOption[];
  onFilterChange: (filter: AdminFeedbackFilter) => void;
  onPageChange: (offset: number) => void;
  onRefresh: () => void;
  onView: (item: AdminFeedbackListItem) => void;
  onStatusChange: (item: AdminFeedbackListItem, status: FeedbackStatus) => void;
  onDelete: (item: AdminFeedbackListItem) => void;
};

export default function FeedbackManagementTab({
  items,
  total,
  offset,
  limit,
  filter,
  loading,
  updatingId,
  deletingId,
  typeOptions = DEFAULT_FEEDBACK_TYPE_OPTIONS,
  onFilterChange,
  onPageChange,
  onRefresh,
  onView,
  onStatusChange,
  onDelete,
}: Props) {
  const [localStatus, setLocalStatus] = useState<string>(filter.status ?? "");
  const [localType, setLocalType] = useState<string>(filter.type ?? "");
  const [localHasReply, setLocalHasReply] = useState<string>(
    filter.hasReply === undefined ? "" : String(filter.hasReply),
  );
  const [localKeyword, setLocalKeyword] = useState<string>(filter.keyword ?? "");

  useEffect(() => {
    setLocalStatus(filter.status ?? "");
    setLocalType(filter.type ?? "");
    setLocalHasReply(filter.hasReply === undefined ? "" : String(filter.hasReply));
    setLocalKeyword(filter.keyword ?? "");
  }, [filter]);

  const handleApplyFilter = () => {
    onFilterChange({
      status: (localStatus || undefined) as FeedbackStatus | undefined,
      type: localType || undefined,
      hasReply: localHasReply === "" ? undefined : localHasReply === "true",
      keyword: localKeyword.trim() || undefined,
    });
  };

  const handleReset = () => {
    setLocalStatus("");
    setLocalType("");
    setLocalHasReply("");
    setLocalKeyword("");
    onFilterChange({});
  };

  const columns: ColumnsType<AdminFeedbackListItem> = [
    {
      title: "附件图片",
      key: "images",
      width: 100,
      align: "center",
      render: (_, record) => {
        if (!record.firstImageUrl) {
          return (
            <Avatar shape="square" size={44} icon={<PictureOutlined />} className="bg-slate-100 text-slate-400" />
          );
        }
        return (
          <Badge count={record.imageCount > 1 ? record.imageCount : 0} size="small">
            <Image
              src={record.firstImageUrl}
              width={44}
              height={44}
              className="rounded-lg object-cover border border-slate-200"
            />
          </Badge>
        );
      },
    },
    {
      title: "反馈类型",
      dataIndex: "feedbackType",
      key: "feedbackType",
      width: 110,
      render: (type: string) => <Tag color="cyan">{feedbackTypeLabel(type, typeOptions)}</Tag>,
    },
    {
      title: "反馈内容描述",
      key: "description",
      ellipsis: true,
      render: (_, record) => (
        <div className="min-w-0">
          <Text strong ellipsis className="text-slate-800 cursor-pointer block" onClick={() => onView(record)} title={record.description}>
            {record.description}
          </Text>
          <Tooltip title={record.id}>
            <Text type="secondary" className="block text-[11px] font-mono text-slate-400">
              ID: {record.id}
            </Text>
          </Tooltip>
        </div>
      ),
    },
    {
      title: "备注",
      dataIndex: "remark",
      key: "remark",
      width: 180,
      ellipsis: true,
      render: (remark: string | null) => (
        <Text type="secondary" className="text-xs" title={remark ?? undefined}>
          {remark || "-"}
        </Text>
      ),
    },
    {
      title: "提交时间",
      dataIndex: "createdAt",
      key: "createdAt",
      width: 170,
      render: (createdAt: string) => (
        <Text type="secondary" className="text-xs">
          {formatFeedbackTime(createdAt)}
        </Text>
      ),
    },
    {
      title: "状态",
      dataIndex: "status",
      key: "status",
      width: 110,
      align: "center",
      render: (status: FeedbackStatus, record) => (
        <div className="flex flex-col items-center gap-1">
          <Tag color={FEEDBACK_STATUS_COLORS[status] ?? "default"} className="!mr-0">
            {feedbackStatusLabel(status)}
          </Tag>
          {record.hasReply && (
            <span className="text-[11px] text-slate-400">
              {record.replyRead ? "用户已读" : "用户未读"}
            </span>
          )}
        </div>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 120,
      render: (_, record) => {
        const isProcessed = record.status === "processed";
        const nextStatus: FeedbackStatus = isProcessed ? "pending" : "processed";
        // 已回复记录不允许恢复为待处理，后端同样返回 409
        const canRestore = isProcessed && !record.hasReply;
        return (
          <Space size="small">
            <Tooltip title={record.hasReply ? "查看反馈与回复" : "回复 / 查看反馈"}>
              <Button
                type="link"
                size="small"
                icon={<EyeOutlined />}
                onClick={() => onView(record)}
              />
            </Tooltip>
            <Tooltip title={isProcessed ? (canRestore ? "恢复为进行中" : "已有回复，不能恢复") : "关闭反馈"}>
              <Button
                type="link"
                size="small"
                icon={isProcessed ? <RedoOutlined /> : <CheckCircleOutlined />}
                loading={updatingId === record.id}
                disabled={isProcessed && !canRestore}
                className={isProcessed ? "!text-amber-600" : "!text-emerald-600"}
                onClick={() => onStatusChange(record, nextStatus)}
              />
            </Tooltip>
            <Tooltip title="删除反馈记录">
              <Popconfirm
                title="确认删除该条反馈记录？"
                description="删除后将永久清理该反馈、附件图片与回复图片！"
                onConfirm={() => onDelete(record)}
                okText="确定删除"
                cancelText="取消"
                okButtonProps={{ danger: true }}
              >
                <Button
                  type="link"
                  danger
                  size="small"
                  icon={<DeleteOutlined />}
                  loading={deletingId === record.id}
                />
              </Popconfirm>
            </Tooltip>
          </Space>
        );
      },
    },
  ];

  return (
    <div className="space-y-4 animate-fade-in-up">
      <Card
        bordered={false}
        className="shadow-sm rounded-2xl"
        title={
          <div>
            <span className="text-lg font-bold text-slate-800">用户反馈管理</span>
            <span className="ml-2 text-xs font-normal text-slate-500">
              共 {total} 条反馈记录
            </span>
          </div>
        }
        extra={
          <Button
            icon={<ReloadOutlined />}
            onClick={onRefresh}
            loading={loading}
          >
            刷新
          </Button>
        }
      >
        <div className="mb-4 flex flex-wrap items-center gap-3">
          <Select
            value={localStatus}
            onChange={(val) => setLocalStatus(val)}
            className="w-32"
            options={[
              { label: "全部状态", value: "" },
              { label: "进行中", value: "pending" },
              { label: "已回复", value: "replied" },
              { label: "已关闭", value: "processed" },
            ]}
          />

          <Select
            value={localType}
            onChange={(val) => setLocalType(val)}
            className="w-36"
            options={[
              { label: "全部类型", value: "" },
              ...feedbackTypeSelectOptions(typeOptions),
            ]}
          />

          <Select
            value={localHasReply}
            onChange={(val) => setLocalHasReply(val)}
            className="w-32"
            options={[
              { label: "全部回复", value: "" },
              { label: "已回复", value: "true" },
              { label: "未回复", value: "false" },
            ]}
          />

          <Input
            placeholder="搜索反馈 ID、描述、备注或历史联系方式"
            prefix={<SearchOutlined className="text-slate-400" />}
            value={localKeyword}
            onChange={(e) => setLocalKeyword(e.target.value)}
            onPressEnter={handleApplyFilter}
            allowClear
            className="w-full sm:w-72"
          />

          <Button type="primary" onClick={handleApplyFilter}>
            查询
          </Button>
          <Button onClick={handleReset}>
            重置
          </Button>
        </div>

        <Table<AdminFeedbackListItem>
          rowKey="id"
          columns={columns}
          dataSource={items}
          loading={loading}
          size="middle"
          scroll={{ x: 1100 }}
          sticky={{ offsetHeader: 0 }}
          bordered
          pagination={{
            current: Math.floor(offset / limit) + 1,
            pageSize: limit,
            total,
            showTotal: (t) => `共 ${t} 条反馈`,
            showQuickJumper: true,
            onChange: (page) => onPageChange((page - 1) * limit),
          }}
        />
      </Card>
    </div>
  );
}
