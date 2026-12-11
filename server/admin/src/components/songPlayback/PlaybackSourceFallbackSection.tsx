import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  Alert,
  Button,
  Form,
  InputNumber,
  Radio,
  Skeleton,
  Space,
  Switch,
  Tag,
} from "antd";
import {
  ArrowDownOutlined,
  ArrowUpOutlined,
  DeleteOutlined,
  FileSearchOutlined,
  HolderOutlined,
  PlusOutlined,
  SaveOutlined,
  UndoOutlined,
} from "@ant-design/icons";
import type {
  PlaybackFallbackCandidateSource,
  PlaybackSourceFallbackMode,
  PlaybackSourceFallbackPolicy,
  PlaybackSourceFallbackRule,
} from "../../api/songPlayback";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";

const ALL_CANDIDATE_SOURCES: PlaybackFallbackCandidateSource[] = ["kw", "wy", "qq"];

const SOURCE_LABELS: Record<PlaybackFallbackCandidateSource | "kg", string> = {
  kg: "酷狗（KG）",
  kw: "酷我（KW）",
  wy: "网易云（WY）",
  qq: "QQ 音乐（QQ）",
};

const DEFAULT_RULE: PlaybackSourceFallbackRule = {
  enabled: false,
  mode: "prefer",
  sources: ["kw", "wy", "qq"],
  minMatchScore: 0.85,
  maxDurationDiffSec: 5,
  searchLimit: 10,
  matchCacheTtlSec: 604800,
  negativeCacheTtlSec: 600,
};

type FallbackFormValues = {
  enabled: boolean;
  mode: PlaybackSourceFallbackMode;
  minMatchScorePercent: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
};

function toFormValues(rule: PlaybackSourceFallbackRule): FallbackFormValues {
  return {
    enabled: rule.enabled,
    mode: rule.mode,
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

export default function PlaybackSourceFallbackSection({
  editor,
}: {
  editor: DownloadPolicyEditor<PlaybackSourceFallbackPolicy>;
}) {
  const navigate = useNavigate();
  const [form] = Form.useForm<FallbackFormValues>();
  const [draggingIndex, setDraggingIndex] = useState<number | null>(null);
  const { loading, draft, saving, error, dirty, change, save, reload } = editor;

  const rule = draft?.rules.kg;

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

  function updateRule(patch: Partial<PlaybackSourceFallbackRule>) {
    if (!draft) return;
    change({
      ...draft,
      rules: {
        ...draft.rules,
        kg: {
          ...draft.rules.kg,
          ...patch,
        },
      },
    });
  }

  function handleFormValuesChange(_: Partial<FallbackFormValues>, values: FallbackFormValues) {
    if (!draft) return;
    const scorePercent =
      typeof values.minMatchScorePercent === "number" && Number.isFinite(values.minMatchScorePercent)
        ? values.minMatchScorePercent
        : draft.rules.kg.minMatchScore * 100;
    const minMatchScore = Math.round(scorePercent * 100) / 10000;

    updateRule({
      enabled: Boolean(values.enabled),
      mode: values.mode ?? draft.rules.kg.mode,
      minMatchScore,
      maxDurationDiffSec:
        typeof values.maxDurationDiffSec === "number" && Number.isFinite(values.maxDurationDiffSec)
          ? values.maxDurationDiffSec
          : draft.rules.kg.maxDurationDiffSec,
      searchLimit:
        typeof values.searchLimit === "number" && Number.isFinite(values.searchLimit)
          ? values.searchLimit
          : draft.rules.kg.searchLimit,
      matchCacheTtlSec:
        typeof values.matchCacheTtlSec === "number" && Number.isFinite(values.matchCacheTtlSec)
          ? values.matchCacheTtlSec
          : draft.rules.kg.matchCacheTtlSec,
      negativeCacheTtlSec:
        typeof values.negativeCacheTtlSec === "number" && Number.isFinite(values.negativeCacheTtlSec)
          ? values.negativeCacheTtlSec
          : draft.rules.kg.negativeCacheTtlSec,
    });
  }

  function moveSource(fromIndex: number, toIndex: number) {
    if (!rule) return;
    if (toIndex < 0 || toIndex >= rule.sources.length || fromIndex === toIndex) return;
    const next = [...rule.sources];
    const [moved] = next.splice(fromIndex, 1);
    if (!moved) return;
    next.splice(toIndex, 0, moved);
    updateRule({ sources: next });
  }

  function removeSource(source: PlaybackFallbackCandidateSource) {
    if (!rule) return;
    updateRule({ sources: rule.sources.filter((item) => item !== source) });
  }

  function restoreSource(source: PlaybackFallbackCandidateSource) {
    if (!rule || rule.sources.includes(source)) return;
    updateRule({ sources: [...rule.sources, source] });
  }

  function handleSubmit(values: FallbackFormValues) {
    if (!draft) return;
    const currentSources = draft.rules.kg.sources;
    if (values.enabled && currentSources.length === 0) {
      return;
    }
    const nextRule: PlaybackSourceFallbackRule = {
      enabled: Boolean(values.enabled),
      mode: values.mode,
      sources: currentSources,
      minMatchScore: Math.round(values.minMatchScorePercent * 100) / 10000,
      maxDurationDiffSec: Math.trunc(values.maxDurationDiffSec),
      searchLimit: Math.trunc(values.searchLimit),
      matchCacheTtlSec: Math.trunc(values.matchCacheTtlSec),
      negativeCacheTtlSec: Math.trunc(values.negativeCacheTtlSec),
    };
    void save({
      ...draft,
      rules: {
        ...draft.rules,
        kg: nextRule,
      },
    });
  }

  const missingSources = rule
    ? ALL_CANDIDATE_SOURCES.filter((item) => !rule.sources.includes(item))
    : [];
  const invalidEmptyWhenEnabled = Boolean(rule?.enabled && rule.sources.length === 0);

  const previewChain = rule
    ? !rule.enabled
      ? ["仅使用原源：酷狗（KG）"]
      : rule.mode === "prefer"
        ? [...rule.sources.map((s) => SOURCE_LABELS[s]), SOURCE_LABELS.kg]
        : [SOURCE_LABELS.kg, ...rule.sources.map((s) => SOURCE_LABELS[s])]
    : [];

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div className="flex items-center gap-2 flex-wrap">
          <h3 className="pisa-panel-title">播放换源策略</h3>
          {draft && <Tag style={{ marginInlineEnd: 0 }}>版本 v{draft.revision}</Tag>}
          {rule && (
            <Tag color={rule.enabled ? "processing" : "default"} style={{ marginInlineEnd: 0 }}>
              {rule.enabled ? "已开启" : "已关闭"}
            </Tag>
          )}
        </div>
        <Space size={8} wrap>
          <Button
            icon={<FileSearchOutlined />}
            onClick={() => navigate("/playback-source-traces")}
          >
            查看换源日志
          </Button>
          <Button
            icon={<UndoOutlined />}
            disabled={!draft || loading || saving}
            onClick={() => {
              if (!draft) return;
              change({
                ...draft,
                rules: {
                  ...draft.rules,
                  kg: {
                    ...DEFAULT_RULE,
                    sources: [...DEFAULT_RULE.sources],
                  },
                },
              });
            }}
          >
            恢复默认
          </Button>
          <Button
            type="primary"
            icon={<SaveOutlined />}
            loading={saving}
            disabled={!draft || loading || !dirty || invalidEmptyWhenEnabled}
            onClick={() => form.submit()}
          >
            保存换源策略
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
            action={!draft && <Button size="small" onClick={() => void reload()}>重试</Button>}
          />
        )}
        {!draft && !error && <Skeleton active paragraph={{ rows: 6 }} />}
        {draft && rule && (
          <>
            <Alert
              type="info"
              showIcon
              className="mb-4"
              message="随客户端下一次启动配置刷新生效，不会强制打断当前正在播放的歌曲。"
            />

            <Form
              form={form}
              layout="vertical"
              onValuesChange={handleFormValuesChange}
              onFinish={handleSubmit}
              disabled={!draft || loading || saving}
              style={{ maxWidth: 880 }}
            >
              <div className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,10rem),1fr))] gap-4">
                <Form.Item
                  name="enabled"
                  label="启用自动换源"
                  valuePropName="checked"
                  extra="关闭时保留已配置排序与参数，客户端仅使用原源播放。"
                >
                  <Switch checkedChildren="开启" unCheckedChildren="关闭" />
                </Form.Item>

                <Form.Item
                  label="适用原始音源"
                  extra="第一期仅对酷狗（KG）在线播放生效；一起听房间内禁用换源。"
                >
                  <Tag color="blue">{SOURCE_LABELS.kg}</Tag>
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

              <Form.Item label="候选音源优先级排序" required={rule.enabled}>
                <div className="flex flex-col gap-2">
                  {rule.sources.map((source, index) => (
                    <div
                      key={source}
                      draggable={!loading && !saving}
                      onDragStart={() => setDraggingIndex(index)}
                      onDragOver={(event) => {
                        event.preventDefault();
                      }}
                      onDrop={() => {
                        if (draggingIndex !== null) {
                          moveSource(draggingIndex, index);
                        }
                        setDraggingIndex(null);
                      }}
                      onDragEnd={() => setDraggingIndex(null)}
                      className="flex items-center justify-between gap-2 px-3 py-2 rounded border border-[var(--ant-color-border)] bg-[var(--ant-color-bg-container)]"
                    >
                      <div className="flex items-center gap-2">
                        <HolderOutlined className="text-[var(--ant-color-text-tertiary)] cursor-grab" />
                        <Tag style={{ marginInlineEnd: 0 }}>{index + 1}</Tag>
                        <span className="font-medium">{SOURCE_LABELS[source]}</span>
                      </div>
                      <Space size={4}>
                        <Button
                          size="small"
                          icon={<ArrowUpOutlined />}
                          aria-label={`上移 ${SOURCE_LABELS[source]}`}
                          disabled={index === 0 || loading || saving}
                          onClick={() => moveSource(index, index - 1)}
                        />
                        <Button
                          size="small"
                          icon={<ArrowDownOutlined />}
                          aria-label={`下移 ${SOURCE_LABELS[source]}`}
                          disabled={index === rule.sources.length - 1 || loading || saving}
                          onClick={() => moveSource(index, index + 1)}
                        />
                        <Button
                          size="small"
                          danger
                          icon={<DeleteOutlined />}
                          aria-label={`移除 ${SOURCE_LABELS[source]}`}
                          disabled={loading || saving}
                          onClick={() => removeSource(source)}
                        />
                      </Space>
                    </div>
                  ))}

                  {rule.sources.length === 0 && (
                    <div className="text-sm text-[var(--ant-color-text-secondary)] py-2">
                      暂无候选音源，请从下方恢复至少一个音源。
                    </div>
                  )}

                  {missingSources.length > 0 && (
                    <div className="flex items-center gap-2 flex-wrap pt-1">
                      <span className="text-xs text-[var(--ant-color-text-secondary)]">
                        可恢复音源：
                      </span>
                      {missingSources.map((source) => (
                        <Button
                          key={source}
                          size="small"
                          icon={<PlusOutlined />}
                          disabled={loading || saving}
                          onClick={() => restoreSource(source)}
                        >
                          {SOURCE_LABELS[source]}
                        </Button>
                      ))}
                    </div>
                  )}

                  {invalidEmptyWhenEnabled && (
                    <Alert
                      type="error"
                      showIcon
                      message="启用自动换源时至少保留一个候选音源"
                    />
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
                    {
                      required: true,
                      type: "number",
                      min: 70,
                      max: 100,
                      message: "请输入 70~100 之间的数值",
                    },
                  ]}
                >
                  <InputNumber
                    min={70}
                    max={100}
                    precision={2}
                    step={1}
                    addonAfter="%"
                    style={{ width: "100%" }}
                  />
                </Form.Item>

                <Form.Item
                  name="maxDurationDiffSec"
                  label="允许时长偏差"
                  extra="范围 0~15 秒，默认 5 秒。"
                  rules={[
                    {
                      required: true,
                      type: "integer",
                      min: 0,
                      max: 15,
                      message: "请输入 0~15 的整数",
                    },
                  ]}
                >
                  <InputNumber
                    min={0}
                    max={15}
                    precision={0}
                    addonAfter="秒"
                    style={{ width: "100%" }}
                  />
                </Form.Item>

                <Form.Item
                  name="searchLimit"
                  label="单音源搜索数量"
                  extra="范围 1~20 首，默认 10 首。"
                  rules={[
                    {
                      required: true,
                      type: "integer",
                      min: 1,
                      max: 20,
                      message: "请输入 1~20 的整数",
                    },
                  ]}
                >
                  <InputNumber
                    min={1}
                    max={20}
                    precision={0}
                    addonAfter="首"
                    style={{ width: "100%" }}
                  />
                </Form.Item>

                <Form.Item
                  name="matchCacheTtlSec"
                  label="匹配缓存有效期"
                  extra={`范围 60~604800 秒，默认 7 天（${formatDurationHint(rule.matchCacheTtlSec)}）。`}
                  className="!mb-0"
                  rules={[
                    {
                      required: true,
                      type: "integer",
                      min: 60,
                      max: 604800,
                      message: "请输入 60~604800 的整数",
                    },
                  ]}
                >
                  <InputNumber
                    min={60}
                    max={604800}
                    precision={0}
                    addonAfter="秒"
                    style={{ width: "100%" }}
                  />
                </Form.Item>

                <Form.Item
                  name="negativeCacheTtlSec"
                  label="未匹配缓存有效期"
                  extra={`范围 0~3600 秒，默认 10 分钟（${formatDurationHint(rule.negativeCacheTtlSec)}）。`}
                  className="!mb-0"
                  rules={[
                    {
                      required: true,
                      type: "integer",
                      min: 0,
                      max: 3600,
                      message: "请输入 0~3600 的整数",
                    },
                  ]}
                >
                  <InputNumber
                    min={0}
                    max={3600}
                    precision={0}
                    addonAfter="秒"
                    style={{ width: "100%" }}
                  />
                </Form.Item>
              </div>
            </Form>
          </>
        )}
      </div>
    </section>
  );
}
