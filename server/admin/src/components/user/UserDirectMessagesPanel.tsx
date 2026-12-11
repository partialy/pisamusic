import RawRecordTable from "../table/RawRecordTable";
import { Button, Popconfirm, Tag, Tooltip, Typography } from "antd";
import type { ColumnsType } from "antd/es/table";
import { DeleteOutlined } from "@ant-design/icons";
import type { AdminDirectMessageItem, AdminDirectMessagePage } from "../../types/config";
import { formatTimestamp } from "../../utils/date";

const { Text } = Typography;

type Props = {
  page: AdminDirectMessagePage;
  loading: boolean;
  onPageChange: (offset: number) => void;
  onPageSizeChange?: (limit: number) => void;
  onDelete: (id: string) => void;
};

export default function UserDirectMessagesPanel({ page, loading, onPageChange, onPageSizeChange, onDelete }: Props) {
  const columns: ColumnsType<AdminDirectMessageItem> = [
    {
      title: "正文",
      dataIndex: "content",
      key: "content",
      ellipsis: true,
      render: (content: string) => (
        <Text className="whitespace-pre-wrap">{content}</Text>
      ),
    },
    {
      title: "发送人",
      dataIndex: "createdByAdmin",
      key: "createdByAdmin",
      width: 130,
      ellipsis: true,
      render: (value: string) => (
        <span className="pisa-mono pisa-text-secondary">{value || "-"}</span>
      ),
    },
    {
      title: "发送时间",
      dataIndex: "createdAt",
      key: "createdAt",
      width: 164,
      render: (timestamp: number) => (
        <span className="pisa-mono pisa-text-tertiary">{formatTimestamp(timestamp)}</span>
      ),
    },
    {
      title: "状态",
      dataIndex: "read",
      key: "read",
      width: 84,
      align: "center",
      render: (read: boolean) =>
        read ? (
          <Tag color="success" style={{ marginInlineEnd: 0 }}>已读</Tag>
        ) : (
          <Tag color="warning" style={{ marginInlineEnd: 0 }}>未读</Tag>
        ),
    },
    {
      title: "已读时间",
      dataIndex: "readAt",
      key: "readAt",
      width: 164,
      render: (timestamp: number | null) => (
        <span className="pisa-mono pisa-text-tertiary">
          {timestamp ? formatTimestamp(timestamp) : "-"}
        </span>
      ),
    },
    {
      title: "操作",
      key: "actions",
      width: 60,
      align: "center",
      render: (_value, record) => (
        <Tooltip title="删除留言">
          <Popconfirm
            title="确认删除这条留言吗？"
            description="删除后该留言将不再被客户端拉取。"
            okText="删除"
            cancelText="取消"
            okButtonProps={{ danger: true }}
            onConfirm={() => onDelete(record.id)}
          >
            <Button
              type="link"
              danger
              size="small"
              aria-label="删除留言"
              icon={<DeleteOutlined />}
            />
          </Popconfirm>
        </Tooltip>
      ),
    },
  ];

  return (
    <RawRecordTable<AdminDirectMessageItem> rawEntity="direct-message"
      rowKey="id"
      columns={columns}
      dataSource={page.list}
      loading={loading}
      size="small"
      bordered
      scroll={{ x: 860 }}
      pagination={{
        current: Math.floor(page.offset / page.limit) + 1,
        pageSize: page.limit,
        total: page.total,
        showTotal: (total) => `共 ${total} 条留言`,
        showQuickJumper: true,
        showSizeChanger: Boolean(onPageSizeChange),
        pageSizeOptions: [10,20,50,100],
        onChange: (nextPage,size) => size!==page.limit&&onPageSizeChange?onPageSizeChange(size):onPageChange((nextPage-1)*page.limit),
      }}
    />
  );
}
