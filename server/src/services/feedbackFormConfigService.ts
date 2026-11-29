import { readDynamicConfigById, saveDynamicConfig } from "../db/dynamicConfigStore";

export type FeedbackFormTypeOption = {
  /** 提交时写入 feedback_type 的值 */
  value: string;
  /** 客户端展示文案 */
  label: string;
  /** 类型专属提示，空串表示不展示提示区域 */
  hint: string;
};

export type FeedbackFormConfig = {
  types: FeedbackFormTypeOption[];
  maxDescriptionLength: number;
  maxImageBytes: number;
  maxImages: number;
};

export const FEEDBACK_FORM_CONFIG_ID = "feedback_form";

const TYPE_VALUE_RE = /^[a-z][a-z0-9_-]{0,31}$/;
const MAX_TYPE_OPTIONS = 12;
const MIN_DESCRIPTION_LENGTH = 1;
const MAX_DESCRIPTION_LENGTH = 2000;
const MIN_IMAGE_BYTES = 1024 * 1024;
const MAX_IMAGE_BYTES = 20 * 1024 * 1024;
const MIN_IMAGES = 1;
const MAX_IMAGES = 10;

export const FEEDBACK_REMARK_MAX_LENGTH = 500;
/** 管理端一次性回复的文字上限，客户端不感知 */
export const FEEDBACK_REPLY_MAX_LENGTH = 2000;

export const DEFAULT_FEEDBACK_FORM_CONFIG: FeedbackFormConfig = {
  types: [
    { value: "bug", label: "功能异常", hint: "播放中断、崩溃、卡顿等问题，请尽量说明出现场景" },
    { value: "suggestion", label: "功能建议", hint: "希望新增或改进的功能，欢迎描述使用场景" },
    { value: "account", label: "账号问题", hint: "登录、同步、会员权限等账号相关问题" },
    { value: "other", label: "其他问题", hint: "以上都不符合时选择，请尽量描述清楚" },
  ],
  maxDescriptionLength: 500,
  maxImageBytes: 5 * 1024 * 1024,
  maxImages: 3,
};

export type FeedbackFormConfigResult =
  | { ok: true; value: FeedbackFormConfig }
  | { ok: false; message: string };

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function clampInt(value: unknown, min: number, max: number, fallback: number): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return fallback;
  const int = Math.trunc(value);
  if (int < min || int > max) return fallback;
  return int;
}

function normalizeTypeOptions(input: unknown): FeedbackFormTypeOption[] | null {
  if (!Array.isArray(input) || input.length === 0 || input.length > MAX_TYPE_OPTIONS) return null;
  const seen = new Set<string>();
  const result: FeedbackFormTypeOption[] = [];
  for (const item of input) {
    if (!isRecord(item)) return null;
    const value = typeof item.value === "string" ? item.value.trim() : "";
    const label = typeof item.label === "string" ? item.label.trim() : "";
    const hint = typeof item.hint === "string" ? item.hint.trim() : "";
    if (!TYPE_VALUE_RE.test(value)) return null;
    if (seen.has(value)) return null;
    if (label.length < 1 || label.length > 20) return null;
    if (hint.length > 100) return null;
    seen.add(value);
    result.push({ value, label, hint });
  }
  return result;
}

function checkIntegerLimit(
  value: unknown,
  min: number,
  max: number,
  label: string,
): { ok: true; value: number } | { ok: false; message: string } {
  if (typeof value !== "number" || !Number.isInteger(value) || value < min || value > max) {
    return { ok: false, message: `${label}必须是 ${min} 到 ${max} 之间的整数` };
  }
  return { ok: true, value };
}

/** 保存前严格校验：任意字段非法都返回错误，不做静默回落。 */
export function normalizeFeedbackFormConfig(input: unknown): FeedbackFormConfigResult {
  if (!isRecord(input)) return { ok: false, message: "反馈表单配置格式无效" };
  const types = normalizeTypeOptions(input.types);
  if (!types) {
    return {
      ok: false,
      message: `反馈类型需为 1-${MAX_TYPE_OPTIONS} 项，value 仅允许小写字母开头的小写字母数字与 -_，label 1-20 字，hint 不超过 100 字且不可重复`,
    };
  }
  const description = checkIntegerLimit(
    input.maxDescriptionLength,
    MIN_DESCRIPTION_LENGTH,
    MAX_DESCRIPTION_LENGTH,
    "描述字数上限",
  );
  if (!description.ok) return description;
  const imageBytes = checkIntegerLimit(input.maxImageBytes, MIN_IMAGE_BYTES, MAX_IMAGE_BYTES, "单张图片大小上限");
  if (!imageBytes.ok) return imageBytes;
  const imageCount = checkIntegerLimit(input.maxImages, MIN_IMAGES, MAX_IMAGES, "图片数量上限");
  if (!imageCount.ok) return imageCount;
  return {
    ok: true,
    value: {
      types,
      maxDescriptionLength: description.value,
      maxImageBytes: imageBytes.value,
      maxImages: imageCount.value,
    },
  };
}

/** 读取时的容错归一：单字段非法只回落该字段，保证客户端始终拿到可用配置。 */
export function parseFeedbackFormConfig(raw: unknown): FeedbackFormConfig {
  if (!isRecord(raw)) return DEFAULT_FEEDBACK_FORM_CONFIG;
  return {
    types: normalizeTypeOptions(raw.types) ?? DEFAULT_FEEDBACK_FORM_CONFIG.types,
    maxDescriptionLength: clampInt(
      raw.maxDescriptionLength,
      MIN_DESCRIPTION_LENGTH,
      MAX_DESCRIPTION_LENGTH,
      DEFAULT_FEEDBACK_FORM_CONFIG.maxDescriptionLength,
    ),
    maxImageBytes: clampInt(raw.maxImageBytes, MIN_IMAGE_BYTES, MAX_IMAGE_BYTES, DEFAULT_FEEDBACK_FORM_CONFIG.maxImageBytes),
    maxImages: clampInt(raw.maxImages, MIN_IMAGES, MAX_IMAGES, DEFAULT_FEEDBACK_FORM_CONFIG.maxImages),
  };
}

export async function readFeedbackFormConfig(): Promise<FeedbackFormConfig> {
  try {
    const item = await readDynamicConfigById(FEEDBACK_FORM_CONFIG_ID);
    if (!item?.content.trim()) return DEFAULT_FEEDBACK_FORM_CONFIG;
    return parseFeedbackFormConfig(JSON.parse(item.content) as unknown);
  } catch {
    // 配置缺失、JSON 损坏或库不可用时不阻塞客户端取表单结构
    return DEFAULT_FEEDBACK_FORM_CONFIG;
  }
}

export async function saveFeedbackFormConfig(config: FeedbackFormConfig): Promise<FeedbackFormConfig> {
  await saveDynamicConfig({
    id: FEEDBACK_FORM_CONFIG_ID,
    type: "string",
    content: JSON.stringify(config),
  });
  return config;
}
