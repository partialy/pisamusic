import { Input, Space, Switch, Table, Tag } from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  musicQualityRowIds,
  musicSourceNames,
  type MusicQualityDefaults,
  type MusicQualityOverrides,
  type MusicQualityRowId,
  type MusicQualitySlot,
  type QqQualityPreset,
} from "../../types/musicSources";

type Props = {
  defaults: MusicQualityDefaults;
  overrides?: MusicQualityOverrides;
  qqPresets?: QqQualityPreset[];
  onChange: (overrides: MusicQualityOverrides) => void;
};

function rowDisplayLabel(row: MusicQualityRowId): { text: string; title: string } {
  if (row === "kg-lite") return { text: "KL", title: "酷狗概念版" };
  if (row === "wy-br") return { text: "WY1（数字取值）", title: "网易云音乐（数字取值，br 码率接口）" };
  if (row === "wy-level") return { text: "WY2（字母取值）", title: "网易云音乐（字母取值，level 等级接口）" };
  if (row === "cloud") return { text: "网盘", title: "网盘" };
  return { text: row.toUpperCase(), title: musicSourceNames[row] };
}

function getSlotFieldError(
  row: MusicQualityRowId,
  slot: MusicQualitySlot,
  field: "label" | "value",
  labelRaw: string,
  valueRaw: string,
): string | undefined {
  const label = labelRaw.trim();
  const value = valueRaw.trim();
  if (!slot.value) {
    if (!label && !value) return undefined;
    if (field === "label" && !label) return "新增档位需同时填写显示名称和取值";
    if (field === "value" && !value) return "新增档位需同时填写显示名称和取值";
  } else if ((field === "label" && !label) || (field === "value" && !value)) {
    return "内置档位不可留空";
  }
  if (field === "label") {
    return label.length > 32 || /[\x00-\x1F\x7F]/.test(label)
      ? "显示名称须为 1 到 32 个字符的单行文本"
      : undefined;
  }
  if (!slot.valueEditable) return undefined;
  if (row === "wy-br") {
    return !/^[1-9]\d*$/.test(value) || Number(value) > 2147483647 ? "WY1 仅支持正整数码率取值" : undefined;
  }
  if (row === "wy-level") {
    return !/^[a-z][a-z0-9_]{0,31}$/.test(value) || value === "preview"
      ? "WY2 仅支持小写字母开头的等级标识"
      : undefined;
  }
  return !/^[a-z0-9_]{1,32}$/.test(value) || (value !== slot.value && value === "preview")
    ? "仅支持 1-32 位小写字母、数字或下划线"
    : undefined;
}

export default function MusicQualityCatalogTable({ defaults, overrides, qqPresets, onChange }: Props) {
  const rows: MusicQualityRowId[] = [...musicQualityRowIds];
  const slotCount = Math.max(0, ...rows.map((row) => defaults[row]?.length ?? 0));

  const updateSlot = (slot: MusicQualitySlot, field: "label" | "value", text: string) => {
    const next = { ...overrides };
    const entry = { ...next[slot.key] };
    if (text === slot[field]) delete entry[field];
    else entry[field] = text;
    if (Object.keys(entry).length) next[slot.key] = entry;
    else delete next[slot.key];
    onChange(next);
  };

  const setQqPresetEnabled = (preset: QqQualityPreset, enabled: boolean) => {
    const next = { ...overrides };
    if (preset.value === "standard") {
      delete next["qq:standard"];
      onChange(next);
      return;
    }
    const existingEntries = Object.entries(next);
    const matchingKey = existingEntries.find(([key, ov]) =>
      (key.startsWith("qq:") || key.startsWith("qq#")) &&
      (ov.value ?? defaults.qq?.find((s) => s.key === key)?.value) === preset.value,
    )?.[0];

    if (!enabled) {
      if (matchingKey) {
        if (matchingKey.startsWith("qq#")) {
          delete next[matchingKey];
        } else {
          next[matchingKey] = { ...next[matchingKey], label: "", value: "" };
        }
      }
      onChange(next);
      return;
    }

    if (matchingKey) {
      const currentLabel = next[matchingKey]?.label?.trim() || preset.label;
      next[matchingKey] = { ...next[matchingKey], label: currentLabel, value: preset.value };
      onChange(next);
      return;
    }

    const usedSlots = new Set(
      existingEntries
        .map(([key]) => /^qq#([1-9]\d*)$/.exec(key)?.[1])
        .filter((v): v is string => Boolean(v))
        .map(Number),
    );
    let slotNum = 2;
    while (usedSlots.has(slotNum)) slotNum++;
    next[`qq#${slotNum}`] = { label: preset.label, value: preset.value };
    onChange(next);
  };

  const columns: ColumnsType<MusicQualityRowId> = [
    {
      title: "音源",
      key: "source",
      fixed: "left",
      children: [
        {
          title: "名称",
          key: "name",
          width: 148,
          fixed: "left",
          render: (_, row) => {
            const { text, title } = rowDisplayLabel(row);
            return (
              <span className="font-medium pisa-text-primary" title={title}>
                {text}
              </span>
            );
          },
        },
      ],
    },
    ...Array.from({ length: slotCount }, (_, index) => {
      const title = `第${index + 1}档`;
      return {
        title,
        key: `slot-${index}`,
        children: (["label", "value"] as const).map((field) => ({
          title: field === "label" ? "显示" : "取值",
          key: `slot-${index}-${field}`,
          width: field === "label" ? 138 : 108,
          render: (_: unknown, row: MusicQualityRowId) => {
            const slot = defaults[row]?.[index];
            if (!slot) return <span className="pisa-text-tertiary">—</span>;
            const labelVal = overrides?.[slot.key]?.label ?? slot.label;
            const valueVal = overrides?.[slot.key]?.value ?? slot.value;
            const error = getSlotFieldError(row, slot, field, labelVal, valueVal);
            return (
              <Input
                aria-label={`${rowDisplayLabel(row).text} ${title} ${field === "label" ? "显示" : "取值"}`}
                size="small"
                maxLength={32}
                status={error ? "error" : undefined}
                title={error}
                placeholder={slot.value ? undefined : "—"}
                readOnly={field === "value" && !slot.valueEditable}
                value={field === "label" ? labelVal : valueVal}
                onChange={(event) => updateSlot(slot, field, event.target.value)}
              />
            );
          },
        })),
      };
    }),
  ];

  const activeQqValues = new Set<string>(
    [
      defaults.qq?.[0]?.value ?? "standard",
      ...Object.entries(overrides ?? {}).flatMap(([key, ov]) => {
        if (!key.startsWith("qq:") && !key.startsWith("qq#")) return [];
        const val = (ov.value ?? defaults.qq?.find((s) => s.key === key)?.value ?? "").trim();
        const lbl = (ov.label ?? defaults.qq?.find((s) => s.key === key)?.label ?? "").trim();
        return val && lbl ? [val] : [];
      }),
    ],
  );

  return (
    <section className="pisa-panel space-y-4">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">音质目录</h2>
        </div>
        <span className="text-xs pisa-text-tertiary">
          WY1 对应码率接口，WY2 对应等级接口，下发仍合并为 WY
        </span>
      </div>

      <div className="pisa-panel-body space-y-4">
        <p className="text-xs pisa-text-secondary m-0">
          填入空白档位的显示名称和取值可新增档位，清空两项可移除。保存后跟随顶部「保存音源配置」一并生效。
        </p>
        <Table<MusicQualityRowId>
          bordered
          size="small"
          rowKey={(row) => row}
          pagination={false}
          dataSource={rows}
          columns={columns}
          scroll={{ x: 148 + slotCount * 246 }}
        />

        {qqPresets && qqPresets.length > 0 ? (
          <div
            className="rounded-lg p-3.5 space-y-3"
            style={{
              border: "1px solid var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="text-sm font-medium pisa-text-primary">
                QQ 音乐 17 档按需开放下发
              </div>
              <span className="text-xs pisa-text-tertiary">
                默认仅开放标准档；开启后随保存下发给客户端，音效类精确取链不参与普通降档
              </span>
            </div>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3">
              {qqPresets.map((preset) => {
                const isDefaultStandard = preset.value === "standard";
                const checked = isDefaultStandard || activeQqValues.has(preset.value);
                return (
                  <div
                    key={preset.value}
                    className="flex items-center justify-between rounded-md px-3 py-2"
                    style={{
                      border: "1px solid var(--pisa-page-line)",
                      background: "var(--pisa-page-surface)",
                    }}
                  >
                    <Space size={6} wrap>
                      <span className="text-xs font-medium pisa-text-primary">
                        {preset.label}
                      </span>
                      <Tag style={{ marginInlineEnd: 0 }}>{preset.ext.toUpperCase()}</Tag>
                      {preset.spatial ? (
                        <Tag color="purple" style={{ marginInlineEnd: 0 }}>
                          精确档
                        </Tag>
                      ) : null}
                    </Space>
                    <Switch
                      size="small"
                      aria-label={`开放 QQ 音质 ${preset.label}`}
                      checked={checked}
                      disabled={isDefaultStandard}
                      onChange={(nextChecked) => setQqPresetEnabled(preset, nextChecked)}
                    />
                  </div>
                );
              })}
            </div>
          </div>
        ) : null}
      </div>
    </section>
  );
}
