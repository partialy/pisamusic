import { getAppDb } from "../db/appDb";
import { readH5ApiProxyPolicy, writeH5ApiProxyPolicy } from "../db/system/h5ApiProxyPolicyStore";
import { H5ApiProxyConflictError, normalizeH5ApiProxyPolicy } from "../config/h5ApiProxyPolicy";

export function getH5ApiProxyPolicy() {
  return readH5ApiProxyPolicy(getAppDb());
}

export async function saveH5ApiProxyPolicy(input: unknown, version: unknown) {
  const next = normalizeH5ApiProxyPolicy(input);
  return getAppDb().transaction(async db => {
    // 与现有系统配置写入共享 MySQL 行锁，保证跨节点版本更新原子性。
    if (db.dialect === "mysql") await db.queryOne("SELECT id FROM app_settings WHERE id = 1 FOR UPDATE");
    const previous = await readH5ApiProxyPolicy(db);
    if (version !== previous.version) throw new H5ApiProxyConflictError("配置已更新，请重新加载");
    const policy = { ...next, version: previous.version + 1, updatedAt: Date.now() };
    await writeH5ApiProxyPolicy(db, policy);
    return policy;
  });
}
