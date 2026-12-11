import type { DbClient } from "../db/core/types";
import { getAppDb, CREATE_SQL } from "../db/appDb";
import { APP_SHARE_TRACKING_SQL } from "../db/appShareTrackingSchema";
import { readLatestLedger, hasTrustedBaseline, startupValidationMode, VALIDATION_REVISION, type SchemaLedgerRow } from "../db/schema/ledger";
import { SCHEMA_VERSION } from "../db/schema/version";
import { schemaVersionName } from "../db/schema/migrationNames";
import { mysqlExpectedFingerprint } from "../db/schema/validator";
import { sqliteExpectedFingerprint } from "../db/schema/sqliteBaseline";

export const schemaVersions = () => Array.from({length:SCHEMA_VERSION},(_,i)=>({version:i+1,name:schemaVersionName(i+1)}));
export const expectedSchemaFingerprint = (db: DbClient) => db.dialect === "mysql" ? mysqlExpectedFingerprint : sqliteExpectedFingerprint(CREATE_SQL,APP_SHARE_TRACKING_SQL);

import { lastSchemaAdmission } from "../db/schema/admissionTelemetry";

export async function schemaStatus(db: DbClient=getAppDb()) {
  const admission=lastSchemaAdmission();
  const latest=await readLatestLedger(db);
  let marker:{transfer_status:string}|null=null;
  if(latest)try{marker=await db.queryOne<{transfer_status:string}>("SELECT transfer_status FROM app_installation WHERE id=1");}catch(error){
    const e=error as {code?:string;message?:string};
    if(e.code!=="ER_NO_SUCH_TABLE"&&!(db.dialect==="sqlite"&&e.code==="ERR_SQLITE_ERROR"&&/no such table: app_installation$/.test(e.message??"")))throw error;
  }
  const unresolved=latest ? !!await db.queryOne("SELECT version FROM schema_migrations WHERE status IS NULL OR status <> 'applied' LIMIT 1") : false;
  const databaseVersion=latest?Number(latest.version):null;
  return {dialect:db.dialect,engineVersion:2,validationRevision:VALIDATION_REVISION,codeVersion:SCHEMA_VERSION,databaseVersion,
    ledgerStatus:latest?.status??null,transferStatus:marker?.transfer_status??null,unresolved,
    trusted:!unresolved&&marker?.transfer_status==="ready"&&hasTrustedBaseline(latest,expectedSchemaFingerprint(db)),
    verifiedAt:latest?.verified_at??null,configuredMode:startupValidationMode(),
    pendingVersions: schemaVersions().filter(v=>v.version>(databaseVersion??0)||(v.version===databaseVersion&&latest?.status!=="applied")),
    lastAdmission:admission?.dialect===db.dialect?admission:undefined};
}
type HistoryRow = SchemaLedgerRow & {error_code?:string|null};
function historyItem(row: HistoryRow) {
  const version=Number(row.version),start=Number(row.started_at),end=row.completed_at==null?null:Number(row.completed_at);
  return {version,name:schemaVersionName(version),status:row.status,startedAt:start,completedAt:end,durationMs:end===null?null:Math.max(0,end-start),verifiedAt:row.verified_at??null,
    fingerprint:row.fingerprint,errorCode:row.error_code&&/^[A-Z0-9_]+$/.test(row.error_code)?row.error_code:null};
}
export async function schemaHistory(offset:number,limit:number,db:DbClient=getAppDb()) {
  const total=Number((await db.queryOne<{n:number}>("SELECT COUNT(*) AS n FROM schema_migrations"))?.n??0);
  const rows=await db.query<HistoryRow>("SELECT * FROM schema_migrations ORDER BY version DESC LIMIT ? OFFSET ?",[limit,offset]);
  return {list:rows.map(historyItem),total,offset,limit,hasMore:offset+rows.length<total};
}
export async function schemaHistoryDetail(version:number,db:DbClient=getAppDb()) {
  const row=await db.queryOne<HistoryRow>("SELECT * FROM schema_migrations WHERE version=?",[version]);
  return row?historyItem(row):null;
}
