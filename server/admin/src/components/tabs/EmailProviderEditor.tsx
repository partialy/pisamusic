import { useState } from "react";
import {
  Button,
  Input,
  Popconfirm,
  Select,
  Table,
  Tag,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  DeleteOutlined,
  PlusOutlined,
} from "@ant-design/icons";
import type { EmailConfig, EmailProviderConfig } from "../../types/config";

const { Text } = Typography;

type Props = {
  email: EmailConfig;
  onChange: (next: EmailConfig) => void;
};

const PROVIDER_CODE_REGEX = /^[a-z][a-z0-9_-]*$/;
const MAX_PROVIDERS = 20;

export function EmailProviderEditor({ email, onChange }: Props) {
  const [draftCode, setDraftCode] = useState("");
  const [draftName, setDraftName] = useState("");

  const updateProvider = (index: number, patch: Partial<EmailProviderConfig>) => {
    const providers = email.providers.map((item, i) => (i === index ? { ...item, ...patch } : item));
    const provider = providers.some((item) => item.code === email.provider) ? email.provider : providers[0]?.code ?? "";
    onChange({ ...email, provider, providers });
  };

  const addProvider = () => {
    const code = draftCode.trim();
    const name = draftName.trim();
    if (!PROVIDER_CODE_REGEX.test(code)) {
      void message.warning("服务商代码必须以小写字母开头，只能包含小写字母、数字、下划线和连字符");
      return;
    }
    if (!name) {
      void message.warning("服务商显示名称不能为空");
      return;
    }
    if (email.providers.some((item) => item.code === code)) {
      void message.warning("服务商代码已存在");
      return;
    }
    onChange({ ...email, providers: [...email.providers, { code, name }] });
    setDraftCode("");
    setDraftName("");
  };

  const removeProvider = (code: string) => {
    if (code === email.provider) return;
    const providers = email.providers.filter((item) => item.code !== code);
    onChange({ ...email, providers });
  };

  const columns: ColumnsType<EmailProviderConfig & { index: number }> = [
    {
      title: "服务商代码",
      dataIndex: "code",
      key: "code",
      width: 150,
      render: (code: string) => (
        <div className="flex items-center gap-2">
          <Text strong className="font-mono text-xs text-slate-800">
            {code}
          </Text>
          {code === email.provider && <Tag color="success">当前默认</Tag>}
        </div>
      ),
    },
    {
      title: "显示名称",
      dataIndex: "name",
      key: "name",
      render: (name: string, record) => (
        <Input
          size="small"
          value={name}
          maxLength={100}
          aria-label={`服务商 ${record.code} 的显示名称`}
          onChange={(e) => updateProvider(record.index, { name: e.target.value })}
          placeholder="显示名称"
        />
      ),
    },
    {
      title: "操作",
      key: "actions",
      width: 60,
      align: "center",
      render: (_, record) => {
        const isSelected = record.code === email.provider;
        return (
          <Tooltip title={isSelected ? "当前默认服务商不可删除" : "删除服务商"}>
            <Popconfirm
              title={`确认删除服务商 "${record.name}"？`}
              disabled={isSelected}
              onConfirm={() => removeProvider(record.code)}
              okText="确认删除"
              cancelText="取消"
              okButtonProps={{ danger: true }}
            >
              <Button
                type="link"
                danger
                size="small"
                disabled={isSelected}
                icon={<DeleteOutlined />}
                aria-label={`删除 ${record.name}`}
              />
            </Popconfirm>
          </Tooltip>
        );
      },
    },
  ];

  const dataSource = email.providers.map((item, index) => ({
    ...item,
    index,
  }));

  return (
    <div className="space-y-4">
      <div className="max-w-sm space-y-2">
        <label htmlFor="email-default-provider" className="font-medium pisa-text-primary">
          当前默认邮件服务商
        </label>
        <Select
          id="email-default-provider"
          value={email.provider}
          onChange={(val) => onChange({ ...email, provider: val })}
          className="w-full"
          options={email.providers.map((item) => ({
            label: `${item.name} (${item.code})`,
            value: item.code,
          }))}
        />
      </div>

      <div>
        <div className="flex items-center justify-between mb-2">
          <span className="font-medium pisa-text-primary">
            服务商列表管理
          </span>
        </div>

        <Table
          rowKey="code"
          columns={columns}
          dataSource={dataSource}
          size="small"
          pagination={false}
          bordered
          scroll={{ x: 460 }}
          className="mb-3"
        />

        <div className="flex flex-wrap gap-2">
          <Input
            value={draftCode}
            onChange={(e) => setDraftCode(e.target.value.trim())}
            placeholder="服务商代码"
            aria-label="新增服务商代码"
            maxLength={64}
            className="pisa-mono w-36"
          />
          <Input
            value={draftName}
            onChange={(e) => setDraftName(e.target.value)}
            placeholder="显示名称"
            aria-label="新增服务商显示名称"
            maxLength={100}
            className="min-w-[140px] flex-1"
          />
          <Button
            icon={<PlusOutlined />}
            disabled={email.providers.length >= MAX_PROVIDERS}
            onClick={addProvider}
          >
            添加
          </Button>
        </div>
      </div>
    </div>
  );
}
