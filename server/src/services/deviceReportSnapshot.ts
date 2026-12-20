export type AuditSnapshot = Record<string, string | number | null>;

const PRIORITY_EXTRA_KEYS = [
  "androidId",
  "clientId",
  "identityMode",
  "hardwareIdDigest",
  "osMachineIdDigest",
  "androidIdPlaceholder",
  "totalMemoryMB",
  "totalStorageMB",
  "totalMemory",
  "cpus",
  "screenWidthPx",
  "screenHeightPx",
  "densityDpi",
  "cpuAbi",
  "certModel",
  "manufacturer",
  "device",
  "product",
  "display",
  "release",
  "packageName",
  "installSource",
  "networkType",
  "homedir",
] as const;

const TRANSIENT_OR_META_EXTRA_KEYS = new Set([
  "networkType",
  "identityMode",
  "androidIdPlaceholder",
]);

const HARDWARE_EQ_KEYS = new Set([
  "brand",
  "model",
  "manufacturer",
  "device",
  "product",
  "certModel",
  "cpuAbi",
  "screenWidthPx",
  "screenHeightPx",
  "densityDpi",
  "cpus",
  "platform",
  "arch",
]);

const FIELD_LABELS: Record<string, string> = {
  androidId: "Android ID",
  clientId: "客户端 ID",
  hardwareIdDigest: "硬件标识摘要",
  osMachineIdDigest: "系统机器码摘要",
  deviceName: "设备名称",
  brand: "品牌",
  model: "型号",
  osVersion: "系统版本",
  sdkVersion: "SDK",
  appVersion: "客户端版本",
  appVersionCode: "版本编号",
  firstInstallTime: "首次安装时间",
  lastUpdateTime: "更新时间",
  countryCode: "地区",
  timezone: "时区",
  locale: "语言",
  hostname: "主机名",
  osName: "系统",
  platform: "平台",
  arch: "架构",
  manufacturer: "制造商",
  device: "设备代号",
  product: "产品名",
  certModel: "认证型号",
  display: "构建标识",
  release: "发行版本",
  packageName: "包名",
  cpuAbi: "CPU 架构",
  totalMemoryMB: "内存(MB)",
  totalStorageMB: "存储空间(MB)",
  totalMemory: "总内存(字节)",
  cpus: "CPU 核心数",
  screenWidthPx: "屏幕宽",
  screenHeightPx: "屏幕高",
  densityDpi: "DPI",
  installSource: "安装来源",
  homedir: "用户目录",
  verifiedInstanceId: "验签实例",
};

function sanitizeExtraScalar(val: unknown): string | number | boolean | null | undefined {
  if (val === null) return null;
  if (typeof val === "boolean") return val;
  if (typeof val === "number") return Number.isFinite(val) ? val : undefined;
  if (typeof val === "string") return val.length <= 128 ? val : val.slice(0, 128);
  return undefined;
}

export function parseExtraRecord(raw: string | null | undefined): Record<string, unknown> {
  if (!raw) return {};
  try {
    const parsed = JSON.parse(raw) as unknown;
    return parsed && typeof parsed === "object" && !Array.isArray(parsed)
      ? (parsed as Record<string, unknown>)
      : {};
  } catch {
    return {};
  }
}

export function buildBoundedExtraInfoJson(
  existingStr: string,
  patch: Record<string, unknown>,
  maxLen = 1000,
): string {
  const mergedRaw = { ...parseExtraRecord(existingStr), ...patch };
  const cleaned: Record<string, string | number | boolean | null> = {};
  for (const [key, val] of Object.entries(mergedRaw)) {
    const scalar = sanitizeExtraScalar(val);
    if (scalar !== undefined) cleaned[key] = scalar;
  }
  const full = JSON.stringify(cleaned);
  if (full.length <= maxLen) return full;

  const orderedKeys = [
    ...PRIORITY_EXTRA_KEYS.filter((k) => k in cleaned),
    ...Object.keys(cleaned).filter((k) => !(PRIORITY_EXTRA_KEYS as readonly string[]).includes(k)),
  ];
  const bounded: Record<string, string | number | boolean | null> = {};
  for (const key of orderedKeys) {
    const candidate = { ...bounded, [key]: cleaned[key] };
    if (JSON.stringify(candidate).length <= maxLen) {
      bounded[key] = cleaned[key];
    }
  }
  return JSON.stringify(bounded);
}

function appendStableExtras(target: AuditSnapshot, extra: Record<string, unknown>) {
  for (const [key, val] of Object.entries(extra)) {
    if (TRANSIENT_OR_META_EXTRA_KEYS.has(key)) continue;
    if (val === null) {
      target[key] = null;
    } else if (typeof val === "number" && Number.isFinite(val)) {
      target[key] = val;
    } else if (typeof val === "string") {
      target[key] = val.length <= 128 ? val : val.slice(0, 128);
    } else if (typeof val === "boolean") {
      target[key] = val ? 1 : 0;
    }
  }
}

export function buildAndroidAuditSnapshot(params: {
  androidId: string;
  deviceName: string;
  brand: string;
  model: string;
  osVersion: string;
  sdkVersion: number;
  appVersion: string;
  appVersionCode: number;
  firstInstallTime: number | null;
  lastUpdateTime: number | null;
  countryCode: string | null;
  timezone: string | null;
  locale: string | null;
  verifiedInstanceId: string | null;
  extra: Record<string, unknown>;
}): AuditSnapshot {
  const snap: AuditSnapshot = {
    androidId: params.androidId,
    deviceName: params.deviceName,
    brand: params.brand,
    model: params.model,
    osVersion: params.osVersion,
    sdkVersion: params.sdkVersion,
    appVersion: params.appVersion,
    appVersionCode: params.appVersionCode,
    firstInstallTime: params.firstInstallTime,
    lastUpdateTime: params.lastUpdateTime,
    countryCode: params.countryCode,
    timezone: params.timezone,
    locale: params.locale,
    verifiedInstanceId: params.verifiedInstanceId,
  };
  appendStableExtras(snap, params.extra);
  return snap;
}

export function buildDesktopAuditSnapshot(params: {
  clientId: string;
  deviceName: string;
  hostname: string;
  osName: string;
  osVersion: string;
  platform: string;
  arch: string;
  appVersion: string;
  verifiedInstanceId: string | null;
  extra: Record<string, unknown>;
}): AuditSnapshot {
  const snap: AuditSnapshot = {
    clientId: params.clientId,
    deviceName: params.deviceName,
    hostname: params.hostname,
    osName: params.osName,
    osVersion: params.osVersion,
    platform: params.platform,
    arch: params.arch,
    appVersion: params.appVersion,
    verifiedInstanceId: params.verifiedInstanceId,
  };
  appendStableExtras(snap, params.extra);
  return snap;
}

export function snapshotFromExistingAndroidRow(row: Record<string, unknown>): {
  snapshot: AuditSnapshot;
  ip: string | null;
  deviceId: string;
} {
  const extra = parseExtraRecord(String(row.extra_info ?? "{}"));
  const snap: AuditSnapshot = {
    deviceName: String(row.device_name ?? ""),
    brand: String(row.brand ?? ""),
    model: String(row.model ?? ""),
    osVersion: String(row.os_version ?? ""),
    sdkVersion: Number(row.sdk_version ?? 0),
    appVersion: String(row.app_version ?? ""),
    appVersionCode: Number(row.app_version_code ?? 0),
    countryCode: row.last_country_code == null ? null : String(row.last_country_code),
    timezone: row.last_timezone == null ? null : String(row.last_timezone),
    locale: row.last_locale == null ? null : String(row.last_locale),
  };
  appendStableExtras(snap, extra);
  return {
    snapshot: snap,
    ip: row.last_seen_ip == null ? null : String(row.last_seen_ip),
    deviceId: String(row.id),
  };
}

export function snapshotFromExistingDesktopRow(row: Record<string, unknown>): {
  snapshot: AuditSnapshot;
  ip: string | null;
  deviceId: string;
} {
  const extra = parseExtraRecord(String(row.extra_info ?? "{}"));
  const snap: AuditSnapshot = {
    deviceName: String(row.device_name ?? ""),
    hostname: String(row.hostname ?? ""),
    osName: String(row.os_name ?? ""),
    osVersion: String(row.os_version ?? ""),
    platform: String(row.platform ?? ""),
    arch: String(row.arch ?? ""),
    appVersion: String(row.app_version ?? ""),
  };
  appendStableExtras(snap, extra);
  return {
    snapshot: snap,
    ip: row.last_seen_ip == null ? null : String(row.last_seen_ip),
    deviceId: String(row.id),
  };
}

function isNonEmptyVal(val: unknown): boolean {
  return val !== undefined && val !== null && val !== "";
}

export function diffDeviceSnapshots(
  prev: Record<string, unknown>,
  next: Record<string, unknown>,
  options?: { ignoreInstallInstanceFields?: boolean; prevIp?: string | null; nextIp?: string | null },
): { hasChanges: boolean; hardwareMismatch: boolean; changedFields: string[]; changedSummary: string } {
  const ignore = new Set(["changedSummary", "changedFields"]);
  if (options?.ignoreInstallInstanceFields) {
    ignore.add("verifiedInstanceId");
    ignore.add("firstInstallTime");
    ignore.add("lastUpdateTime");
  }

  const allKeys = new Set([...Object.keys(prev), ...Object.keys(next)]);
  const changedFields: string[] = [];
  const summaryParts: string[] = [];
  let hardwareMismatch = false;

  for (const key of allKeys) {
    if (ignore.has(key)) continue;
    const oldVal = prev[key];
    const newVal = next[key];
    if (oldVal === newVal) continue;

    changedFields.push(key);
    const label = FIELD_LABELS[key] ?? key;
    const oldText = isNonEmptyVal(oldVal) ? String(oldVal) : "-";
    const newText = isNonEmptyVal(newVal) ? String(newVal) : "-";
    summaryParts.push(`${label}: ${oldText} → ${newText}`);

    if (isNonEmptyVal(oldVal) && isNonEmptyVal(newVal)) {
      if (HARDWARE_EQ_KEYS.has(key)) {
        hardwareMismatch = true;
      } else if ((key === "totalMemoryMB" || key === "totalStorageMB") && typeof oldVal === "number" && typeof newVal === "number") {
        if (Math.abs(oldVal - newVal) > 64) hardwareMismatch = true;
      } else if (key === "totalMemory" && typeof oldVal === "number" && typeof newVal === "number") {
        if (Math.abs(oldVal - newVal) > 64 * 1024 * 1024) hardwareMismatch = true;
      }
    }
  }

  const prevIp = (options?.prevIp ?? "").trim();
  const nextIp = (options?.nextIp ?? "").trim();
  if (options?.prevIp !== undefined && prevIp !== nextIp) {
    changedFields.push("clientIp");
    summaryParts.push(`IP: ${prevIp || "-"} → ${nextIp || "-"}`);
  }

  return {
    hasChanges: changedFields.length > 0,
    hardwareMismatch,
    changedFields,
    changedSummary: summaryParts.join("；").slice(0, 500),
  };
}
