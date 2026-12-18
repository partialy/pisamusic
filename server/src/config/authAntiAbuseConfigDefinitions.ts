import type { ConfigDefinition } from "./configTypes";

function parseIntRange(val: unknown, min: number, max: number, def: number): number {
  const num = typeof val === "number" ? val : Number(val);
  if (!Number.isFinite(num)) return def;
  const intVal = Math.trunc(num);
  return intVal >= min && intVal <= max ? intVal : def;
}

function parseBool(val: unknown, def: boolean): boolean {
  if (typeof val === "boolean") return val;
  if (val === "true" || val === 1 || val === "1") return true;
  if (val === "false" || val === 0 || val === "0") return false;
  return def;
}

export const AUTH_ANTI_ABUSE_CONFIG_DEFINITIONS: readonly ConfigDefinition[] = [
  {
    key: "auth.placeholderDeviceIpMaxAccounts",
    group: "auth",
    groupLabel: "认证与会话",
    label: "隐藏设备标识的同 IP 注册上限",
    description: "系统返回全零或占位 ANDROID_ID 的设备，单安装实例限注册 1 个账号，且同一 IP 在 30 天内最多允许注册的账号数",
    type: "number",
    defaultValue: 2,
    min: 1,
    max: 100,
    parse: (v) => parseIntRange(v, 1, 100, 2),
    validate: (v) => (typeof v === "number" && Number.isInteger(v) && v >= 1 && v <= 100 ? null : "必须为 1 至 100 的整数"),
  },
  {
    key: "auth.registerGiftFirstAccountOnly",
    group: "auth",
    groupLabel: "认证与会话",
    label: "新人下载赠次仅限设备首号",
    description: "开启后每台设备仅首个注册账号发放新注册额外下载次数，同设备后续注册账号不重复赠送",
    type: "boolean",
    defaultValue: true,
    parse: (v) => parseBool(v, true),
  },
  {
    key: "auth.registerGiftIpMaxAccounts",
    group: "auth",
    groupLabel: "认证与会话",
    label: "同 IP 30 天内新人赠次上限",
    description: "同一 IP 在 30 天内最多发放新注册额外下载次数的账号数（0 表示不按 IP 限制）",
    type: "number",
    defaultValue: 2,
    min: 0,
    max: 100,
    parse: (v) => parseIntRange(v, 0, 100, 2),
    validate: (v) => (typeof v === "number" && Number.isInteger(v) && v >= 0 && v <= 100 ? null : "必须为 0 至 100 的整数"),
  },
  {
    key: "auth.registerGiftPhoneOnly",
    group: "auth",
    groupLabel: "认证与会话",
    label: "仅手机号注册赠送新人下载次数",
    description: "开启后仅手机号注册发放新注册额外下载次数，纯邮箱注册不赠送",
    type: "boolean",
    defaultValue: false,
    parse: (v) => parseBool(v, false),
  },
  {
    key: "auth.redemptionSameDeviceOnce",
    group: "auth",
    groupLabel: "认证与会话",
    label: "多人数兑换码同设备限兑一次",
    description: "开启后同一设备关联的不同账号不可重复核销同一个多人数公共兑换码（单次码不受影响）",
    type: "boolean",
    defaultValue: true,
    parse: (v) => parseBool(v, true),
  },
];
