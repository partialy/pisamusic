import { getAppDb } from "./appDb";

export type KgRegistrationSource = "kg" | "kg-lite";

function storageKey(source: KgRegistrationSource): string {
  return source === "kg"
    ? "internal.musicLinks.kgRegistration"
    : `internal.musicLinks.kgRegistration.${source}`;
}

function storageName(source: KgRegistrationSource): string {
  return source === "kg" ? "酷狗取链设备注册" : "酷狗概念版取链设备注册";
}

export async function readKgRegistration(source: KgRegistrationSource = "kg"): Promise<unknown> {
  const row = await getAppDb().queryOne<{ value_json: string }>(
    "SELECT value_json FROM runtime_configs WHERE `key` = ?", [storageKey(source)],
  );
  try {
    return row && JSON.parse(row.value_json);
  } catch {
    return undefined;
  }
}

export async function writeKgRegistration(
  registration: { scope: string; dfid: string },
  source: KgRegistrationSource = "kg",
): Promise<void> {
  const db = getAppDb();
  const insert = "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?)";
  const upsert = db.dialect === "mysql"
    ? " ON DUPLICATE KEY UPDATE value_json = VALUES(value_json), updated_at = VALUES(updated_at)"
    : " ON CONFLICT(`key`) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at";
  await db.execute(insert + upsert, [storageKey(source), storageName(source), JSON.stringify(registration), Date.now()]);
}
