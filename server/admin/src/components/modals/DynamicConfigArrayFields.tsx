import { DeleteOutlined, PlusOutlined } from "@ant-design/icons";
import { Button, Form, Input, Select } from "antd";
import type { DynamicConfigItem, DynamicConfigType } from "../../types/config";

type ObjectField = { key: string; value: string };
export type ArrayFormValues = {
  strings?: string[];
  objects?: Array<{ fields: ObjectField[]; enable?: string }>;
};

const GAIN_METHOD_VISIBILITY = [
  { value: "0", label: "隐藏" },
  { value: "1", label: "显示" },
  { value: "2", label: "仅 VIP 显示" },
];

export function readArrayFormValues(item: DynamicConfigItem): ArrayFormValues {
  if (item.type !== "object_array" && item.type !== "string_array") return {};
  try {
    const values: unknown = JSON.parse(item.content);
    if (!Array.isArray(values)) return {};
    if (item.type === "string_array") {
      return { strings: values.filter((value): value is string => typeof value === "string") };
    }
    const gainMethod = item.id === "gain_method";
    return {
      objects: values.flatMap((value) => {
        if (value === null || typeof value !== "object" || Array.isArray(value)) return [];
        const entries = Object.entries(value).filter(([key]) => !gainMethod || key !== "enable");
        if (entries.some(([, field]) => typeof field !== "string")) return [];
        const fields = entries.map(([key, value]) => ({ key, value: value as string }));
        if (!gainMethod) return [{ fields }];
        const enable = String(value.enable ?? "1");
        return [{ fields, enable: GAIN_METHOD_VISIBILITY.some((option) => option.value === enable) ? enable : "1" }];
      }),
    };
  } catch {
    return {};
  }
}

export function serializeArrayFormValues(type: DynamicConfigType, values: ArrayFormValues, gainMethod: boolean): string {
  if (type === "string_array") return JSON.stringify(values.strings ?? []);
  return JSON.stringify((values.objects ?? []).map(({ fields, enable }) => {
    const item = Object.fromEntries((fields ?? []).map(({ key, value }) => [key.trim(), value ?? ""]));
    return gainMethod ? { ...item, enable: enable ?? "1" } : item;
  }));
}

export default function DynamicConfigArrayFields({
  type,
  gainMethod,
}: {
  type: "object_array" | "string_array";
  gainMethod: boolean;
}) {
  if (type === "string_array") {
    return (
      <Form.List name="strings">
        {(fields, { add, remove }) => (
          <div className="space-y-2">
            {fields.map(({ key, name }, index) => (
              <div key={key} className="flex items-start gap-2">
                <Form.Item name={name} className="!mb-0 min-w-0 flex-1">
                  <Input aria-label={`第 ${index + 1} 项字符串`} placeholder="输入字符串" />
                </Form.Item>
                <Button type="text" danger icon={<DeleteOutlined />} aria-label={`移除第 ${index + 1} 项`} onClick={() => remove(name)} />
              </div>
            ))}
            <Button type="dashed" block icon={<PlusOutlined />} onClick={() => add("")}>添加字符串</Button>
          </div>
        )}
      </Form.List>
    );
  }

  return (
    <Form.List name="objects">
      {(objects, { add, remove }) => (
        <div className="space-y-3">
          {gainMethod && (
            <p className="text-sm text-slate-500">
              title 填显示名称，icon 填 checkin、redeem、contact 或 link，target 填已登记的 H5 路径，例如 /checkin。
            </p>
          )}
          {objects.map((object, index) => (
            <section key={object.key} className="space-y-2 rounded-lg border border-slate-200 p-3 dark:border-slate-700">
              <div className="flex items-center justify-between gap-2">
                <span className="font-medium">对象 {index + 1}</span>
                <Button type="text" size="small" danger icon={<DeleteOutlined />} onClick={() => remove(object.name)}>
                  移除对象
                </Button>
              </div>
              {gainMethod && (
                <Form.Item name={[object.name, "enable"]} label="显示状态" className="!mb-2">
                  <Select aria-label={`对象 ${index + 1} 显示状态`} options={GAIN_METHOD_VISIBILITY} placeholder="显示" />
                </Form.Item>
              )}
              <Form.List
                name={[object.name, "fields"]}
                rules={[{
                  validator: async (_, fields: ObjectField[] | undefined) => {
                    const keys = (fields ?? []).map((field) => field?.key?.trim()).filter(Boolean);
                    if (new Set(keys).size !== keys.length) throw new Error("同一对象内的键不能重复");
                    if (gainMethod && keys.includes("enable")) throw new Error("请通过显示状态设置 enable");
                  },
                }]}
              >
                {(fields, { add: addField, remove: removeField }, { errors }) => (
                  <div className="space-y-2">
                    {fields.map(({ key, name }, fieldIndex) => (
                      <div key={key} className="grid grid-cols-[minmax(0,1fr)_minmax(0,2fr)_auto] items-start gap-2">
                        <Form.Item name={[name, "key"]} rules={[{ required: true, whitespace: true, message: "请填写键名" }]} className="!mb-0">
                          <Input aria-label={`对象 ${index + 1} 字段 ${fieldIndex + 1} 键名`} placeholder="键名" />
                        </Form.Item>
                        <Form.Item name={[name, "value"]} className="!mb-0">
                          <Input aria-label={`对象 ${index + 1} 字段 ${fieldIndex + 1} 值`} placeholder="字符串值" />
                        </Form.Item>
                        <Button type="text" danger icon={<DeleteOutlined />} aria-label="移除此字段" onClick={() => removeField(name)} />
                      </div>
                    ))}
                    <Form.ErrorList errors={errors} />
                    <Button type="dashed" block icon={<PlusOutlined />} onClick={() => addField({ key: "", value: "" })}>
                      添加键值对
                    </Button>
                  </div>
                )}
              </Form.List>
            </section>
          ))}
          <Button
            type="dashed"
            block
            icon={<PlusOutlined />}
            onClick={() => add({
              fields: (gainMethod ? ["title", "icon", "target"] : [""]).map((key) => ({ key, value: "" })),
              enable: gainMethod ? "1" : undefined,
            })}
          >
            添加对象
          </Button>
        </div>
      )}
    </Form.List>
  );
}
