import { useContext, useMemo, useState } from "react";
import { Alert, Button, Card, Input, Segmented, Select, Space, Tag, Typography } from "antd";
import { ActionTemplateContext, sampleUri, type ActionTemplateVariable } from "./actionTemplate";
import type { DefaultOptionType } from "antd/es/select";
import {
  allowedParamValues,
  buildAction,
  definition,
  describeAction,
  optionSupportedPlatforms,
  parseAction,
  parseBinding,
  schema,
  selectAction,
  supportsPlatform,
  ProtocolError,
  type ActionBinding,
  type ActionParams,
  type Category,
  type Operation,
  type Platform,
} from "../../shared/pmAction/protocol";

export type ActionDraft = { operation: Operation; params: Record<string, string> };
export type BindingDraft = { default: ActionDraft; overrides?: Partial<Record<Platform, ActionDraft>> };

export const defaultActionDraft = (): ActionDraft => ({
  operation: "open_page",
  params: { page: "discover" },
});

export function toActionDraft(uri: string, vars: ActionTemplateVariable[] = []): ActionDraft {
  const action = parseAction(sampleUri(uri, vars));
  const params = { ...action.params } as Record<string, string>;
  for (const part of (uri.split("?")[1] ?? "").split("&")) {
    const i = part.indexOf("=");
    if (i > 0 && part.includes("{{")) {
      const key = part.slice(0, i);
      const raw = part.slice(i + 1);
      try {
        params[key] = decodeURIComponent(raw);
      } catch {
        params[key] = raw;
      }
    }
  }
  return { operation: action.operation, params };
}

export function toBindingDraft(binding: ActionBinding, vars: ActionTemplateVariable[] = []): BindingDraft {
  const clean = binding;
  parseBinding(sampleBinding(binding, vars));
  return {
    default: toActionDraft(clean.default, vars),
    overrides: Object.fromEntries(
      Object.entries(clean.overrides ?? {}).map(([p, v]) => [p, toActionDraft(v, vars)]),
    ),
  };
}

export function sampleBinding(binding: ActionBinding, vars: ActionTemplateVariable[]): ActionBinding {
  return {
    default: sampleUri(binding.default, vars),
    overrides: Object.fromEntries(Object.entries(binding.overrides ?? {}).map(([k, v]) => [k, sampleUri(v, vars)])),
  };
}

export function serializeAction(draft: ActionDraft, vars: ActionTemplateVariable[] = []): string {
  const params = Object.fromEntries(
    Object.entries(draft.params).map(([k, v]) => [
      k,
      v.replace(/\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g, (_token, key: string) => {
        const found = vars.find((x) => x.key === key);
        if (!found) {
          throw new ProtocolError("INVALID_PARAMS", `未知模板变量：{{${key}}}`);
        }
        return found.example;
      }),
    ]),
  );
  const uri = buildAction(draft.operation, params as ActionParams<Operation>);
  return uri.replace(/([?&])([^=]+)=([^&]*)/g, (part, sep, key) => {
    const raw = draft.params[key];
    if (!raw?.includes("{{")) return part;
    const normalized = raw.replace(/\{\{\s*([a-zA-Z0-9_]+)\s*\}\}/g, "{{$1}}");
    const encoded = encodeURIComponent(normalized)
      .replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase())
      .replace(/%7B%7B([a-zA-Z0-9_]+)%7D%7D/g, "{{$1}}");
    return `${sep}${key}=${encoded}`;
  });
}

export function serializeBinding(draft: BindingDraft, vars: ActionTemplateVariable[] = []): ActionBinding {
  const binding: ActionBinding = {
    default: serializeAction(draft.default, vars),
    overrides: Object.fromEntries(
      Object.entries(draft.overrides ?? {}).map(([p, v]) => [p, serializeAction(v, vars)]),
    ),
  };
  const validated = parseBinding(sampleBinding(binding, vars));
  return vars.length ? binding : validated;
}

const V1_PAGES = new Set([
  "player", "discover", "settings", "announcements", "profile", "downloads", "favorites",
  "about", "data_management", "download_settings", "playback_settings", "login", "search",
  "library", "local_music", "playlist_management", "third_party_accounts",
  "credential_contribution", "redemption",
]);
const V1_DIALOGS = new Set(["sleep_timer", "link_import", "theme", "feedback"]);

function isV2FeatureDraft(draft: ActionDraft): boolean {
  if (draft.operation === "open_setting" || draft.operation === "open_faq") return true;
  if (draft.operation === "open_page") {
    return !V1_PAGES.has(draft.params.page) || Boolean(draft.params.tab);
  }
  if (draft.operation === "open_dialog") {
    return !V1_DIALOGS.has(draft.params.dialog);
  }
  return false;
}

function preview(draft: ActionDraft, platform?: Platform, vars: ActionTemplateVariable[] = []): { uri: string; error?: string } {
  try {
    const uri = serializeAction(draft, vars);
    if (platform && !supportsPlatform(parseAction(sampleUri(uri, vars)), platform)) {
      const name = platform === "android" ? "Pisa Music手机端" : "Pisa Music桌面端";
      return { uri, error: `${name}不支持此动作或参数组合` };
    }
    return { uri };
  } catch (e) {
    return { uri: "", error: e instanceof ProtocolError ? e.message : "动作参数无效" };
  }
}

export function PlatformBadges({ platforms }: { platforms: readonly Platform[] }) {
  const hasAndroid = platforms.includes("android");
  const hasDesktop = platforms.includes("desktop");
  if (hasAndroid && hasDesktop) {
    return <Tag color="blue" className="!mr-0 text-[11px]">双端</Tag>;
  }
  if (hasAndroid) {
    return <Tag color="green" className="!mr-0 text-[11px]">仅手机端</Tag>;
  }
  if (hasDesktop) {
    return <Tag color="purple" className="!mr-0 text-[11px]">仅桌面端</Tag>;
  }
  return <Tag className="!mr-0 text-[11px]">未开放</Tag>;
}

function buildParamSelectOptions(
  operation: Operation,
  paramKey: string,
  params: Record<string, string>,
  platform?: Platform,
): DefaultOptionType[] {
  const def = definition(operation);
  const pDef = def.params[paramKey];
  if (!pDef?.options) return [];

  const allowed = allowedParamValues(operation, paramKey, params, platform);
  const allowedSet = new Set(allowed);
  const groups = def.optionGroups?.[paramKey];

  const renderItem = (value: string) => {
    const label = pDef.options?.[value] ?? value;
    const platforms = optionSupportedPlatforms(operation, paramKey, value, params);
    return {
      value,
      searchText: `${label} ${value}`,
      label: (
        <span className="flex items-center justify-between gap-2">
          <span className="truncate">{label}</span>
          <PlatformBadges platforms={platforms} />
        </span>
      ),
    };
  };

  if (groups) {
    const groupedValues = new Set<string>();
    const result = Object.entries(groups)
      .map(([groupLabel, values]) => {
        const items = values.filter((v) => allowedSet.has(v));
        items.forEach((v) => groupedValues.add(v));
        return {
          label: groupLabel,
          options: items.map(renderItem),
        };
      })
      .filter((g) => g.options.length > 0);

    const ungrouped = allowed.filter((v) => !groupedValues.has(v));
    if (ungrouped.length > 0) {
      result.push({ label: "其他", options: ungrouped.map(renderItem) });
    }
    return result;
  }

  return allowed.map(renderItem);
}

export function PmActionEditor({
  value,
  onChange,
  platform,
}: {
  value: ActionDraft;
  onChange: (draft: ActionDraft) => void;
  platform?: Platform;
}) {
  const vars = useContext(ActionTemplateContext);
  const def = definition(value.operation);
  const result = preview(value, platform, vars);

  const actionGroupOptions = useMemo(() => {
    const categories = schema.categories as Record<Category, string>;
    const byCat = new Map<Category, Array<{ value: Operation; searchText: string; label: JSX.Element }>>();
    for (const op of Object.keys(schema.actions) as Operation[]) {
      const opDef = definition(op);
      if (platform ? !opDef.platforms.includes(platform) : opDef.platforms.length === 0) continue;
      const list = byCat.get(opDef.category) ?? [];
      list.push({
        value: op,
        searchText: `${opDef.label} ${op}`,
        label: (
          <span className="flex items-center justify-between gap-2">
            <span>{opDef.label}</span>
            <PlatformBadges platforms={opDef.platforms} />
          </span>
        ),
      });
      byCat.set(opDef.category, list);
    }
    return (Object.entries(categories) as Array<[Category, string]>)
      .map(([cat, label]) => ({
        label,
        options: byCat.get(cat) ?? [],
      }))
      .filter((g) => g.options.length > 0);
  }, [platform]);

  const handleParamChange = (key: string, nextValue: string | undefined) => {
    const nextParams = { ...value.params };
    if (nextValue === undefined || nextValue === "") {
      delete nextParams[key];
    } else {
      nextParams[key] = nextValue;
    }
    // 清理受该字段影响且不再合法的依赖参数（如切换 page 时重置 tab，切换 section 时重置 item）
    for (const constraint of def.paramConstraints ?? []) {
      if (constraint.dependsOn !== key) continue;
      const curDep = nextParams[constraint.param];
      if (!curDep) continue;
      const allowed = allowedParamValues(value.operation, constraint.param, nextParams, platform);
      if (!allowed.includes(curDep)) {
        delete nextParams[constraint.param];
      }
    }
    onChange({ ...value, params: nextParams });
  };

  return (
    <Space direction="vertical" size={10} style={{ width: "100%" }}>
      <div>
        <Typography.Text strong className="mb-1 block text-xs">动作类型</Typography.Text>
        <Select
          style={{ width: "100%" }}
          showSearch
          optionFilterProp="searchText"
          placeholder="搜索或选择动作类型"
          value={value.operation}
          options={actionGroupOptions}
          onChange={(operation: Operation) => onChange({ operation, params: {} })}
        />
      </div>

      {Object.entries(def.params).map(([key, p]) => {
        if (p.type === "enum") {
          const selectOptions = buildParamSelectOptions(value.operation, key, value.params, platform);
          const hasConstraint = def.paramConstraints?.some((c) => c.param === key);
          const flatCount = selectOptions.reduce<number>((sum, item) => (
            Array.isArray(item.options) ? sum + item.options.length : sum + 1
          ), 0);
          if (hasConstraint && !p.required && flatCount === 0) {
            return null;
          }
          return (
            <div key={key}>
              <Typography.Text className="mb-1 block text-xs">
                {p.label}{p.required ? " *" : ""}
              </Typography.Text>
              <Select
                style={{ width: "100%" }}
                showSearch
                optionFilterProp="searchText"
                value={value.params[key] || undefined}
                allowClear={!p.required}
                placeholder={flatCount === 0 ? "请先选择上级参数" : p.placeholder}
                disabled={hasConstraint && flatCount === 0}
                options={selectOptions}
                onChange={(next: string | undefined) => handleParamChange(key, next)}
              />
            </div>
          );
        }

        return (
          <div key={key}>
            <Typography.Text className="mb-1 block text-xs">
              {p.label}{p.required ? " *" : ""}
            </Typography.Text>
            {vars.length > 0 && <Select style={{width:"100%",marginBottom:4}} placeholder="选择模板变量" value={undefined} options={vars.map(v => ({label:v.label,value:"{{"+v.key+"}}"}))} onChange={v => handleParamChange(key,v)} />}
            <Input
              value={value.params[key] ?? ""}
              maxLength={p.max}
              placeholder={p.placeholder}
              onChange={(e) => handleParamChange(key, e.target.value)}
            />
          </div>
        );
      })}

      {isV2FeatureDraft(value) && (
        <Alert
          type="info"
          showIcon
          className="!py-1.5 text-xs"
          message="V2 新动作需新版 Pisa Music手机端 / 桌面端支持，建议配合公告版本投放规则使用。"
        />
      )}

      {result.error ? (
        <Typography.Text type="danger" className="text-xs">{result.error}</Typography.Text>
      ) : (
        <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-shell-panel)] px-2.5 py-1.5">
          <Typography.Paragraph
            className="!mb-0 font-mono text-xs"
            style={{ overflowWrap: "anywhere" }}
            copyable={{ text: result.uri, tooltips: ["复制协议", "已复制"] }}
          >
            <Typography.Text type="secondary" className="font-sans">协议预览：</Typography.Text>
            {result.uri}
          </Typography.Paragraph>
        </div>
      )}
    </Space>
  );
}

type BindingTargetTab = "default" | Platform;

export function ActionBindingEditor({
  value = { default: defaultActionDraft() },
  onChange,
  compact = false,
}: {
  value?: BindingDraft;
  onChange?: (draft: BindingDraft) => void;
  compact?: boolean;
}) {
  const vars = useContext(ActionTemplateContext);
  const [activeTab, setActiveTab] = useState<BindingTargetTab>("default");
  const emitChange = (next: BindingDraft) => onChange?.(next);

  const platformStatus = useMemo(() => {
    try {
      const serialized = sampleBinding(serializeBinding(value, vars), vars);
      return (["android", "desktop"] as const).map((platform) => {
        const uri = selectAction(serialized, platform);
        const action = parseAction(uri);
        const ok = supportsPlatform(action, platform);
        return {
          platform,
          label: platform === "android" ? "Pisa Music手机端" : "Pisa Music桌面端",
          shortLabel: platform === "android" ? "手机端" : "桌面端",
          ok,
          hasOverride: Boolean(value.overrides?.[platform]),
          summary: describeAction(action),
        };
      });
    } catch {
      return null;
    }
  }, [value, vars]);

  const currentOverride = activeTab === "default" ? undefined : value.overrides?.[activeTab];

  return (
    <Space direction="vertical" size={compact ? 8 : 10} style={{ width: "100%" }}>
      <Segmented<BindingTargetTab>
        block
        size={compact ? "small" : "middle"}
        value={activeTab}
        onChange={setActiveTab}
        options={[
          { label: "默认动作", value: "default" },
          {
            label: value.overrides?.android ? "手机端覆盖 · 已启用" : "手机端覆盖",
            value: "android",
          },
          {
            label: value.overrides?.desktop ? "桌面端覆盖 · 已启用" : "桌面端覆盖",
            value: "desktop",
          },
        ]}
      />

      {activeTab === "default" ? (
        <Card size="small" title="默认动作（双端通用基线）">
          <PmActionEditor
            value={value.default}
            onChange={(next) => emitChange({ ...value, default: next })}
          />
        </Card>
      ) : currentOverride ? (
        <Card
          size="small"
          title={activeTab === "android" ? "Pisa Music手机端独立动作" : "Pisa Music桌面端独立动作"}
          extra={(
            <Button
              size="small"
              type="link"
              onClick={() => {
                const overrides = { ...value.overrides };
                delete overrides[activeTab];
                emitChange({
                  ...value,
                  overrides: Object.keys(overrides).length > 0 ? overrides : undefined,
                });
              }}
            >
              恢复默认
            </Button>
          )}
        >
          <PmActionEditor
            value={currentOverride}
            platform={activeTab}
            onChange={(next) =>
              emitChange({
                ...value,
                overrides: { ...value.overrides, [activeTab]: next },
              })
            }
          />
        </Card>
      ) : (
        <Card size="small">
          <div className="space-y-2 py-2 text-center">
            <Typography.Text type="secondary" className="block text-xs">
              当前未配置{activeTab === "android" ? "Pisa Music手机端" : "Pisa Music桌面端"}独立覆盖，将直接执行默认动作。
            </Typography.Text>
            <Button
              size="small"
              type="dashed"
              onClick={() =>
                emitChange({
                  ...value,
                  overrides: {
                    ...value.overrides,
                    [activeTab]: {
                      operation: value.default.operation,
                      params: { ...value.default.params },
                    },
                  },
                })
              }
            >
              基于默认动作添加覆盖
            </Button>
          </div>
        </Card>
      )}

      {platformStatus && (
        <div className="space-y-1 rounded-md border border-[var(--pisa-page-line)] px-2.5 py-2 text-xs">
          {platformStatus.map((item) => (
            <div key={item.platform} className="flex items-center justify-between gap-2">
              <span className="flex items-center gap-1.5">
                <Tag color={item.ok ? "success" : "warning"} className="!mr-0">
                  {item.shortLabel}
                </Tag>
                {item.hasOverride && <Tag color="processing" className="!mr-0">独立覆盖</Tag>}
                <span className="pisa-text-secondary truncate">{item.ok ? item.summary : "当前动作在此平台不可用"}</span>
              </span>
            </div>
          ))}
        </div>
      )}
    </Space>
  );
}
