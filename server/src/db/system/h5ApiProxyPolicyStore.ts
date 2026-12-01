import type { DbTransaction } from "../core/types";
import { defaultH5ApiProxyPolicy, parseStoredH5ApiProxyPolicy, type H5ApiProxyPolicy } from "../../config/h5ApiProxyPolicy";

const KEY = "h5.apiProxyPolicy";

export async function readH5ApiProxyPolicy(db: DbTransaction): Promise<H5ApiProxyPolicy> {
  const row = await db.queryOne<{ value_json: string }>("SELECT value_json FROM runtime_configs WHERE `key` = ?", [KEY]);
  return row ? parseStoredH5ApiProxyPolicy(JSON.parse(row.value_json)) : defaultH5ApiProxyPolicy();
}

export async function writeH5ApiProxyPolicy(db: DbTransaction, policy: H5ApiProxyPolicy): Promise<void> {
  await db.execute(
    db.dialect === "mysql"
      ? "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE value_json = VALUES(value_json), updated_at = VALUES(updated_at)"
      : "INSERT INTO runtime_configs (`key`, name, value_json, updated_at) VALUES (?, ?, ?, ?) ON CONFLICT(`key`) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at",
    [KEY, "H5 请求代理权限", JSON.stringify(policy), policy.updatedAt],
  );
}
