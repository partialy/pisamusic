import { DatabaseSync } from "node:sqlite";
import { CLIENT_LOG_CATEGORIES, type ClientLogCategory, type ClientLogEvent, type ClientLogPage, type ClientLogQuery } from "../../src/types/clientLogs";
import { type DiagnosticPolicy,canUpload,levelRank } from "./policy";
type StoredRow={event_id:string;body:string;uploaded:number};
export class ClientLogRepository {
 private db:DatabaseSync;
 constructor(file:string){
  this.db=new DatabaseSync(file);
  this.db.exec("PRAGMA auto_vacuum=INCREMENTAL; PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA busy_timeout=1000; CREATE TABLE IF NOT EXISTS events(event_id TEXT PRIMARY KEY,scope TEXT NOT NULL,category TEXT NOT NULL,level INTEGER NOT NULL,occurred_at INTEGER NOT NULL,body TEXT NOT NULL,uploaded INTEGER NOT NULL DEFAULT 0,rejected_revision INTEGER NOT NULL DEFAULT -1); CREATE INDEX IF NOT EXISTS idx_events_scope ON events(scope,uploaded,occurred_at); CREATE INDEX IF NOT EXISTS idx_events_trace ON events(scope,json_extract(body,'$.traceId'),occurred_at); CREATE TABLE IF NOT EXISTS diagnostic_meta(key TEXT PRIMARY KEY); CREATE TABLE IF NOT EXISTS budget(scope TEXT NOT NULL,day TEXT NOT NULL,events INTEGER NOT NULL,bytes INTEGER NOT NULL,PRIMARY KEY(scope,day));");
 }
 close(){this.db.close();}
 hasMigration(key:string){return !!this.db.prepare("SELECT 1 FROM diagnostic_meta WHERE key=?").get(key);}
 completeMigration(key:string){this.db.prepare("INSERT OR IGNORE INTO diagnostic_meta(key) VALUES(?)").run(key);}
 hasLegacyNetwork(id:string){return !!this.db.prepare("SELECT 1 FROM events WHERE event_id=? OR json_extract(json_extract(body,'$.payloadJson'),'$.legacyLogId')=? LIMIT 1").get(id,id);}
 traceScope(id:string){const rows=this.db.prepare("SELECT DISTINCT scope FROM events WHERE json_extract(body,'$.traceId')=? LIMIT 2").all(id) as {scope:string}[];return rows.length===1?rows[0].scope:null;}
 hasTrace(id:string){return !!this.db.prepare("SELECT 1 FROM events WHERE json_extract(body,'$.traceId')=? LIMIT 1").get(id);}
 insertDurable(scope:string,events:ClientLogEvent[]){this.db.exec("PRAGMA synchronous=FULL");try{this.insert(scope,events);}finally{this.db.exec("PRAGMA synchronous=NORMAL");}}
 insert(scope:string,events:ClientLogEvent[]){
  const stmt=this.db.prepare("INSERT OR IGNORE INTO events(event_id,scope,category,level,occurred_at,body) VALUES(?,?,?,?,?,?)");
  this.db.exec("BEGIN IMMEDIATE");try{for(const e of events)stmt.run(e.eventId,scope,e.category,levelRank[e.level],e.occurredAt,JSON.stringify(e));this.db.exec("COMMIT");}catch(error){this.db.exec("ROLLBACK");throw error;}
 }
 stats(scope:string,traceId?:string){const row=this.db.prepare("SELECT COUNT(*) AS total, COALESCE(SUM(CASE WHEN uploaded=0 THEN 1 ELSE 0 END),0) AS pending, COALESCE(SUM(length(CAST(body AS BLOB))+256),0) AS usedBytes FROM events WHERE scope=?"+(traceId?" AND json_extract(body,'$.traceId')=?":"")).get(...(traceId?[scope,traceId]:[scope])) as {total:number;pending:number;usedBytes:number};return row;}
 list(scope:string,category:ClientLogCategory|undefined,offset:number,limit:number,query:ClientLogQuery={}):ClientLogPage{
  const clauses=["scope=?"],args:(string|number)[]=[scope];
  if(category&&CLIENT_LOG_CATEGORIES.includes(category)){clauses.push("category=?");args.push(category);}
  if(query.level&&Object.hasOwn(levelRank,query.level)){clauses.push("level=?");args.push(levelRank[query.level]);}
  if(query.traceId){clauses.push("json_extract(body,'$.traceId')=?");args.push(query.traceId);}
  if(query.keyword){clauses.push("instr(lower(body),lower(?))>0");args.push(query.keyword);}
  const where=clauses.join(" AND ");
  const total=Number(this.db.prepare("SELECT COUNT(*) AS n FROM events WHERE "+where).get(...args)?.n||0);
  const rows=this.db.prepare("SELECT event_id,body,uploaded FROM events WHERE "+where+" ORDER BY occurred_at DESC,event_id LIMIT ? OFFSET ?").all(...args,limit,offset) as StoredRow[];
  return {list:rows.map(r=>({...JSON.parse(r.body) as ClientLogEvent,uploaded:r.uploaded===1})),total,offset,limit,hasMore:offset+rows.length<total};
 }
 detail(scope:string,eventId:string){
  const row=this.db.prepare("SELECT event_id,body,uploaded FROM events WHERE scope=? AND event_id=?").get(scope,eventId) as StoredRow|undefined;
  return row?{...JSON.parse(row.body) as ClientLogEvent,uploaded:row.uploaded===1}:null;
 }
 eligible(scope:string,p:DiagnosticPolicy,mode:"manual"|"auto",now=Date.now(),includeUploaded=false,traceId?:string):ClientLogEvent[]{
  const args:(string|number)[]=[scope];if(mode==="auto")args.push(p.revision);if(traceId)args.push(traceId);
  const rows=this.db.prepare("SELECT event_id,body,uploaded FROM events WHERE scope=? "+(includeUploaded?"":"AND uploaded=0 ") +(mode==="auto"?"AND rejected_revision<>? ":"")+(traceId?"AND json_extract(body,'$.traceId')=? ":"")+"ORDER BY occurred_at DESC LIMIT 3000").all(...args) as StoredRow[];
  return rows.map(r=>JSON.parse(r.body) as ClientLogEvent).filter(e=>canUpload(p,e.category,e.level,mode,now));
 }
 markUploaded(scope:string,ids:string[]){const stmt=this.db.prepare("UPDATE events SET uploaded=1 WHERE scope=? AND event_id=?");for(const id of ids)stmt.run(scope,id);}
 markTraceUploaded(scope:string,traceId:string){this.db.prepare("UPDATE events SET uploaded=1 WHERE scope=? AND json_extract(body,'$.traceId')=?").run(scope,traceId);}
 markRejected(scope:string,ids:string[],revision:number){const stmt=this.db.prepare("UPDATE events SET rejected_revision=? WHERE scope=? AND event_id=?");for(const id of ids)stmt.run(revision,scope,id);}
 usage(scope:string,day:string){return this.db.prepare("SELECT events,bytes FROM budget WHERE scope=? AND day=?").get(scope,day) as {events:number;bytes:number}|undefined;}
 charge(scope:string,day:string,events:number,bytes:number){this.db.prepare("INSERT INTO budget(scope,day,events,bytes) VALUES(?,?,?,?) ON CONFLICT(scope,day) DO UPDATE SET events=events+excluded.events,bytes=bytes+excluded.bytes").run(scope,day,events,bytes);}
 clearAll() {
  const tables = this.db.prepare("SELECT name FROM sqlite_schema WHERE type='table' AND name NOT LIKE 'sqlite_%'").all() as {name:string}[];
  this.db.exec("BEGIN IMMEDIATE");
  try {
   for (const {name} of tables) {
    if (!/^[a-zA-Z0-9_]+$/.test(name)) throw new Error("诊断表名无效");
    this.db.prepare(`DELETE FROM "${name}"`).run();
    if (Number(this.db.prepare(`SELECT COUNT(*) AS count FROM "${name}"`).get()?.count) !== 0) throw new Error("诊断表清理失败");
   }
   this.db.exec("COMMIT");
  } catch(error) {
   this.db.exec("ROLLBACK");
   throw error;
  }
  this.db.exec("PRAGMA wal_checkpoint(TRUNCATE); PRAGMA incremental_vacuum(128)");
 }
 prune(p:DiagnosticPolicy,now=Date.now()){
  const day=86400000;
  const stmt=this.db.prepare("DELETE FROM events WHERE category=? AND ((level<40 AND occurred_at<?) OR (level>=40 AND occurred_at<?))");
  for(const c of CLIENT_LOG_CATEGORIES)stmt.run(c,now-p.modules[c].localRetentionDays*day,now-p.localStorage.errorRetentionDays*day);
  this.db.prepare("DELETE FROM budget WHERE day<?").run(new Date(now-3*day).toISOString().slice(0,10));
  // 按序列化字节的软上限保留错误，优先清理已上报、低级别和最旧记录。
  const limit=p.localStorage.softLimitMiB*1024*1024;
  let used=Number(this.db.prepare("SELECT COALESCE(SUM(length(CAST(body AS BLOB))+256),0) AS n FROM events").get()?.n||0);
  while(used>limit){const rows=this.db.prepare("SELECT event_id,length(CAST(body AS BLOB))+256 AS n FROM events ORDER BY uploaded DESC,level ASC,occurred_at ASC LIMIT 200").all() as {event_id:string;n:number}[];if(!rows.length)break;const del=this.db.prepare("DELETE FROM events WHERE event_id=?");for(const row of rows){del.run(row.event_id);used-=row.n;}}
  this.db.exec("PRAGMA wal_checkpoint(TRUNCATE); PRAGMA incremental_vacuum(128)");
 }
}