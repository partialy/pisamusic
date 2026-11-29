import type { FeedbackFormTypeOption, FeedbackStatus, FeedbackType } from "../types/config";

/** 配置接口不可用时的兜底类型文案，与后端默认配置保持一致 */
export const DEFAULT_FEEDBACK_TYPE_OPTIONS: FeedbackFormTypeOption[] = [
  { value: "bug", label: "功能异常", hint: "播放中断、崩溃、卡顿等问题，请尽量说明出现场景" },
  { value: "suggestion", label: "功能建议", hint: "希望新增或改进的功能，欢迎描述使用场景" },
  { value: "account", label: "账号问题", hint: "登录、同步、会员权限等账号相关问题" },
  { value: "other", label: "其他问题", hint: "以上都不符合时选择，请尽量描述清楚" },
];

export const FEEDBACK_STATUS_LABELS: Record<FeedbackStatus, string> = {
  pending: "进行中",
  replied: "已回复",
  processed: "已关闭",
};

export const FEEDBACK_STATUS_COLORS: Record<FeedbackStatus, string> = {
  pending: "warning",
  replied: "processing",
  processed: "success",
};

/** 未知类型回落显示原始 value，避免历史类型在配置移除后变成空白 */
export function feedbackTypeLabel(
  type: FeedbackType,
  options: FeedbackFormTypeOption[] = DEFAULT_FEEDBACK_TYPE_OPTIONS,
): string {
  return options.find((item) => item.value === type)?.label || type || "-";
}

export function feedbackTypeSelectOptions(
  options: FeedbackFormTypeOption[] = DEFAULT_FEEDBACK_TYPE_OPTIONS,
): Array<{ label: string; value: string }> {
  return options.map((item) => ({ label: item.label, value: item.value }));
}

export function feedbackStatusLabel(status: FeedbackStatus): string {
  return FEEDBACK_STATUS_LABELS[status] ?? status;
}

export function formatFeedbackTime(value: string | null): string {
  if (!value) return "-";
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString("zh-CN", { hour12: false });
}

export function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  return `${bytes} B`;
}
