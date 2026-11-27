import type { DynamicConfigType } from "../types/config";

export const DYNAMIC_CONFIG_TYPE_META: Record<DynamicConfigType, { label: string; color: string; hint: string }> = {
  string: { label: "字符串", color: "geekblue", hint: "通用纯文本配置" },
  number: { label: "数字", color: "blue", hint: "保存为文本，服务端校验为有限数值" },
  url: { label: "URL 链接", color: "green", hint: "填写完整的 http / https 链接" },
  html: { label: "HTML 片段", color: "orange", hint: "富文本片段，支持样式与标签渲染" },
  object_array: { label: "对象数组", color: "purple", hint: "逐项添加对象，每个对象填写键和值" },
  string_array: { label: "字符串数组", color: "cyan", hint: "每个输入框对应数组中的一项" },
};

export const DYNAMIC_CONFIG_TYPE_OPTIONS = Object.entries(DYNAMIC_CONFIG_TYPE_META).map(([value, meta]) => ({
  value: value as DynamicConfigType,
  label: `${meta.label} (${value})`,
}));
