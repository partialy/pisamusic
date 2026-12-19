import type { DbTransaction } from "../core/types";
import type { PoolMode } from "../../services/musicCredentials/pool";

const KEY = "bootstrap.musicCredentialSettings";
export const DEFAULT_KG_20028_TEST_HASH = "93C00897311A513D098463BBE68AA8AC";
const HASH_PATTERN = /^[a-f0-9]{32}$/i;

export function parseKg20028TestHashes(raw: unknown): string[] {
  if (raw === undefined || raw === null) return [DEFAULT_KG_20028_TEST_HASH];
  if (typeof raw !== "string") throw new Error("20028 测试 Hash 配置无效");
  const trimmed = raw.trim();
  if (!trimmed) return [DEFAULT_KG_20028_TEST_HASH];
  const parts = trimmed.split(/[\s,，]+/).map(s => s.trim()).filter(Boolean);
  if (!parts.length) return [DEFAULT_KG_20028_TEST_HASH];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const part of parts) {
    if (!HASH_PATTERN.test(part)) throw new Error("20028 测试 Hash 必须为 32 位十六进制字符串，多个用逗号分隔");
    const upper = part.toUpperCase();
    if (!seen.has(upper)) {
      seen.add(upper);
      out.push(upper);
    }
  }
  if (out.length > 20) throw new Error("20028 测试 Hash 最多配置 20 个");
  return out;
}

export function normalizeKg20028TestHashes(raw: unknown): string {
  return parseKg20028TestHashes(raw).join(",");
}

export type MusicCredentialSettings = {
  kgMode: PoolMode;
  kgLiteMode?: PoolMode;
  wyMode: PoolMode;
  qqMode: PoolMode;
  miguMode: PoolMode;
  fivesingMode: PoolMode;
  qianqianMode: PoolMode;
  wyOs: string;
  wyAppver: string;
  kg20028TestHashes?: string;
};
export const defaultCredentialSettings = (): MusicCredentialSettings => ({
  kgMode: "round-robin",
  kgLiteMode: "round-robin",
  wyMode: "round-robin",
  qqMode: "round-robin",
  miguMode: "round-robin",
  fivesingMode: "round-robin",
  qianqianMode: "round-robin",
  wyOs: "android",
  wyAppver: "9.6.22",
  kg20028TestHashes: DEFAULT_KG_20028_TEST_HASH,
});

export function validateCredentialSettings(input: unknown): MusicCredentialSettings {
  if (!input || typeof input !== "object") throw new Error("音源凭据配置无效");
  const value = input as Record<string, unknown>;
  const mode = (v: unknown): v is PoolMode => v === "round-robin" || v === "priority";
  const optionalMode = (v: unknown) => v === undefined || mode(v);
  const param = (v: unknown): v is string => typeof v === "string" && /^[a-zA-Z0-9._-]{1,64}$/.test(v);
  if (
    !mode(value.kgMode) ||
    !optionalMode(value.kgLiteMode) ||
    !mode(value.wyMode) ||
    !optionalMode(value.qqMode) ||
    !optionalMode(value.miguMode) ||
    !optionalMode(value.fivesingMode) ||
    !optionalMode(value.qianqianMode) ||
    !param(value.wyOs) ||
    !param(value.wyAppver)
  ) {
    throw new Error("账号池策略或网易云参数无效");
  }
  const kg20028TestHashes = normalizeKg20028TestHashes(value.kg20028TestHashes);
  return {
    kgMode: value.kgMode,
    kgLiteMode: mode(value.kgLiteMode) ? value.kgLiteMode : value.kgMode,
    wyMode: value.wyMode,
    qqMode: mode(value.qqMode) ? value.qqMode : "round-robin",
    miguMode: mode(value.miguMode) ? value.miguMode : "round-robin",
    fivesingMode: mode(value.fivesingMode) ? value.fivesingMode : "round-robin",
    qianqianMode: mode(value.qianqianMode) ? value.qianqianMode : "round-robin",
    wyOs: value.wyOs,
    wyAppver: value.wyAppver,
    kg20028TestHashes,
  };
}

export async function readCredentialSettings(db: DbTransaction): Promise<MusicCredentialSettings> {
  const row = await db.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key`=?", [KEY]);
  return row ? validateCredentialSettings(JSON.parse(row.value_json)) : defaultCredentialSettings();
}

export async function writeCredentialSettings(db: DbTransaction, config: MusicCredentialSettings): Promise<void> {
  const value = validateCredentialSettings(config);
  await db.execute(db.dialect === "mysql"
    ? "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE value_json=VALUES(value_json),updated_at=VALUES(updated_at)"
    : "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON CONFLICT(`key`) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at",
    [KEY, "音源凭据配置", JSON.stringify(value), Date.now()]);
}
