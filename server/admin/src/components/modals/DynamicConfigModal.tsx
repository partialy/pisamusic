import { useState } from "react";
import {
  Alert,
  Button,
  ConfigProvider,
  Form,
  Input,
  Modal,
  Select,
  Tag,
} from "antd";
import {
  CodeOutlined,
  EyeOutlined,
  SettingOutlined,
} from "@ant-design/icons";
import { MODAL_BODY_SCROLL_CLASS, MODAL_WIDTH } from "../../constants/theme";
import { DYNAMIC_CONFIG_TYPE_META, DYNAMIC_CONFIG_TYPE_OPTIONS } from "../../constants/dynamicConfig";
import { ModalTitle } from "../ui/ModalTitle";
import { BusinessPageLinkPicker } from "../businessPages/BusinessPageLinkPicker";
import type { DynamicConfigItem } from "../../types/config";
import DynamicConfigArrayFields, {
  serializeArrayFormValues,
  type ArrayFormValues,
} from "./DynamicConfigArrayFields";

type Props = {
  editing: DynamicConfigItem;
  isNew: boolean;
  saving: boolean;
  error?: string;
  arrayValues: ArrayFormValues;
  onArrayValuesChange: (values: ArrayFormValues) => void;
  onClose: () => void;
  onChange: (next: DynamicConfigItem) => void;
  onSave: (next: DynamicConfigItem) => void;
};

export default function DynamicConfigModal({
  editing,
  isNew,
  saving,
  error,
  arrayValues,
  onArrayValuesChange,
  onClose,
  onChange,
  onSave,
}: Props) {
  const [form] = Form.useForm<ArrayFormValues>();
  const [initialValues] = useState(() => arrayValues);
  const selectedTypeOption = DYNAMIC_CONFIG_TYPE_META[editing.type];
  const contentPlaceholder =
    editing.type === "url"
      ? "https://example.com/path"
      : editing.type === "number"
        ? "例如：123 或 3.14"
        : editing.type === "html"
          ? "<div>可插入 HTML 标签与内容</div>"
          : "请输入配置内容";

  return (
    <Modal
      open
      centered
      title={
        <ModalTitle
          icon={<SettingOutlined className="text-blue-500" />}
          title={isNew ? "新增动态配置" : "编辑动态配置"}
          extra={!isNew ? <Tag color="blue" className="!mr-0">{editing.id}</Tag> : null}
        />
      }
      width={MODAL_WIDTH.lg}
      onCancel={onClose}
      closable={!saving}
      maskClosable={false}
      keyboard={!saving}
      footer={[
        <Button key="cancel" disabled={saving} onClick={onClose}>
          取消
        </Button>,
        <Button
          key="save"
          type="primary"
          loading={saving}
          onClick={() => form.submit()}
        >
          保存配置
        </Button>,
      ]}
      destroyOnClose
    >
      <ConfigProvider componentDisabled={saving}>
        <Form<ArrayFormValues>
          form={form}
          layout="vertical"
          component={false}
          initialValues={initialValues}
          onValuesChange={(changed: ArrayFormValues) => onArrayValuesChange({ ...arrayValues, ...changed })}
          onFinish={(values) => {
            const content = editing.type === "object_array" || editing.type === "string_array"
              ? serializeArrayFormValues(editing.type, values, editing.id.trim() === "gain_method")
              : editing.content;
            onSave({ ...editing, content });
          }}
        >
          <div className={MODAL_BODY_SCROLL_CLASS}>
            {error && <Alert showIcon type="error" message={error} />}
            <Form.Item
              label="配置 ID"
              required
              extra="仅支持英文字母、数字、点号、下划线和短横线；创建后 ID 不允许修改。"
              className="!mb-0"
            >
              <Input
                id="dynamic-config-id"
                value={editing.id}
                disabled={!isNew}
                onChange={(e) => onChange({ ...editing, id: e.target.value })}
                placeholder="例如: homepage_notice 或 listen_together_max_people"
                className="font-mono text-xs"
              />
            </Form.Item>

            <div>
              <Form.Item label="配置类型" className="!mb-0">
                <Select
                  value={editing.type}
                  onChange={(val) => onChange({ ...editing, type: val })}
                  className="w-full"
                  options={DYNAMIC_CONFIG_TYPE_OPTIONS}
                />
              </Form.Item>
              {selectedTypeOption && (
                <Alert
                  type="info"
                  showIcon
                  message={selectedTypeOption.hint}
                  className="mt-2"
                />
              )}
            </div>

            {editing.id.trim() === "trusted_action_origins" && <Alert type="warning" showIcon message="安全配置：这些 HTTPS 来源将被授权调用客户端全部已注册原生动作，请仅填写完全受控的精确域名。禁止路径、通配符和凭证。删除来源即撤销动态授权。"/>}
            {editing.type === "object_array" || editing.type === "string_array" ? (
              <DynamicConfigArrayFields type={editing.type} gainMethod={editing.id.trim() === "gain_method"} />
            ) : editing.type === "html" ? (
              <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
                <Form.Item
                  label={
                    <span>
                      <CodeOutlined className="mr-1 text-slate-500" />
                      HTML 源码
                    </span>
                  }
                  className="!mb-0"
                >
                  <Input.TextArea
                    rows={12}
                    value={editing.content}
                    onChange={(e) => onChange({ ...editing, content: e.target.value })}
                    placeholder={contentPlaceholder}
                    className="font-mono text-xs"
                  />
                </Form.Item>

                <Form.Item
                  label={
                    <span>
                      <EyeOutlined className="mr-1 text-blue-500" />
                      实时渲染预览
                    </span>
                  }
                  className="!mb-0"
                >
                  <div className="h-[254px] overflow-y-auto rounded-lg border border-slate-200 bg-white p-3 text-xs text-slate-700 leading-relaxed shadow-2xs">
                    {editing.content.trim() ? (
                      <div dangerouslySetInnerHTML={{ __html: editing.content }} />
                    ) : (
                      <span className="text-slate-400">输入 HTML 后会在这里实时预览</span>
                    )}
                  </div>
                </Form.Item>
              </div>
            ) : (
              <Form.Item
                label={
                  <span className="inline-flex items-center gap-2">
                    <span>配置内容</span>
                    {editing.type === "url" && (
                      <BusinessPageLinkPicker
                        onSelect={(picked) => onChange({ ...editing, content: picked.url })}
                      />
                    )}
                  </span>
                }
                className="!mb-0"
              >
                <Input.TextArea
                  id="dynamic-config-content"
                  rows={6}
                  value={editing.content}
                  onChange={(e) => onChange({ ...editing, content: e.target.value })}
                  placeholder={contentPlaceholder}
                  className="font-mono text-xs"
                />
              </Form.Item>
            )}
          </div>
        </Form>
      </ConfigProvider>
    </Modal>
  );
}
