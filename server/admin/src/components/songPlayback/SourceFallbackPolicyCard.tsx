import { useEffect, useState, type ReactNode } from "react";
import { Alert, Button, Form, InputNumber, Radio, Skeleton, Space, Switch, Tag } from "antd";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  HolderOutlined,
  PlusOutlined,
  SaveOutlined,
  UndoOutlined,
} from "@ant-design/icons";
import {
  musicSourceCode,
  musicSourceColor,
  musicSourceFullLabel,
} from "../../constants/musicSourceMeta";

import type { PlaybackFallbackCandidateSource } from "../../api/songPlayback";

export type FallbackCandidateSource = PlaybackFallbackCandidateSource;
export type FallbackMode = "prefer" | "failure";

export type SharedFallbackRule = {
  enabled: boolean;
  mode: FallbackMode;
  candidateSources: FallbackCandidateSource[];
  minMatchScore: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
  allowQualityDowngrade?: boolean;
};

type FallbackFormValues = {
  enabled: boolean;
  mode: FallbackMode;
  allowQualityDowngrade?: boolean;
  minMatchScorePercent: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
};

export const ALL_CANDIDATE_SOURCES: FallbackCandidateSource[] = ["kg-lite", "kw", "wy", "qq"];

function toFormValues(rule: SharedFallbackRule): FallbackFormValues {
  return {
    enabled: rule.enabled,
    mode: rule.mode,
    ...(rule.allowQualityDowngrade !== undefined
      ? { allowQualityDowngrade: rule.allowQualityDowngrade }
      : {}),
    minMatchScorePercent: Math.round(rule.minMatchScore * 10000) / 100,
    maxDurationDiffSec: rule.maxDurationDiffSec,
    searchLimit: rule.searchLimit,
    matchCacheTtlSec: rule.matchCacheTtlSec,
    negativeCacheTtlSec: rule.negativeCacheTtlSec,
  };
}

function formatDurationHint(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds < 0) return "";
  if (seconds === 0) return "0 秒（不缓存未匹配结果）";
  if (seconds < 60) return `约 ${seconds} 秒`;
  if (seconds < 3600) return `约 ${Math.round((seconds / 60) * 10) / 10} 分钟`;
  if (seconds < 86400) return `约 ${Math.round((seconds / 3600) * 10) / 10} 小时`;
  return `约 ${Math.round((seconds / 86400) * 10) / 10} 天`;
}

export type SourceFallbackPolicyCardProps = {
  title: string;
  revision?: number;
  rule?: SharedFallbackRule;
  loading?: boolean;
  saving?: boolean;
  dirty?: boolean;
  error?: string;
  infoBanner: ReactNode;
  enabledLabel: string;
  enabledExtra: string;
  originSourceExtra: string;
  priorityLabel: string;
  showQualityDowngrade?: boolean;
  qualityDowngradeExtra?: string;
  showOriginFallbackRow?: boolean;
  saveButtonText: string;
  extraHeaderActions?: ReactNode;
  onChange: (next: SharedFallbackRule) => void;
  onResetDefault: () => void;
  onSave: (next: SharedFallbackRule) => void;
  onReload: () => void;
};

export default function SourceFallbackPolicyCard({
  title,
  revision,
  rule,
  loading = false,
  saving = false,
  dirty = false,
  error,
  infoBanner,
  enabledLabel,
  enabledExtra,
  originSourceExtra,
  priorityLabel,
  showQualityDowngrade = false,
  qualityDowngradeExtra = "目标音质无可用资源时，按「下载音质映射」从高到低逐档回退。",
  showOriginFallbackRow = false,
  saveButtonText,
  extraHeaderActions,
  onChange,
  onResetDefault,
  onSave,
  onReload,
}: SourceFallbackPolicyCardProps) {
  const [form] = Form.useForm<FallbackFormValues>();
  const [draggingIndex, setDraggingIndex] = useState<number | null>(null);
  const busy = loading || saving;

  useEffect(() => {
    if (!rule) return;
    const nextValues = toFormValues(rule);
    const hasDiff = Object.entries(nextValues).some(
      ([name, value]) =>
        !Object.is(form.getFieldValue(name as keyof FallbackFormValues), value),
    );
    if (hasDiff) {
      form.setFieldsValue(nextValues);
    }
  }, [form, rule]);

  function patchRule(patch: Partial<SharedFallbackRule>) {
    if (!rule) return;
    onChange({ ...rule, ...patch });
  }

  function handleFormValuesChange(_: Partial<FallbackFormValues>, values: FallbackFormValues) {
    if (!rule) return;
    const scorePercent =
      typeof values.minMatchScorePercent === "number" && Number.isFinite(values.minMatchScorePercent)
        ? values.minMatchScorePercent
        : rule.minMatchScore * 100;
    const minMatchScore = Math.round(scorePercent * 100) / 10000;
    patchRule({
      enabled: Boolean(values.enabled),
      mode: values.mode ?? rule.mode,
      ...(showQualityDowngrade
        ? { allowQualityDowngrade: Boolean(values.allowQualityDowngrade) }
        : {}),
      minMatchScore,
      maxDurationDiffSec:
        typeof values.maxDurationDiffSec === "number" && Number.isFinite(values.maxDurationDiffSec)
          ? values.maxDurationDiffSec
          : rule.maxDurationDiffSec,
      searchLimit:
        typeof values.searchLimit === "number" && Number.isFinite(values.searchLimit)
          ? values.searchLimit
          : rule.searchLimit,
      matchCacheTtlSec:
        typeof values.matchCacheTtlSec === "number" && Number.isFinite(values.matchCacheTtlSec)
          ? values.matchCacheTtlSec
          : rule.matchCacheTtlSec,
      negativeCacheTtlSec:
        typeof values.negativeCacheTtlSec === "number" && Number.isFinite(values.negativeCacheTtlSec)
          ? values.negativeCacheTtlSec
          : rule.negativeCacheTtlSec,
    });
  }

  function moveSource(fromIndex: number, toIndex: number) {
    if (!rule) return;
    if (toIndex < 0 || toIndex >= rule.candidateSources.length || fromIndex === toIndex) return;
    const next = [...rule.candidateSources];
    const [moved] = next.splice(fromIndex, 1);
    if (!moved) return;
    next.splice(toIndex, 0, moved);
    patchRule({ candidateSources: next });
  }

  function removeSource(source: FallbackCandidateSource) {
    if (!rule) return;
    patchRule({ candidateSources: rule.candidateSources.filter((item) => item !== source) });
  }

  function restoreSource(source: FallbackCandidateSource) {
    if (!rule || rule.candidateSources.includes(source)) return;
    patchRule({ candidateSources: [...rule.candidateSources, source] });
  }

  function handleSubmit(values: FallbackFormValues) {
    if (!rule) return;
    if (values.enabled && rule.candidateSources.length === 0) return;
    onSave({
      ...rule,
      enabled: Boolean(values.enabled),
      mode: values.mode,
      ...(showQualityDowngrade
        ? { allowQualityDowngrade: Boolean(values.allowQualityDowngrade) }
        : {}),
      minMatchScore: Math.round(values.minMatchScorePercent * 100) / 10000,
      maxDurationDiffSec: Math.trunc(values.maxDurationDiffSec),
      searchLimit: Math.trunc(values.searchLimit),
      matchCacheTtlSec: Math.trunc(values.matchCacheTtlSec),
      negativeCacheTtlSec: Math.trunc(values.negativeCacheTtlSec),
    });
  }

  const missingSources = rule
    ? ALL_CANDIDATE_SOURCES.filter((item) => !rule.candidateSources.includes(item))
    : [];
  const invalidEmptyWhenEnabled = Boolean(rule?.enabled && rule.candidateSources.length === 0);

  const previewChain = rule
    ? !rule.enabled
      ? [`仅使用原源：${musicSourceFullLabel("kg")}`]
      : rule.mode === "prefer"
        ? [...rule.candidateSources.map((s) => musicSourceFullLabel(s)), musicSourceFullLabel("kg")]
        : [musicSourceFullLabel("kg"), ...rule.candidateSources.map((s) => musicSourceFullLabel(s))]
    : [];

  return (
    <section className="pisa-panel h-full">
      <div className="pisa-panel-head">
        <div className="flex items-center gap-2 flex-wrap">
          <h2 className="pisa-panel-title">{title}</h2>
          {revision !== undefined && <Tag style={{ marginInlineEnd: 0 }}>版本 v{revision}</Tag>}
          {rule && (
            <Tag color={rule.enabled ? "processing" : "default"} style={{ marginInlineEnd: 0 }}>
              {rule.enabled ? "已开启" : "已关闭"}
            </Tag>
          )}
        </div>
        <Space size={8} wrap>
          {extraHeaderActions}
          <Button icon={<UndoOutlined />} disabled={!rule || busy} onClick={onResetDefault}>
            恢复默认
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!rule || loading || !dirty || invalidEmptyWhenEnabled}
            onClick={() => form.submit()}
          >
            {saveButtonText}
          </Button>
        </Space>
      </div>

      <div className="pisa-panel-body">
        {error && (
          <Alert
            type="error"
            showIcon
            message={error}
            className="mb-3"
            action={!rule && <Button size="small" onClick={onReload}>重试</Button>}
          />
        )}
        {!rule && !error && <Skeleton active paragraph={{ rows: 6 }} />}
        {rule && (
          <>
            <Alert type="info" showIcon className="mb-4" message={infoBanner} />

            <Form
              form={form}
              layout="vertical"
              onValuesChange={handleFormValuesChange}
              onFinish={handleSubmit}
              disabled={busy}
              style={{ maxWidth: 880 }}
            >
              <div className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,10rem),1fr))] gap-4">
                <Form.Item name="enabled" label={enabledLabel} valuePropName="checked" extra={enabledExtra}>
                  <Switch checkedChildren="开启" unCheckedChildren="关闭" />
                </Form.Item>

                {showQualityDowngrade && (
                  <Form.Item
                    name="allowQualityDowngrade"
                    label="允许逐档降级"
                    valuePropName="checked"
                    extra={qualityDowngradeExtra}
                  >
                    <Switch checkedChildren="开启" unCheckedChildren="关闭" />
                  </Form.Item>
                )}

                <Form.Item label="适用原始音源" extra={originSourceExtra}>
                  <Tag color={musicSourceColor("kg")} style={{ marginInlineEnd: 0 }}>
                    {musicSourceFullLabel("kg")}
                  </Tag>
                </Form.Item>
              </div>

              <Form.Item
                name="mode"
                label="换源模式"
                rules={[{ required: true, message: "请选择换源模式" }]}
              >
                <Radio.Group
                  options={[
                    { value: "prefer", label: "优先替代音源（先试替代源，原源兜底）" },
                    { value: "failure", label: "原源失败后换源（先试原源，失败再换源）" },
                  ]}
                />
              </Form.Item>

              <Form.Item label={priorityLabel} required={rule.enabled}>
                <div className="flex flex-col gap-2">
                  {rule.candidateSources.map((source, index) => (
                    <div
                      key={source}
                      draggable={!busy}
                      onDragStart={() => setDraggingIndex(index)}
                      onDragOver={(event) => event.preventDefault()}
                      onDrop={() => {
                        if (draggingIndex !== null) moveSource(draggingIndex, index);
                        setDraggingIndex(null);
                      }}
                      onDragEnd={() => setDraggingIndex(null)}
                      className="flex items-center justify-between gap-2 px-3 py-2 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)]"
                    >
                      <div className="flex items-center gap-2 min-w-0">
                        <HolderOutlined className="pisa-text-tertiary cursor-grab shrink-0" />
                        <Tag style={{ marginInlineEnd: 0 }}>{index + 1}</Tag>
                        <Tag color={musicSourceColor(source)} style={{ marginInlineEnd: 0 }}>
                          {musicSourceCode(source)}
                        </Tag>
                        <span className="font-medium truncate">{musicSourceFullLabel(source)}</span>
                      </div>
                      <Space size={4}>
                        <Button
                          size="small"
                          icon={<ArrowUpOutlined />}
                          aria-label={`上移 ${musicSourceFullLabel(source)}`}
                          disabled={index === 0 || busy}
                          onClick={() => moveSource(index, index - 1)}
                        />
                        <Button
                          size="small"
                          icon={<ArrowDownOutlined />}
                          aria-label={`下移 ${musicSourceFullLabel(source)}`}
                          disabled={index === rule.candidateSources.length - 1 || busy}
                          onClick={() => moveSource(index, index + 1)}
                        />
                        <Button
                          size="small"
                          danger
                          icon={<DeleteOutlined />}
                          aria-label={`移除 ${musicSourceFullLabel(source)}`}
                          disabled={busy}
                          onClick={() => removeSource(source)}
                        />
                      </Space>
                    </div>
                  ))}

                  {showOriginFallbackRow && (
                    <div className="flex items-center justify-between gap-2 px-3 py-2 rounded-lg border border-dashed border-[var(--pisa-page-border-strong)] bg-[var(--pisa-page-surface)]">
                      <div className="flex items-center gap-2 min-w-0">
                        <Tag style={{ marginInlineEnd: 0 }}>{rule.candidateSources.length + 1}</Tag>
                        <Tag color={musicSourceColor("kg")} style={{ marginInlineEnd: 0 }}>
                          {musicSourceCode("kg")}
                        </Tag>
                        <span className="font-medium truncate">{musicSourceFullLabel("kg")}</span>
                      </div>
                      <Tag color="default" style={{ marginInlineEnd: 0 }}>原源兜底</Tag>
                    </div>
                  )}

                  {rule.candidateSources.length === 0 && (
                    <div className="text-sm pisa-text-secondary py-2">
                      暂无候选音源，请从下方恢复至少一个音源。
                    </div>
                  )}

                  {missingSources.length > 0 && (
                    <div className="flex items-center gap-2 flex-wrap pt-1">
                      <span className="text-xs pisa-text-secondary">可恢复音源：</span>
                      {missingSources.map((source) => (
                        <Button
                          key={source}
                          size="small"
                          icon={<PlusOutlined />}
                          disabled={busy}
                          onClick={() => restoreSource(source)}
                        >
                          {musicSourceFullLabel(source)}
                        </Button>
                      ))}
                    </div>
                  )}

                  {invalidEmptyWhenEnabled && (
                    <Alert type="error" showIcon message="启用换源时至少保留一个候选音源" />
                  )}

                  <Alert
                    type="info"
                    showIcon
                    message="实时请求顺序预览"
                    description={previewChain.join(" → ")}
                  />
                </div>
              </Form.Item>

              <div className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,10rem),1fr))] gap-4">
                <Form.Item
                  name="minMatchScorePercent"
                  label="最低匹配分数"
                  extra="范围 70%~100%，默认 85%。"
                  rules={[
                    { required: true, type: "number", min: 70, max: 100, message: "请输入 70~100 之间的数值" },
                  ]}
                >
                  <InputNumber min={70} max={100} precision={2} step={1} addonAfter="%" style={{ width: "100%" }} />
                </Form.Item>

                <Form.Item
                  name="maxDurationDiffSec"
                  label="允许时长偏差"
                  extra="范围 0~15 秒，默认 5 秒。"
                  rules={[
                    { required: true, type: "integer", min: 0, max: 15, message: "请输入 0~15 的整数" },
                  ]}
                >
                  <InputNumber min={0} max={15} precision={0} addonAfter="秒" style={{ width: "100%" }} />
                </Form.Item>

                <Form.Item
                  name="searchLimit"
                  label="单音源搜索数量"
                  extra="范围 1~20 首，默认 10 首。"
                  rules={[
                    { required: true, type: "integer", min: 1, max: 20, message: "请输入 1~20 的整数" },
                  ]}
                >
                  <InputNumber min={1} max={20} precision={0} addonAfter="首" style={{ width: "100%" }} />
                </Form.Item>

                <Form.Item
                  name="matchCacheTtlSec"
                  label="匹配缓存有效期"
                  extra={`范围 60~604800 秒，默认 7 天（${formatDurationHint(rule.matchCacheTtlSec)}）。`}
                  className="!mb-0"
                  rules={[
                    { required: true, type: "integer", min: 60, max: 604800, message: "请输入 60~604800 的整数" },
                  ]}
                >
                  <InputNumber min={60} max={604800} precision={0} addonAfter="秒" style={{ width: "100%" }} />
                </Form.Item>

                <Form.Item
                  name="negativeCacheTtlSec"
                  label="未匹配缓存有效期"
                  extra={`范围 0~3600 秒，默认 10 分钟（${formatDurationHint(rule.negativeCacheTtlSec)}）。`}
                  className="!mb-0"
                  rules={[
                    { required: true, type: "integer", min: 0, max: 3600, message: "请输入 0~3600 的整数" },
                  ]}
                >
                  <InputNumber min={0} max={3600} precision={0} addonAfter="秒" style={{ width: "100%" }} />
                </Form.Item>
              </div>
            </Form>
          </>
        )}
      </div>
    </section>
  );
}
