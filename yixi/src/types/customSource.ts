import { getSourceTagColor } from "@/musicQuality/musicSourceRuntime";

export type CustomSourcePlatform = "kg" | "wy" | "tx" | "kw" | "mg";
export type CustomSourceQuality = "128k" | "320k" | "flac" | "flac24bit";
export type CustomSourceMode = "builtin" | "custom_first" | "builtin_first" | "custom_only";

export type CustomSourceCapability = {
  source: CustomSourcePlatform;
  qualities: CustomSourceQuality[];
};

export type CustomSourceMetadata = {
  name: string;
  description: string;
  version: string;
  author: string;
  homepage: string;
};

export type CustomSourceRecord = CustomSourceMetadata & {
  id: string;
  sha256: string;
  previousSha256?: string;
  enabled: boolean;
  priority: number;
  capabilities: CustomSourceCapability[];
  importUrl?: string;
  importedAt: number;
  updatedAt: number;
};

export type CustomSourceRegistry = {
  schemaVersion: 1;
  enabled: boolean;
  playbackMode: CustomSourceMode;
  downloadMode?: CustomSourceMode;
  revision: number;
  scripts: CustomSourceRecord[];
};

export type CustomSourcePreview = {
  token: string;
  metadata: CustomSourceMetadata;
  sha256: string;
  bytes: number;
};

export type CustomSourcePreviewIntent =
  | "import_file"
  | "import_url"
  | "update_file"
  | "update_url"
  | "check_update"
  | "rollback";

export type ActiveCustomSourcePreview = {
  preview: CustomSourcePreview;
  intent: CustomSourcePreviewIntent;
  targetId?: string;
  targetName?: string;
  sourceUrl?: string;
};

export type CustomSourceTestResult = {
  ok: boolean;
  capabilities: CustomSourceCapability[];
  message: string;
  testedAt: number;
};

export const PROVIDER_MODE_OPTIONS: ReadonlyArray<{
  value: CustomSourceMode;
  label: string;
  summary: string;
}> = [
  { value: "builtin", label: "仅内置音源", summary: "始终使用内置音源，不调用自定义脚本" },
  { value: "custom_first", label: "自定义优先", summary: "按优先级尝试自定义音源，失败后回退内置" },
  { value: "builtin_first", label: "内置优先", summary: "优先使用内置音源，失败后尝试自定义音源" },
  { value: "custom_only", label: "仅自定义音源", summary: "支持平台仅使用自定义音源，不回退内置" },
];

export const PLATFORM_ORDER: readonly CustomSourcePlatform[] = ["kg", "wy", "tx", "kw", "mg"];
export const QUALITY_ORDER: readonly CustomSourceQuality[] = ["128k", "320k", "flac", "flac24bit"];

const PLATFORM_LABELS: Record<CustomSourcePlatform, string> = {
  kg: "KG",
  wy: "WY",
  tx: "QQ",
  kw: "KW",
  mg: "MG",
};

const PLATFORM_COLOR_SOURCE: Record<CustomSourcePlatform, string> = {
  kg: "kg",
  wy: "wy",
  tx: "qq",
  kw: "kw",
  mg: "migu",
};

const QUALITY_SHORT_LABELS: Record<CustomSourceQuality, string> = {
  "128k": "128k",
  "320k": "320k",
  flac: "FLAC",
  flac24bit: "Hi-Res",
};

const QUALITY_DETAIL_LABELS: Record<CustomSourceQuality, string> = {
  "128k": "标准 128k",
  "320k": "高品 320k",
  flac: "无损 FLAC",
  flac24bit: "Hi-Res",
};

export function getCustomSourcePlatformLabel(source: string): string {
  return PLATFORM_LABELS[source as CustomSourcePlatform] ?? source.toUpperCase();
}

export function getCustomSourcePlatformColor(source: string): string {
  const mapped = PLATFORM_COLOR_SOURCE[source as CustomSourcePlatform] ?? source;
  return getSourceTagColor(mapped);
}

export function getCustomSourceQualityLabel(quality: string, detailed = false): string {
  const table = detailed ? QUALITY_DETAIL_LABELS : QUALITY_SHORT_LABELS;
  return table[quality as CustomSourceQuality] ?? quality;
}

export function collectDistinctQualities(capabilities: readonly CustomSourceCapability[]): CustomSourceQuality[] {
  const present = new Set<string>();
  for (const cap of capabilities) {
    for (const q of cap.qualities) present.add(q);
  }
  return QUALITY_ORDER.filter((q) => present.has(q));
}

export function sortCapabilities(capabilities: readonly CustomSourceCapability[]): CustomSourceCapability[] {
  return [...capabilities].sort((a, b) => {
    const ai = PLATFORM_ORDER.indexOf(a.source);
    const bi = PLATFORM_ORDER.indexOf(b.source);
    return (ai === -1 ? 99 : ai) - (bi === -1 ? 99 : bi);
  });
}

export function getProviderModeLabel(mode: CustomSourceMode): string {
  return PROVIDER_MODE_OPTIONS.find((item) => item.value === mode)?.label ?? "自定义优先";
}

export function validateHttpsScriptUrl(raw: string): string | null {
  const trimmed = raw.trim();
  if (!trimmed) return "请输入 HTTPS 链接地址";
  if (trimmed.length > 8192) return "链接地址过长";
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== "https:") return "仅支持 HTTPS 链接导入";
    if (parsed.username || parsed.password) return "链接不允许包含账号凭据";
    if (!parsed.hostname) return "请输入有效的 HTTPS 链接地址";
    return null;
  } catch {
    return "链接格式无效，请输入完整的 HTTPS 地址";
  }
}

export function formatScriptBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return "-";
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function formatCustomSourceTime(timestamp?: number): string {
  if (!timestamp || !Number.isFinite(timestamp)) return "-";
  const date = new Date(timestamp);
  if (Number.isNaN(date.getTime())) return "-";
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

const ERROR_CODE_MESSAGES: Record<string, string> = {
  ACCESS_DENIED: "当前窗口无权执行此操作",
  INVALID_ID: "音源标识无效",
  INVALID_SETTINGS: "配置参数无效",
  INVALID_ORDER: "排序参数无效，请刷新列表后重试",
  INVALID_URL: "仅支持有效的 HTTPS 链接地址",
  INVALID_IMPORT_URL: "仅支持不含凭据的 HTTPS 链接",
  PRIVATE_HOST_BLOCKED: "出于安全限制，已拦截本地或内网地址",
  REDIRECT_BLOCKED: "目标链接包含不安全的重定向，已拦截",
  SCRIPT_TOO_LARGE: "脚本体积超过 5 MB 限制",
  SCRIPT_LIMIT: "已达到自定义音源数量上限（50 个）",
  DUPLICATE_SCRIPT: "已存在内容完全相同的脚本，无需重复导入",
  SCRIPT_NOT_FOUND: "未找到该音源，可能已被删除",
  SCRIPT_INTEGRITY: "脚本文件校验失败，本地文件可能已损坏",
  INVALID_SCRIPT_IDENTITY: "脚本版本标识无效",
  NO_UPDATE_URL: "该音源未记录 HTTPS 导入地址，无法在线检查更新",
  NO_PREVIOUS_VERSION: "当前没有可回滚的上一版本",
  IMPORT_BUSY: "已有导入或校验任务正在进行，请稍候",
  IMPORT_EXPIRED: "预览已过期，请重新选择文件或拉取链接",
  IMPORT_STALE: "音源列表已发生变化，请重新预览后再确认",
  IMPORT_HTTP_ERROR: "无法下载远程脚本，请检查链接是否可访问",
  INVALID_CAPABILITY: "脚本未声明受支持的音源平台（KG/WY/QQ/KW/MG）或音质",
  SCRIPT_INIT_FAILED: "脚本隔离初始化失败，请检查脚本是否兼容 LX 协议",
  SCRIPT_TIMEOUT: "脚本初始化超时，已中止执行",
  SCRIPT_RUNTIME_ERROR: "脚本运行异常，初始化未完成",
  SECURITY_VIOLATION: "脚本触发安全策略限制，已终止执行",
  CIRCUIT_OPEN: "该版本近期连续失败，暂时处于熔断冷却中，请稍后重试",
  QUEUE_FULL: "校验队列繁忙，请稍后重试",
  INVALID_REGISTRY: "本地音源注册表数据异常",
};

export function formatCustomSourceError(error: unknown): string {
  const raw =
    error instanceof Error
      ? error.message
      : typeof error === "string"
        ? error
        : String(error ?? "");
  const cleaned = raw
    .replace(/^Error invoking remote method\s+(?:'[^']*'|"[^"]*"|`[^`]*`)\s*:\s*/i, "")
    .replace(/^Error:\s*/i, "")
    .trim();

  if (cleaned in ERROR_CODE_MESSAGES) {
    return ERROR_CODE_MESSAGES[cleaned];
  }
  for (const [code, text] of Object.entries(ERROR_CODE_MESSAGES)) {
    if (cleaned.includes(code)) return text;
  }
  if (/utf-?8|decode/i.test(cleaned)) {
    return "脚本文件编码无效，仅支持 UTF-8 编码的 JS 文件";
  }
  if (/timeout|timed out|aborted/i.test(cleaned)) {
    return "操作超时，请检查网络或脚本内容后重试";
  }
  if (/https|protocol|url/i.test(cleaned)) {
    return "仅支持有效的 HTTPS 链接地址";
  }
  return "操作失败，请稍后重试";
}
