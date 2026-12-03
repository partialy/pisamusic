import { useMemo, useState, type ReactNode } from "react";
import {
  Button,
  Alert,
  Dropdown,
  Input,
  Modal,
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
  DeleteOutlined,
  DownOutlined,
  EditOutlined,
  EyeOutlined,
  PlusOutlined,
  SearchOutlined,
  ReloadOutlined,
} from "@ant-design/icons";
import { MODAL_WIDTH } from "../../constants/theme";
import {
  DYNAMIC_CONFIG_PRESETS,
  DYNAMIC_CONFIG_TYPE_META,
  DYNAMIC_CONFIG_TYPE_OPTIONS,
  type DynamicConfigPreset,
} from "../../constants/dynamicConfig";
import { ModalTitle } from "../ui/ModalTitle";
import type { DynamicConfigItem, DynamicConfigType } from "../../types/config";

const { Text } = Typography;

type Props = {
  items: DynamicConfigItem[];
  loading: boolean;
  ready: boolean;
  busy: boolean;
  error?: string;
  refresh: () => void;
  links: ReactNode;
  onCreate: (preset?: DynamicConfigPreset) => void;
  onEdit: (item: DynamicConfigItem) => void;
  onDelete: (item: DynamicConfigItem) => Promise<void>;
};

function typeTag(type: DynamicConfigType) {
  const { color, label } = DYNAMIC_CONFIG_TYPE_META[type] ?? DYNAMIC_CONFIG_TYPE_META.string;
  return <Tag color={color}>{label}</Tag>;
}

export default function DynamicConfigTab({
  items,
  loading,
  ready,
  busy,
  error,
  refresh,
  links,
  onCreate,
  onEdit,
  onDelete,
}: Props) {
  const [query, setQuery] = useState("");
  const [typeFilter, setTypeFilter] = useState<string>("all");
  const [previewHtmlItem, setPreviewHtmlItem] = useState<DynamicConfigItem | null>(null);
  const savedIds = new Set(items.map((item) => item.id.toLowerCase()));
  const availablePresets = DYNAMIC_CONFIG_PRESETS.filter((preset) => !savedIds.has(preset.id));

  const filteredItems = useMemo(() => {
    const keyword = query.trim().toLowerCase();
    return items.filter((item) => {
      const matchKeyword = !keyword || item.id.toLowerCase().includes(keyword) || (item.content || "").toLowerCase().includes(keyword);
      const matchType = typeFilter === "all" || item.type === typeFilter;
      return matchKeyword && matchType;
    });
  }, [items, query, typeFilter]);

  const columns: ColumnsType<DynamicConfigItem> = [
    {
      title: "配置 ID",
      dataIndex: "id",
      key: "id",
      width: 220,
      render: (id: string) => (
        <Tooltip title={`公开读取接口: /api/config/get?id=${id}`}>
          <Text copyable={{ text: id }} strong className="pisa-mono text-xs">
            {id}
          </Text>
        </Tooltip>
      ),
    },
    {
      title: "配置类型",
      dataIndex: "type",
      key: "type",
      width: 120,
      align: "center",
      render: (type: DynamicConfigType) => typeTag(type),
    },
    {
      title: "配置内容",
      dataIndex: "content",
      key: "content",
      render: (content: string, record) => (
        <Tooltip title={content}>
          <div className="pisa-mono pisa-text-secondary text-xs truncate max-w-[500px]">
            {record.type === "url" ? (
              <a href={content} target="_blank" rel="noreferrer" className="text-blue-600 hover:underline">
                {content}
              </a>
            ) : (
              content || <span className="text-slate-400">(空内容)</span>
            )}
          </div>
        </Tooltip>
      ),
    },
    {
      title: "操作",
      key: "actions",
      fixed: "right",
      width: 120,
      render: (_, record) => (
        <Space size={4}>
          {record.type === "html" && (
            <Tooltip title="预览 HTML 内容">
              <Button
                type="link"
                size="small"
                aria-label="预览 HTML"
                icon={<EyeOutlined />}
                onClick={() => setPreviewHtmlItem(record)}
              />
            </Tooltip>
          )}

          <Tooltip title="编辑配置">
            <Button
              type="link"
              size="small"
              aria-label="编辑配置"
              disabled={busy}
              icon={<EditOutlined />}
              onClick={() => onEdit(record)}
            />
          </Tooltip>

          <Tooltip title="删除配置">
            <Popconfirm
              title={`确认删除配置 "${record.id}"？`}
              description="删除后，客户端请求此 ID 将不再返回该配置内容。"
              onConfirm={() => onDelete(record)}
              okText="确认删除"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button type="link" danger size="small" disabled={busy} aria-label="删除配置" icon={<DeleteOutlined />} />
            </Popconfirm>
          </Tooltip>
        </Space>
      ),
    },
  ];

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">动态配置</h1>
          <p className="pisa-page-desc">
            管理客户端通过 <code>GET /api/config/get</code> 读取的键值配置。
          </p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} disabled={busy && !loading} loading={loading} onClick={refresh}>
            {error && !ready ? "重试" : "刷新"}
          </Button>
          <Dropdown
            disabled={!ready || busy}
            trigger={["click"]}
            menu={{
              items: availablePresets.length
                ? availablePresets.map(({ id, name }) => ({ key: id, label: `${name}（${id}）` }))
                : [{ key: "empty", label: "暂无未配置的预设", disabled: true }],
              onClick: ({ key }) => {
                const preset = availablePresets.find((item) => item.id === key);
                if (preset) onCreate(preset);
              },
            }}
          >
            <Button disabled={!ready || busy}>快速添加 <DownOutlined /></Button>
          </Dropdown>
          <Button type="primary" icon={<PlusOutlined />} disabled={!ready || busy} onClick={() => onCreate()}>
            新增配置
          </Button>
        </div>
      </header>
      {error && <Alert type="error" showIcon message={error} />}
      <section className="pisa-panel" id="admin-config-dynamic-entries">
        <div className="pisa-panel-head">
          <h2 className="pisa-panel-title">配置列表</h2>
          {links}
        </div>
        <div className="pisa-panel-body space-y-4">
          <div className="flex flex-wrap items-center gap-3">
            <Input
              placeholder="搜索配置 ID 或内容..."
              prefix={<SearchOutlined className="text-slate-400" />}
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              allowClear
              className="w-full sm:w-72"
            />

            <Select
              value={typeFilter}
              onChange={(val) => setTypeFilter(val)}
              className="w-56"
              options={[
                { label: "全部类型", value: "all" },
                ...DYNAMIC_CONFIG_TYPE_OPTIONS,
              ]}
            />

            <Button onClick={() => { setQuery(""); setTypeFilter("all"); }}>
              重置
            </Button>
          </div>

          <Table<DynamicConfigItem>
            rowKey="id"
            columns={columns}
            dataSource={filteredItems}
            loading={loading || (!ready && !error)}
            size="middle"
            scroll={{ x: 900 }}
            bordered
            pagination={{
              pageSize: 15,
              showTotal: (t) => `共 ${t} 项配置`,
              showQuickJumper: true,
            }}
          />
        </div>
      </section>

      {/* HTML Preview Modal */}
      {previewHtmlItem && (
        <Modal
          open
          centered
          title={
            <ModalTitle
              icon={<EyeOutlined className="text-blue-500" />}
              title="HTML 实时预览"
              extra={<Tag color="orange" className="!mr-0">{previewHtmlItem.id}</Tag>}
            />
          }
          width={MODAL_WIDTH.lg}
          onCancel={() => setPreviewHtmlItem(null)}
          footer={[
            <Button key="close" type="primary" onClick={() => setPreviewHtmlItem(null)}>
              关闭预览
            </Button>,
          ]}
          destroyOnClose
        >
          <div className="max-h-[60vh] overflow-y-auto rounded-xl border border-slate-200 bg-white p-4 text-xs text-slate-700 shadow-2xs leading-relaxed">
            <div
              dangerouslySetInnerHTML={{
                __html: previewHtmlItem.content || '<span class="text-slate-400">暂无内容</span>',
              }}
            />
          </div>
        </Modal>
      )}
    </div>
  );
}
