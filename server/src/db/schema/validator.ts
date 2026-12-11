import { createHash } from "node:crypto";
import type { DbClient } from "../core/types";
import { DatabaseError } from "../core/types";
import { MYSQL_TABLES } from "./mysql/tables";
import { MYSQL_ARCHIVE_TABLES } from "./mysql/archives";
import type { SchemaTable } from "./types";
import { schemaFingerprint } from "./version";
import { VALIDATION_REVISION } from "./ledger";

export const mysqlExpectedFingerprint = createHash("sha256").update("mysql:" + VALIDATION_REVISION + ":" + schemaFingerprint).digest("hex");

type Column = { tableName: string; name: string; type: string; nullable: string; extra: string; defaultValue: string | number | null; generation: string };
type Index = { tableName: string; name: string; column: string; position: number; nonUnique: number; prefix: number | null };
type Foreign = { tableName: string; name: string; column: string; refTable: string; refColumn: string; position: number; deleteRule: string; updateRule: string };
const normalize = (s: string) => s.toLowerCase().replace(/\b(bigint|int|integer|tinyint|smallint|mediumint)\(\d+\)/g, "$1").replace(/\binteger\b/g, "int").replace(/\s+/g, " ").trim();
const fields = (s: string) => [...s.matchAll(/`([^`]+)`/g)].map(m => m[1]);
const rule = (s: string) => s.replace("RESTRICT", "NO ACTION");

/** 拆分顶层列定义，不误拆字符串、类型参数、生成表达式。 */
export function mysqlDdlDefinitions(ddl: string): string[] {
  const body=ddl.slice(ddl.indexOf("(")+1,ddl.lastIndexOf(")"));
  const items:string[]=[];
  let start=0,depth=0,quote="";
  for(let i=0;i<body.length;i++){
    const c=body[i];
    if(quote){
      if(c==="\\"&&quote!=="`"){i++;continue;}
      if(c===quote){if(body[i+1]===quote)i++;else quote="";}
    }else if(["'",'"',"`"].includes(c))quote=c;
    else if(c==="(")depth++;
    else if(c===")")depth--;
    else if(c===","&&depth===0){items.push(body.slice(start,i).trim());start=i+1;}
  }
  items.push(body.slice(start).trim());
  return items;
}
export function mysqlExpectedDefault(definition:string):string|null{
  const value=/\bDEFAULT\s+('(?:''|\\.|[^'])*'|NULL\b|[-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?)/i.exec(definition)?.[1];
  if(value===undefined||/^NULL$/i.test(value))return null;
  return value.startsWith("'")?value.slice(1,-1).replace(/''/g,"'"):value;
}
/** 兼容 MySQL 5.7 在目录中将简单的列 IS NULL 回显为 ISNULL(列)。 */
export function normalizeGeneratedExpression(value: string): string {
  const tokens = value.matchAll(/(?:_[a-z0-9]+)?'(?:''|\\.|[^'])*'|\bisnull\s*\(\s*(`?[a-z_][a-z_0-9]*`?)\s*\)|`(?:``|[^`])*`|[a-z_][a-z_0-9]*|<>|!=|[=<>]|\d+|[^\s()`]/gi);
  return [...tokens].map(([token, nullColumn]) => {
    if (nullColumn) return nullColumn.replace(/^`|`$/g, "").toLowerCase() + " is null";
    if (/^(?:_[a-z0-9]+)?'/i.test(token)) return token.replace(/^_[a-z0-9]+(?=')/i, "");
    return token.toLowerCase().replace(/^`|`$/g, "").replace(/^!=$/, "<>");
  }).join(" ");
}

const archiveDefinitions:SchemaTable[]=MYSQL_ARCHIVE_TABLES.map(archive=>({
  ...archive,primaryKey:["archive_row_id"],foreignSql:[],
  columns:[{name:"archive_row_id",type:"BIGINT UNSIGNED",nullable:false,autoIncrement:true},{name:"source_schema_sql",type:"LONGTEXT",nullable:false},{name:"source_row_json",type:"LONGTEXT",nullable:false}]
}));
const installationDefinition:SchemaTable={
  name:"app_installation",primaryKey:["id"],foreignSql:[],
  columns:[{name:"id",type:"INTEGER",nullable:false},{name:"installation_id",type:"VARCHAR(64)",nullable:false},{name:"initialized_at",type:"BIGINT",nullable:true},{name:"transfer_status",type:"VARCHAR(16)",nullable:false},{name:"transfer_task_id",type:"VARCHAR(191)",nullable:true},{name:"legacy_user_tokens",type:"INTEGER",nullable:false}],
  createSql:"CREATE TABLE app_installation (id INTEGER PRIMARY KEY, installation_id VARCHAR(64) NOT NULL, initialized_at BIGINT NULL, transfer_status VARCHAR(16) NOT NULL, transfer_task_id VARCHAR(191) NULL, legacy_user_tokens INTEGER NOT NULL DEFAULT 0)"
};
export const mysqlValidationDefinitions:readonly SchemaTable[]=[...MYSQL_TABLES,...archiveDefinitions,installationDefinition];
export interface SchemaIssue { table: string; object: string; code: string; detail: string; severity: "error" | "warning" }
export interface SchemaReport { passed: boolean; checkedTables: number; issues: SchemaIssue[]; durationMs: number }

/** 批量读取结构元数据；不读业务行，不将默认值、生成表达式回传给 Admin。 */
export async function verifyMysqlCatalog(db: DbClient, exactColumnTables?: ReadonlySet<string>): Promise<SchemaReport> {
  const start = Date.now();
  const tables = await db.query<{ name: string; engine: string }>("SELECT TABLE_NAME AS name,ENGINE AS engine FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_TYPE='BASE TABLE'");
  const columns = await db.query<Column>("SELECT TABLE_NAME AS tableName,COLUMN_NAME AS name,COLUMN_TYPE AS type,IS_NULLABLE AS nullable,EXTRA AS extra,COLUMN_DEFAULT AS defaultValue,GENERATION_EXPRESSION AS generation FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA=DATABASE()");
  const indexes = await db.query<Index>("SELECT TABLE_NAME AS tableName,INDEX_NAME AS name,COLUMN_NAME AS `column`,SEQ_IN_INDEX AS position,NON_UNIQUE AS nonUnique,SUB_PART AS prefix FROM INFORMATION_SCHEMA.STATISTICS WHERE TABLE_SCHEMA=DATABASE()");
  const foreign = await db.query<Foreign>("SELECT k.TABLE_NAME AS tableName,k.CONSTRAINT_NAME AS name,k.COLUMN_NAME AS `column`,k.REFERENCED_TABLE_NAME AS refTable,k.REFERENCED_COLUMN_NAME AS refColumn,k.ORDINAL_POSITION AS position,r.DELETE_RULE AS deleteRule,r.UPDATE_RULE AS updateRule FROM INFORMATION_SCHEMA.KEY_COLUMN_USAGE k JOIN INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS r ON r.CONSTRAINT_SCHEMA=k.CONSTRAINT_SCHEMA AND r.TABLE_NAME=k.TABLE_NAME AND r.CONSTRAINT_NAME=k.CONSTRAINT_NAME WHERE k.TABLE_SCHEMA=DATABASE() AND k.REFERENCED_TABLE_NAME IS NOT NULL");
  const issues: SchemaIssue[] = [];
  const add = (table: string, object: string, code: string, detail: string, severity: SchemaIssue["severity"] = "error") => issues.push({ table, object, code, detail, severity });
  for (const table of mysqlValidationDefinitions) {
    const actual = tables.find(t => t.name === table.name);
    if (!actual) { add(table.name, table.name, "MISSING_TABLE", "缺少业务或归档表"); continue; }
    if (actual.engine?.toLowerCase() !== "innodb") add(table.name, table.name, "ENGINE_MISMATCH", "存储引擎不是 InnoDB");
    const cols = columns.filter(c => c.tableName === table.name);
    const definitions=mysqlDdlDefinitions(table.createSql);
    for (const col of table.columns) {
      const c = cols.find(x => x.name === col.name);
      if (!c) { add(table.name, col.name, "MISSING_COLUMN", "缺少字段"); continue; }
      if (normalize(c.type) !== normalize(col.type) || (c.nullable === "YES") !== col.nullable) add(table.name, col.name, "COLUMN_MISMATCH", "字段类型或空值约束不匹配");
      const definition=definitions.find(d=>d.startsWith("`"+col.name+"` ")||d.startsWith(col.name+" "));
      if(!definition){add(table.name,col.name,"INVALID_DESCRIPTOR","字段定义无法解析");continue;}
      if (/auto_increment/i.test(c.extra) !== /\bAUTO_INCREMENT\b/i.test(definition)) add(table.name,col.name,"COLUMN_MISMATCH","自增约束不匹配");
      if ((c.defaultValue==null?null:String(c.defaultValue)) !== mysqlExpectedDefault(definition)) add(table.name,col.name,"DEFAULT_MISMATCH","字段默认值不匹配");
      const generated=/GENERATED\s+ALWAYS\s+AS\s*\((.*)\)\s+(STORED|VIRTUAL)\b/is.exec(definition);
      if (!!generated!==/generated/i.test(c.extra)||(generated&&(!new RegExp(generated[2],"i").test(c.extra)||normalizeGeneratedExpression(c.generation??"")!==normalizeGeneratedExpression(generated[1])))) add(table.name,col.name,"GENERATED_MISMATCH","生成列类型或表达式不匹配");
    }
    for (const c of cols.filter(x => !table.columns.some(col => col.name === x.name))) {
      const required = c.nullable === "NO" && c.defaultValue == null && !/auto_increment|generated/i.test(c.extra);
      add(table.name, c.name, "EXTRA_COLUMN", "存在额外字段", required || exactColumnTables?.has(table.name) ? "error" : "warning");
    }
    const expectedIndexes = [{ name: "PRIMARY", columns: [...table.primaryKey], unique: true },
      ...[...table.createSql.matchAll(/(UNIQUE KEY|KEY)\s+`([^`]+)`\s*\(([^)]+)\)/g)].map(m => ({ name: m[2], columns: fields(m[3]), unique: m[1] === "UNIQUE KEY" }))];
    for (const idx of expectedIndexes) {
      const actual = indexes.filter(x => x.tableName === table.name && x.name === idx.name).sort((a,b)=>Number(a.position)-Number(b.position));
      if (actual.length !== idx.columns.length || actual.some((x,i)=>x.column !== idx.columns[i] || Boolean(Number(x.nonUnique)) === idx.unique || x.prefix !== null)) add(table.name, idx.name, "INDEX_MISMATCH", "索引缺失或定义不匹配");
    }
    for(const idx of new Set(indexes.filter(i=>i.tableName===table.name&&Number(i.nonUnique)===0).map(i=>i.name))) {
      if(!expectedIndexes.some(i=>i.name===idx)) add(table.name,idx,"EXTRA_UNIQUE_INDEX","存在未登记的唯一约束，可能阻止业务写入");
    }
    if (table.name === "site_visit_records" && indexes.some(i => i.tableName === table.name && i.name === "ux_site_visit_day_visitor" && Number(i.nonUnique) !== 0)) {
      add(table.name, "ux_site_visit_day_visitor", "INDEX_MISMATCH", "旧 UV 索引尚未移除");
    }
    const expectedForeignNames=new Set<string>();
    for (const ddl of table.foreignSql) {
      const match = /CONSTRAINT\s+`([^`]+)`\s+FOREIGN KEY\s*\(([^)]+)\)\s+REFERENCES\s+`([^`]+)`\s*\(([^)]+)\)/i.exec(ddl);
      if (!match) { add(table.name, table.name, "INVALID_DESCRIPTOR", "外键描述无法解析"); continue; }
      expectedForeignNames.add(match[1]);
      const rows = foreign.filter(f=>f.tableName===table.name&&f.name===match[1]).sort((a,b)=>Number(a.position)-Number(b.position));
      const cols = fields(match[2]), refs = fields(match[4]);
      const del = rule(/ON DELETE (NO ACTION|RESTRICT|CASCADE|SET NULL)/i.exec(ddl)?.[1] ?? "NO ACTION");
      const upd = rule(/ON UPDATE (NO ACTION|RESTRICT|CASCADE|SET NULL)/i.exec(ddl)?.[1] ?? "NO ACTION");
      if (rows.length !== cols.length || rows.some((r,i)=>r.column!==cols[i]||r.refTable!==match[3]||r.refColumn!==refs[i]||rule(r.deleteRule)!==del||rule(r.updateRule)!==upd)) add(table.name,match[1],"FOREIGN_KEY_MISMATCH","外键缺失或定义不匹配");
    }
    for(const name of new Set(foreign.filter(f=>f.tableName===table.name).map(f=>f.name)))if(!expectedForeignNames.has(name))add(table.name,name,"EXTRA_FOREIGN_KEY","存在未登记的外键约束");
  }
  return { passed: !issues.some(i=>i.severity==="error"), checkedTables: mysqlValidationDefinitions.length, issues, durationMs: Date.now()-start };
}

export function assertReportPassed(report: SchemaReport): void {
  const error = report.issues.find(i=>i.severity==="error");
  if (error) throw new DatabaseError("DB_SCHEMA_VALIDATION_FAILED", error.table + "." + error.object + "：" + error.detail);
}
