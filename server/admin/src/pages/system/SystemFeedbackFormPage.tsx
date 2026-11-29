import { useCallback, useEffect, useMemo, useState } from "react";
import { Button, Empty, Input, InputNumber, Tooltip, Typography, message } from "antd";
import { DeleteOutlined, FormOutlined, PlusOutlined, ReloadOutlined } from "@ant-design/icons";
import { fetchFeedbackFormConfig, saveFeedbackFormConfig } from "../../api/client";
import SystemSectionCard from "../../components/system/SystemSectionCard";
import { DEFAULT_FEEDBACK_TYPE_OPTIONS, formatFileSize } from "../../utils/feedback";
import type { FeedbackFormConfig, FeedbackFormTypeOption } from "../../types/config";

const { Text } = Typography;

const DEFAULT_CONFIG: FeedbackFormConfig = {
  types: DEFAULT_FEEDBACK_TYPE_OPTIONS,
  maxDescriptionLength: 500,
  maxImageBytes: 5 * 1024 * 1024,
  maxImages: 3,
};

const TYPE_VALUE_RE = /^[a-z][a-z0-9_-]{0,31}$/;
const MAX_TYPES = 12;
const LIMITS = {
  description: { min: 1, max: 2000 },
  imageBytes: { min: 1024 * 1024, max: 20 * 1024 * 1024 },
  images: { min: 1, max: 10 },
};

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
  if (!Number.isInteger(config.maxDescriptionLength)) return "描述字数上限必须是整数";
  if (!Number.isInteger(config.maxImageBytes)) return "单张图片大小上限必须是整数";
  if (!Number.isInteger(config.maxImages)) return "图片数量上限必须是整数";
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
  const [messageApi, contextHolder] = message.useMessage();
  const [config, setConfig] = useState<FeedbackFormConfig>(DEFAULT_CONFIG);
  const [serverConfig, setServerConfig] = useState<FeedbackFormConfig>(DEFAULT_CONFIG);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const remote = await fetchFeedbackFormConfig();
      setConfig(remote);
      setServerConfig(remote);
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "读取反馈表单配置失败");
    } finally {
      setLoading(false);
    }
  }, [messageApi]);

  useEffect(() => {
    void load();
  }, [load]);

  const dirty = useMemo(() => JSON.stringify(config) !== JSON.stringify(serverConfig), [config, serverConfig]);

  const updateType = (index: number, patch: Partial<FeedbackFormTypeOption>) => {
    setConfig((prev) => ({
      ...prev,
      types: prev.types.map((item, i) => (i === index ? { ...item, ...patch } : item)),
    }));
  };

  const removeType = (index: number) => {
    setConfig((prev) => ({ ...prev, types: prev.types.filter((_, i) => i !== index) }));
  };

  const addType = () => {
    setConfig((prev) => ({
      ...prev,
      types: [...prev.types, { value: "", label: "", hint: "" }],
    }));
  };

  const handleSave = async () => {
    const normalized = normalizeForSubmit(config);
    const invalid = validate(normalized);
    if (invalid) {
      void messageApi.error(invalid);
      return;
    }
    setSaving(true);
    try {
      const saved = await saveFeedbackFormConfig(normalized);
      setConfig(saved);
      setServerConfig(saved);
      void messageApi.success("反馈表单配置已保存，客户端下次进入表单即生效");
    } catch (e) {
      void messageApi.error(e instanceof Error ? e.message : "保存反馈表单配置失败");
    } finally {
      setSaving(false);
    }
  };

  return (
    <>
      {contextHolder}
      <SystemSectionCard
        title={
          <div className="flex items-center gap-2">
            <FormOutlined className="text-blue-500 text-lg" />
            <span className="text-lg font-bold text-slate-800">反馈表单配置</span>
          </div>
        }
        dirty={dirty}
        saving={saving}
        saveText="保存反馈表单"
        onSave={() => void handleSave()}
      >
        <div className="space-y-8">
          <div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
            <p className="m-0 flex-1 min-w-[240px] text-xs leading-6 text-slate-500">
              类型列表、描述字数与图片限制会同时下发给 Android / PC 客户端；移除某个类型不影响历史记录，后台与客户端对未知类型回落显示原始标识。
            </p>
            <Button
              type="text"
              size="small"
              icon={<ReloadOutlined />}
              loading={loading}
              onClick={() => void load()}
            >
              重新读取
            </Button>
          </div>

          <section>
            <div className="mb-3 flex items-center justify-between gap-3">
              <div>
                <span className="text-sm font-bold text-slate-800">反馈类型</span>
                <Text type="secondary" className="ml-2 text-xs">
                  {config.types.length} / {MAX_TYPES}
                </Text>
              </div>
              <Button
                icon={<PlusOutlined />}
                disabled={config.types.length >= MAX_TYPES}
                onClick={addType}
              >
                新增类型
              </Button>
            </div>

            {config.types.length === 0 ? (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="至少保留一个反馈类型" />
            ) : (
              <div className="space-y-3">
                <div className="hidden grid-cols-12 gap-3 text-xs font-semibold text-slate-500 sm:grid">
                  <span className="col-span-3">标识（value）</span>
                  <span className="col-span-3">展示文案</span>
                  <span className="col-span-5">类型专属提示（可空）</span>
                  <span className="col-span-1 text-center">操作</span>
                </div>
                {config.types.map((item, index) => (
                  <div key={index} className="grid grid-cols-1 items-center gap-3 sm:grid-cols-12">
                    <Input
                      value={item.value}
                      onChange={(e) => updateType(index, { value: e.target.value })}
                      placeholder="bug"
                      size="large"
                      className="col-span-3 font-mono"
                      maxLength={32}
                    />
                    <Input
                      value={item.label}
                      onChange={(e) => updateType(index, { label: e.target.value })}
                      placeholder="功能异常"
                      size="large"
                      className="col-span-3"
                      maxLength={20}
                    />
                    <Input
                      value={item.hint}
                      onChange={(e) => updateType(index, { hint: e.target.value })}
                      placeholder="选中后展示在类型下方的说明"
                      size="large"
                      className="col-span-5"
                      maxLength={100}
                    />
                    <div className="col-span-1 flex items-center justify-center">
                      <Tooltip title="删除该类型">
                        <Button
                          type="text"
                          danger
                          icon={<DeleteOutlined />}
                          onClick={() => removeType(index)}
                        />
                      </Tooltip>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </section>

          <section>
            <div className="mb-3">
              <span className="text-sm font-bold text-slate-800">提交限制</span>
            </div>
            <div className="grid grid-cols-1 gap-5 sm:grid-cols-3">
              <div>
                <label className="mb-1.5 block text-xs font-semibold text-slate-700">描述字数上限</label>
                <InputNumber
                  min={LIMITS.description.min}
                  max={LIMITS.description.max}
                  precision={0}
                  size="large"
                  value={config.maxDescriptionLength}
                  onChange={(val) =>
                    setConfig((prev) => ({ ...prev, maxDescriptionLength: Number(val) || LIMITS.description.min }))
                  }
                  className="w-full font-mono"
                />
                <span className="mt-1.5 block text-[11px] text-slate-400">1-2000 字，默认 500 字</span>
              </div>
              <div>
                <label className="mb-1.5 block text-xs font-semibold text-slate-700">单张图片大小上限</label>
                <InputNumber
                  min={LIMITS.imageBytes.min}
                  max={LIMITS.imageBytes.max}
                  step={1024 * 1024}
                  precision={0}
                  size="large"
                  value={config.maxImageBytes}
                  onChange={(val) =>
                    setConfig((prev) => ({ ...prev, maxImageBytes: Number(val) || LIMITS.imageBytes.min }))
                  }
                  className="w-full font-mono"
                />
                <span className="mt-1.5 block text-[11px] text-slate-400">
                  当前 {formatFileSize(config.maxImageBytes)}，范围 1MB-20MB
                </span>
              </div>
              <div>
                <label className="mb-1.5 block text-xs font-semibold text-slate-700">图片数量上限</label>
                <InputNumber
                  min={LIMITS.images.min}
                  max={LIMITS.images.max}
                  precision={0}
                  size="large"
                  value={config.maxImages}
                  onChange={(val) =>
                    setConfig((prev) => ({ ...prev, maxImages: Number(val) || LIMITS.images.min }))
                  }
                  className="w-full font-mono"
                />
                <span className="mt-1.5 block text-[11px] text-slate-400">1-10 张，默认 3 张</span>
              </div>
            </div>
          </section>

          <p className="m-0 text-[11px] leading-5 text-slate-400">
            管理端回复图片限制固定为 9 张、单张 10MB，存储于 public-image 空间，不受此处配置影响。
          </p>
        </div>
      </SystemSectionCard>
    </>
  );
}
