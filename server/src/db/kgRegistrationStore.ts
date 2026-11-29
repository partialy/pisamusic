import { getAppDb } from "./appDb";

const KEY = "internal.musicLinks.kgRegistration";

export async function readKgRegistration(): Promise<unknown> {
  const row = await getAppDb().queryOne<{ value_json: string }>(
    "SELECT value_json FROM runtime_configs WHERE `key` = ?", [KEY],
  );
  try {
    return row && JSON.parse(row.value_json);
  } catch {
    return undefined;
  }
}

export async function writeKgRegistration(registration: { scope: string; dfid: string }): Promise<void> {
  const db = getAppDb();
  const insert = "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?)";
  const upsert = db.dialect === "mysql"
    ? " ON DUPLICATE KEY UPDATE value_json = VALUES(value_json), updated_at = VALUES(updated_at)"
    : " ON CONFLICT(`key`) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at";
  await db.execute(insert + upsert, [KEY, "酷狗取链设备注册", JSON.stringify(registration), Date.now()]);
}
