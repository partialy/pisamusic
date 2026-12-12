import { createHash } from "node:crypto";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../core/sqliteClient";
import type { DbClient } from "../core/types";
import { SCHEMA_VERSION, schemaFingerprint } from "./version";
import { VALIDATION_REVISION } from "./ledger";
import type { SchemaIssue, SchemaReport } from "./validator";

export function sqliteExpectedFingerprint(createSql: string, shareSql: string): string {
  return createHash("sha256").update(JSON.stringify(["sqlite", SCHEMA_VERSION, VALIDATION_REVISION, schemaFingerprint, createSql, shareSql])).digest("hex");
}

type Table = { name: string; sql: string };
type Column = { name: string; type: string; notnull: number; pk: number; dflt_value: string | null; hidden: number };
type Index = { name: string; unique: number; origin: string; partial: number };
type IndexColumn = { seqno: number; cid: number; name: string | null; desc: number; coll: string | null; key: number };
type Foreign = { id: number; seq: number; table: string; from: string; to: string; on_delete: string; on_update: string; match: string };
const q = (name: string) => '"' + name.replace(/"/g, '""') + '"';
const tableList = (db: DbClient) => db.query<Table>("SELECT name,sql FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name");
const columnsFor = (db: DbClient, name: string) => db.query<Column>("PRAGMA table_xinfo(" + q(name) + ")");
const indexesFor = (db: DbClient, name: string) => db.query<Index>("PRAGMA index_list(" + q(name) + ")");
const indexColumns = async (db: DbClient, name: string) => (await db.query<IndexColumn>("PRAGMA index_xinfo(" + q(name) + ")"))
  .filter(c => c.key).sort((a,b)=>a.seqno-b.seqno).map(c=>[c.name,c.desc,c.coll]);
const defaults = (value: string | null) => value === null || /^null$/i.test(value.trim()) ? null : value.trim().replace(/^\((.*)\)$/s, "$1");
const foreignSignature = (rows: Foreign[]) => [...new Set(rows.map(r=>r.id))].map(id=>JSON.stringify(rows.filter(r=>r.id===id).sort((a,b)=>a.seq-b.seq).map(({seq,table,from,to,on_delete,on_update,match})=>[seq,table,from,to,on_delete,on_update,match]))).sort();
const indexSql = async (db:DbClient,index:Index) => {
  const row=await db.queryOne<{sql:string}>("SELECT sql FROM sqlite_master WHERE type=\x27index\x27 AND name=?",[index.name]);
  return row?.sql??"";
};
// PRAGMA index_xinfo 对表达式仅返回 cid=-2，必须另外比较实际表达式及 WHERE。
const indexSignature = async (db:DbClient,index:Index) => {
  const columns=await indexColumns(db,index.name);
  if(index.partial||columns.some(c=>c[0]===null)){
    const sql=await indexSql(db,index);
    const body=sql.slice(sql.indexOf("("));
    return JSON.stringify([columns,body.match(/\x27(?:\x27\x27|[^\x27])*\x27|[a-zA-Z_][a-zA-Z_0-9]*|[^\s]/g)?.map(t=>t.startsWith("\x27")?t:t.toLowerCase()).join(" ")??""]);
  }
  return JSON.stringify(columns);
};

/** 用隔离内存库生成 SQLite 方言的标准结构，不使用 MySQL 表描述冒充 SQLite 校验。 */
export async function verifySqliteCatalog(db: DbClient): Promise<SchemaReport> {
  const start = Date.now();
  const raw = new DatabaseSync(":memory:");
  const reference = new SqliteClient(raw);
  try {
    const { initSchema }: typeof import("../appDb") = require("../appDb");
    const { initializeSqliteSchemaMetadata }: typeof import("./runner") = require("./runner");
    raw.exec("PRAGMA foreign_keys=ON");
    initSchema(raw);
    await initializeSqliteSchemaMetadata(reference);
    const expected = await tableList(reference);
    const actual = await tableList(db);
    const issues: SchemaIssue[] = [];
    const add = (table: string, object: string, code: string, detail: string, severity: SchemaIssue["severity"]="error") => issues.push({table,object,code,detail,severity});
    for (const table of expected) {
      if (!actual.some(x=>x.name===table.name)) { add(table.name,table.name,"MISSING_TABLE","缺少业务表"); continue; }
      const ec = await columnsFor(reference, table.name), ac = await columnsFor(db, table.name);
      for (const col of ec) {
        const c = ac.find(x=>x.name===col.name);
        if (!c) { add(table.name,col.name,"MISSING_COLUMN","缺少字段"); continue; }
        if (c.type.toUpperCase()!==col.type.toUpperCase() || c.pk!==col.pk || c.hidden!==col.hidden || (!col.pk && c.notnull!==col.notnull) || defaults(c.dflt_value)!==defaults(col.dflt_value)) add(table.name,col.name,"COLUMN_MISMATCH","字段类型、默认值或约束不匹配");
      }
      for (const c of ac.filter(x=>!ec.some(e=>e.name===x.name))) {
        if (table.name==="schema_migrations" && ["validation_revision","verified_at","verified_fingerprint"].includes(c.name)) continue;
        add(table.name,c.name,"EXTRA_COLUMN","存在额外字段",c.notnull&&!c.pk&&!c.hidden&&c.dflt_value===null?"error":"warning");
      }
      const ei = await indexesFor(reference,table.name), ai = await indexesFor(db,table.name);
      const matchedIndexes=new Set<string>();
      for (const index of ei) {
        const signature=await indexSignature(reference,index);
        let found = false;
        for (const candidate of ai.filter(x=>!matchedIndexes.has(x.name)&&x.unique===index.unique&&x.partial===index.partial&&(index.origin!=="c"||x.name===index.name)).sort((a,b)=>Number(b.name===index.name)-Number(a.name===index.name))) {
          if (await indexSignature(db,candidate)===signature) { found=true;matchedIndexes.add(candidate.name);break; }
        }
        if (!found) add(table.name,index.name,"INDEX_MISMATCH","索引缺失或定义不匹配");
      }
      for(const index of ai)if(index.unique&&!matchedIndexes.has(index.name))add(table.name,index.name,"EXTRA_UNIQUE_INDEX","存在未登记的唯一约束");
      const fk = (c:DbClient) => c.query<Foreign>("PRAGMA foreign_key_list("+q(table.name)+")");
      if (JSON.stringify(foreignSignature(await fk(reference)))!==JSON.stringify(foreignSignature(await fk(db)))) add(table.name,table.name,"FOREIGN_KEY_MISMATCH","外键定义不匹配");
    }
    for (const table of actual.filter(x=>!expected.some(e=>e.name===x.name))) add(table.name,table.name,"EXTRA_TABLE","存在历史或扩展表","warning");
    return { passed: !issues.some(i=>i.severity==="error"), checkedTables:expected.length, issues, durationMs:Date.now()-start };
  } finally { await reference.close(); }
}
