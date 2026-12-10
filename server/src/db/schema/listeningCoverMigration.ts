import { DatabaseError, type DbClient, type DbTransaction } from "../core/types";
import type { SchemaColumn, SchemaTable } from "./types";

const cover: SchemaColumn = { name: "cover_url", type: "LONGTEXT", sqliteType: "TEXT", nullable: true };
const timestamp: SchemaColumn = { name: "cover_updated_at", type: "BIGINT", sqliteType: "INTEGER", nullable: true };
const definitions = { listening_fragments: [cover], user_track_stats: [cover, timestamp] };
export const listeningCoverTables = Object.keys(definitions);
const columnsFor = (name: string): SchemaColumn[] => definitions[name as keyof typeof definitions] ?? [];
const ddl = (col: SchemaColumn) => "`" + col.name + "` " + col.type + " NULL";

export function withListeningCoverColumns(table: SchemaTable): SchemaTable {
  const columns = columnsFor(table.name);
  if (!columns.length) return table;
  return { ...table, columns: [...table.columns, ...columns],
    createSql: table.createSql.replace(/,\n  PRIMARY KEY/, ",\n  " + columns.map(ddl).join(",\n  ") + ",\n  PRIMARY KEY") };
}

export async function upgradeSqliteListeningCovers(tx: DbTransaction): Promise<void> {
  for (const name of listeningCoverTables) {
    const existing = new Set((await tx.query<{name:string}>("PRAGMA table_info(" + name + ")")).map(row => row.name));
    if (!existing.size) continue;
    for (const col of columnsFor(name)) if (!existing.has(col.name)) {
      await tx.execute("ALTER TABLE " + name + " ADD COLUMN " + col.name + " " + col.sqliteType);
    }
  }
}

export async function upgradeMysqlListeningCovers(client: DbClient, fingerprint: string,
  validate: (client: DbClient, name: string, sql: string) => Promise<void>, tables: readonly SchemaTable[]): Promise<void> {
  const version = 40, task = "upgrade-v40-listening-covers", objects = JSON.stringify(listeningCoverTables);
  const ledger = await client.queryOne<{status:string;task_id:string;fingerprint:string;created_objects_json:string}>("SELECT status,task_id,fingerprint,created_objects_json FROM schema_migrations WHERE version=?", [version]);
  if (ledger && (ledger.task_id !== task || ledger.fingerprint !== fingerprint || ledger.created_objects_json !== objects || !["failed","applying"].includes(ledger.status))) throw new DatabaseError("DB_SCHEMA_NOT_READY", "听歌封面迁移账本不匹配");
  const existing = new Map<string, Set<string>>();
  for (const name of listeningCoverTables) {
    const names = new Set((await client.query<{name:string}>("SELECT COLUMN_NAME AS name FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", [name])).map(row => row.name));
    if (!names.size || (!ledger && columnsFor(name).some(col => names.has(col.name)))) throw new DatabaseError("DB_SCHEMA_CONFLICT", "听歌封面迁移表结构异常：" + name);
    existing.set(name,names);
  }
  if (ledger) await client.execute("UPDATE schema_migrations SET status='applying',error_code=NULL WHERE version=?", [version]);
  else await client.execute("INSERT INTO schema_migrations(version,fingerprint,status,task_id,created_objects_json,started_at) VALUES(?,?,?,?,?,?)", [version,fingerprint,"applying",task,objects,Date.now()]);
  try {
    for (const name of listeningCoverTables) {
      const missing = columnsFor(name).filter(col=>!existing.get(name)!.has(col.name));
      if (missing.length) await client.execute("ALTER TABLE " + name + " " + missing.map(col=>"ADD COLUMN "+ddl(col)).join(", "));
      await validate(client,name,tables.find(t=>t.name===name)!.createSql);
    }
    await client.execute("UPDATE schema_migrations SET status='applied',completed_at=?,error_code=NULL WHERE version=?", [Date.now(),version]);
  } catch(error) {
    await client.execute("UPDATE schema_migrations SET status='failed',error_code='DDL_FAILED' WHERE version=?", [version]).catch(()=>undefined);
    throw error;
  }
}
