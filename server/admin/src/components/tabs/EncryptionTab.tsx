import { useMemo, useState } from "react";
import {
  Alert,
  Button,
  Card,
  Input,
  Popconfirm,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  PlusOutlined,
  ReloadOutlined,
  SafetyCertificateOutlined,
  SaveOutlined,
} from "@ant-design/icons";
import { DEFAULT_PLAINTEXT_PATHS } from "../../types/config";

const { Text } = Typography;

type Props = {
  paths: string[];
  themeColor: string;
  saving: boolean;
  dirty: boolean;
  onChange: (paths: string[]) => void;
  onSave: () => void;
  onResetToDefault: () => void;
  onReloadFromServer: () => void;
};

const PATH_REGEX = /^\/[A-Za-z0-9._\-/*]*$/;

function validatePath(input: string): string | null {
  const t = input.trim();
  if (!t) return "路径不能为空";
  if (t.length > 256) return "路径过长";
  if (!t.startsWith("/")) return "路径必须以 / 开头";
  if (!PATH_REGEX.test(t)) return "仅允许字母数字 . _ - / *";
  const starIdx = t.indexOf("*");
  if (starIdx !== -1 && starIdx !== t.length - 1) return "* 只能出现在末尾";
  return null;
}

export default function EncryptionTab({
  paths,
  themeColor: _,
  saving,
  dirty,
  onChange,
  onSave,
  onResetToDefault,
  onReloadFromServer,
}: Props) {
  const [draft, setDraft] = useState("");
  const [error, setError] = useState<string | null>(null);

  const stats = useMemo(() => {
    let exact = 0;
    let wildcard = 0;
    for (const p of paths) {
      if (p.endsWith("*")) wildcard += 1;
      else exact += 1;
    }
    return { exact, wildcard, total: paths.length };
  }, [paths]);

  const handleAdd = () => {
    const t = draft.trim();
    const err = validatePath(t);
    if (err) {
      setError(err);
      return;
    }
    if (paths.includes(t)) {
      setError("该路径已在白名单中");
      return;
    }
    onChange([...paths, t]);
    setDraft("");
    setError(null);
  };

  const handleRemove = (idx: number) => {
    const next = paths.filter((_, i) => i !== idx);
    onChange(next);
  };

  const pathTableData = useMemo(() => {
    return paths.map((path, index) => ({
      key: path,
      index: index + 1,
      path,
      isWildcard: path.endsWith("*"),
    }));
  }, [paths]);

  const columns: ColumnsType<{ key: string; index: number; path: string; isWildcard: boolean }> = [
    {
      title: "序号",
      dataIndex: "index",
      key: "index",
      width: 70,
      align: "center",
      render: (num: number) => (
        <span className="font-mono text-xs text-slate-400">{String(num).padStart(2, "0")}</span>
      ),
    },
    {
      title: "匹配类型",
      dataIndex: "isWildcard",
      key: "isWildcard",
      width: 100,
      align: "center",
      render: (isWildcard: boolean) => (
        <Tag color={isWildcard ? "cyan" : "default"}>
          {isWildcard ? "通配前缀" : "精确匹配"}
        </Tag>
      ),
    },
    {
      title: "明文白名单接口路径",
      dataIndex: "path",
      key: "path",
      render: (p: string) => (
        <Text copyable={{ text: p }} className="font-mono text-xs text-slate-800">
          {p}
        </Text>
      ),
    },
    {
      title: "操作",
      key: "actions",
      width: 60,
      align: "center",
      render: (_, record) => (
        <Tooltip title="从白名单移除">
          <Popconfirm
            title={`移除 "${record.path}"？`}
            onConfirm={() => handleRemove(record.index - 1)}
            okText="确认移除"
            cancelText="取消"
            okButtonProps={{ danger: true }}
          >
            <Button type="link" danger size="small" icon={<DeleteOutlined />} />
          </Popconfirm>
        </Tooltip>
      ),
    },
  ];

  return (
    <div className="space-y-4 animate-fade-in-up">
      {/* Whitelist Management Card */}
      <Card
        bordered={false}
        className="shadow-sm rounded-2xl"
        title={
          <div className="flex items-center gap-2">
            <SafetyCertificateOutlined className="text-amber-500 text-lg" />
            <span className="text-lg font-bold text-slate-800">端到端加密 · 明文白名单</span>
            <Tag color="blue">{stats.total} 条配置</Tag>
            <Tag color="cyan">{stats.wildcard} 条通配</Tag>
            <Tag color="default">{stats.exact} 条精确</Tag>
          </div>
        }
        extra={
          <Space>
            {dirty ? (
              <Tag color="warning" className="!mr-0">
                有未保存修改
              </Tag>
            ) : (
              <Tag color="success" className="!mr-0">
                已同步服务端
              </Tag>
            )}
            <Button
              icon={<ReloadOutlined />}
              onClick={onReloadFromServer}
            >
              拉取服务端最新
            </Button>
            <Popconfirm
              title="确认要重置为默认推荐白名单吗？"
              description="仅覆盖当前草稿，点击保存后生效。"
              onConfirm={onResetToDefault}
              okText="确认重置"
              cancelText="取消"
            >
              <Button>
                重置为默认 ({DEFAULT_PLAINTEXT_PATHS.length}条)
              </Button>
            </Popconfirm>
            <Button
              type="primary"
              icon={<SaveOutlined />}
              disabled={!dirty}
              loading={saving}
              onClick={onSave}
            >
              保存白名单
            </Button>
          </Space>
        }
      >
        <p className="text-xs text-slate-500 mb-4 leading-relaxed">
          白名单内的接口路径不要求 <code className="px-1 py-0.5 bg-slate-100 rounded text-[11px] font-mono text-slate-700">x-pm-random</code> 头，响应也不会被加密；
          非白名单接口若缺少加密头会直接拒绝返回 401。通配符 <code className="px-1 py-0.5 bg-slate-100 rounded text-[11px] font-mono text-slate-700">/*</code> 仅允许出现在末尾。
        </p>

        <div className="mb-4 flex gap-3">
          <Input
            placeholder="例如 /api/health 或 /api/admin/*"
            value={draft}
            onChange={(e) => {
              setDraft(e.target.value);
              if (error) setError(null);
            }}
            onPressEnter={handleAdd}
            className="font-mono text-xs flex-1 max-w-lg"
          />
          <Button type="primary" icon={<PlusOutlined />} onClick={handleAdd}>
            添加路径
          </Button>
        </div>

        {error && (
          <Alert type="error" showIcon message={error} className="mb-4 text-xs py-1.5" />
        )}

        <Table
          rowKey="key"
          columns={columns}
          dataSource={pathTableData}
          size="middle"
          scroll={{ x: 700 }}
          bordered
          pagination={false}
        />
      </Card>

    </div>
  );
}
