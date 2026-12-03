import { Input, Table } from "antd";
import type { ColumnsType } from "antd/es/table";
import {
  musicQualityRowIds,
  musicSourceNames,
  type MusicQualityDefaults,
  type MusicQualityOverrides,
  type MusicQualityRowId,
  type MusicQualitySlot,
} from "../../types/musicSources";

type Props = {
  defaults: MusicQualityDefaults;
  overrides?: MusicQualityOverrides;
  onChange: (overrides: MusicQualityOverrides) => void;
};

function rowDisplayLabel(row: MusicQualityRowId): { text: string; title: string } {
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

export default function MusicQualityCatalogTable({ defaults, overrides, onChange }: Props) {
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

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head">
        <div>
          <h2 className="pisa-panel-title">音质目录</h2>
        </div>
        <span className="text-xs pisa-text-tertiary">
          WY1 对应码率接口，WY2 对应等级接口，下发仍合并为 WY
        </span>
      </div>

      <div className="pisa-panel-body space-y-3">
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
      </div>
    </section>
  );
}
