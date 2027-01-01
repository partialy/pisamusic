import { PERMISSION_MODULE_KEYS, type UserPermissionTargetKey } from "../config/accessPolicySchema";
import type { DbDialect } from "./core/types";

export function permissionModeSql(dialect: DbDialect, alias: string) {
  const exact = (expression: string) => dialect === "mysql" ? `CAST(${expression} AS BINARY)` : expression;
  const json = `${alias}.module_modes_json`;
  const moduleMode = (key: string) => {
    const value = `JSON_EXTRACT(${json}, '$.${key}')`;
    const text = dialect === "mysql" ? `JSON_UNQUOTE(${value})` : value;
    return exact(`CASE WHEN JSON_VALID(${json}) THEN ${text} END`);
  };
  const forTarget = (key: UserPermissionTargetKey) =>
    key === "play" || key === "download" ? exact(`${alias}.${key}_mode`) : moduleMode(key);
  const columns = [forTarget("play"), forTarget("download"), ...PERMISSION_MODULE_KEYS.map(forTarget)];
  const any = (predicate: string) => `(${columns.map((column) => `${column} ${predicate}`).join(" OR ")})`;
  return { columns, forTarget, any };
}
