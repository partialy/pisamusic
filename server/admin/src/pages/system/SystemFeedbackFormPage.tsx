import { Button, Empty, Input, InputNumber, Tooltip, message } from "antd";
import { DeleteOutlined, PlusOutlined } from "@ant-design/icons";
import { fetchFeedbackFormConfig, saveFeedbackFormConfig } from "../../api/client";
import SystemSettingsPage, { SystemConfigPanel } from "../../components/system/SystemSettingsPage";
import { useSystemSettingsEditor } from "../../hooks/useSystemSettingsEditor";
import { formatFileSize } from "../../utils/feedback";
import type { FeedbackFormConfig, FeedbackFormTypeOption } from "../../types/config";

const TYPE_VALUE_RE = /^[a-z][a-z0-9_-]{0,31}$/;
const MAX_TYPES = 12;
const LIMIT_FIELDS = [
  { key: "maxDescriptionLength", label: "描述字数上限", unit: "字", step: 1, min: 1, max: 2000 },
  { key: "maxImageBytes", label: "单张图片大小上限", unit: "字节", step: 1024 * 1024, min: 1024 * 1024, max: 20 * 1024 * 1024 },
  { key: "maxImages", label: "图片数量上限", unit: "张", step: 1, min: 1, max: 10 },
] as const;

function validate(config: FeedbackFormConfig): string | null {
  if (config.types.length === 0 || config.types.length > MAX_TYPES) {
    return `反馈类型需为 1-${MAX_TYPES} 项`;
  }
  const seen = new Set<string>();
  for (const [index, item] of config.types.entries()) {
    const row = `第 ${index + 1} 个类型`;
    const value = item.value.trim();
    const label = item.label.trim();
    if (!TYPE_VALUE_RE.test(value)) return `${row}的标识只能用小写字母开头的小写字母、数字、- 或 _`;
    if (seen.has(value)) return `${row}的标识「${value}」重复`;
    if (label.length === 0 || label.length > 20) return `${row}的展示文案需为 1-20 字`;
    if (item.hint.trim().length > 100) return `${row}的提示不能超过 100 字`;
    seen.add(value);
  }
  for (const { key, label, min, max } of LIMIT_FIELDS) {
    const value = config[key];
    if (!Number.isInteger(value) || value < min || value > max) return `${label}必须在 ${min.toLocaleString()} 至 ${max.toLocaleString()} 之间`;
  }
  return null;
}

function normalizeForSubmit(config: FeedbackFormConfig): FeedbackFormConfig {
  return {
    ...config,
    types: config.types.map((item) => ({
      value: item.value.trim(),
      label: item.label.trim(),
      hint: item.hint.trim(),
    })),
  };
}

export default function SystemFeedbackFormPage() {
  const editor = useSystemSettingsEditor("systemFeedbackForm", "反馈表单配置", fetchFeedbackFormConfig, saveFeedbackFormConfig);

  function updateType(index: number, patch: Partial<FeedbackFormTypeOption>) {
    editor.change((previous) => ({
      ...previous,
      types: previous.types.map((item, itemIndex) => itemIndex === index ? { ...item, ...patch } : item),
    }));
  }

  function handleSave() {
    if (!editor.draft) return;
    const config = normalizeForSubmit(editor.draft);
    const invalid = validate(config);
    if (invalid) {
      void message.error(invalid);
      return;
    }
    void editor.save(config);
  }

  return (
    <SystemSettingsPage embedded title="反馈表单配置" description="设置 Android 与 PC 提交反馈时的类型、说明和附件限制。"
      editor={editor} onSave={handleSave}>
      {(config) => (
        <>
          <SystemConfigPanel title="反馈类型" section="feedback-types">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <p className="text-xs pisa-text-secondary">已配置 {config.types.length} / {MAX_TYPES} 项。移除类型后，历史记录继续显示原标识。</p>
              <Button icon={<PlusOutlined />} disabled={config.types.length >= MAX_TYPES}
                onClick={() => editor.change((previous) => ({
                  ...previous, types: [...previous.types, { value: "", label: "", hint: "" }],
                }))}>
                新增类型
              </Button>
            </div>
            {config.types.length === 0 ? (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="至少保留一个反馈类型" />
            ) : (
              <div className="space-y-3">
                <div className="hidden grid-cols-12 gap-3 text-xs pisa-text-secondary sm:grid">
                  <span className="col-span-3">类型标识</span>
                  <span className="col-span-3">展示文案</span>
                  <span className="col-span-5">类型专属提示（可空）</span>
                  <span className="text-center">操作</span>
                </div>
                {config.types.map((item, index) => (
                  <div key={index} className="grid grid-cols-1 items-center gap-3 sm:grid-cols-12">
                    <Input value={item.value} onChange={(event) => updateType(index, { value: event.target.value })}
                      placeholder="类型标识，如 bug" aria-label={`第 ${index + 1} 项的类型标识`}
                      className="pisa-mono sm:col-span-3" maxLength={32} />
                    <Input value={item.label} onChange={(event) => updateType(index, { label: event.target.value })}
                      placeholder="展示文案" aria-label={`第 ${index + 1} 项的展示文案`}
                      className="sm:col-span-3" maxLength={20} />
                    <Input value={item.hint} onChange={(event) => updateType(index, { hint: event.target.value })}
                      placeholder="选中后展示在类型下方的说明" aria-label={`第 ${index + 1} 项的提示`}
                      className="sm:col-span-5" maxLength={100} />
                    <div className="flex justify-end sm:justify-center">
                      <Tooltip title="删除该类型">
                        <Button type="text" danger aria-label={`删除第 ${index + 1} 个反馈类型`} icon={<DeleteOutlined />}
                          onClick={() => editor.change((previous) => ({ ...previous, types: previous.types.filter((_, i) => i !== index) }))} />
                      </Tooltip>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </SystemConfigPanel>
          <SystemConfigPanel title="提交限制" section="feedback-limits">
            <div className="grid gap-4 sm:grid-cols-3">
              {LIMIT_FIELDS.map(({ key, label, min, max, unit, step }) => (
                <div className="space-y-2" key={key}>
                  <label htmlFor={`feedback-${key}`} className="font-medium pisa-text-primary">{label}</label>
                  <InputNumber id={`feedback-${key}`} min={min} max={max} precision={0} step={step} suffix={unit}
                    value={config[key]} onChange={(value) => editor.change((previous) => ({ ...previous, [key]: value ?? min }))}
                    className="w-full" />
                  {key === "maxImageBytes" && <p className="text-xs pisa-text-secondary">当前 {formatFileSize(config.maxImageBytes)}</p>}
                </div>
              ))}
            </div>
            <p className="text-xs pisa-text-secondary">管理员回复图片使用独立的附件限制。</p>
          </SystemConfigPanel>
        </>
      )}
    </SystemSettingsPage>
  );
}
