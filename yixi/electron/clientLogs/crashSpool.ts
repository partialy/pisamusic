import { randomUUID } from "node:crypto";
import { closeSync, fsyncSync, mkdirSync, openSync, readdirSync, readFileSync, renameSync, rmSync, statSync, writeFileSync } from "node:fs";
import path from "node:path";
import { createDiagnosticEvent } from "./capture";
import type { ClientLogEvent } from "../../src/types/clientLogs";

type CrashKind = "main_error" | "renderer_error";
type Record = { id: string; scope: string; occurredAt: number; kind: CrashKind };
const UUID = /^[a-f0-9-]{36}$/i;
const SCOPE = /^(guest|account:[a-f0-9]{64})$/;
const MAX_FILES = 20;
const MAX_BYTES = 16384;

/** Only fixed technical fields: never serialize an Error, stack, URL or renderer details. */
export class CrashSpool {
  private readonly directory:string;
  constructor(directory: string) {this.directory=directory;}
  private files() {
    return readdirSync(this.directory).filter(name => /^\d{13}_[a-f0-9-]{36}\.json$/i.test(name)).sort();
  }
  write(kind: CrashKind, scope: string): boolean {
    let temp = "";
    try {
      mkdirSync(this.directory, {recursive:true,mode:0o700});
      const record: Record = { id: randomUUID(), scope: SCOPE.test(scope)?scope:"guest", occurredAt:Date.now(), kind };
      const target = path.join(this.directory, `${record.occurredAt}_${record.id}.json`);
      temp = target + ".tmp";
      const fd = openSync(temp,"wx",0o600);
      try { writeFileSync(fd, JSON.stringify(record)); fsyncSync(fd); } finally { closeSync(fd); }
      renameSync(temp,target);
      const files=this.files();
      for (const name of files.slice(0,Math.max(0,files.length-MAX_FILES))) rmSync(path.join(this.directory,name),{force:true});
      return true;
    } catch { return false; }
    finally { if(temp)try{rmSync(temp,{force:true});}catch{} }
  }
  clear() {
    mkdirSync(this.directory, {recursive:true,mode:0o700});
    for (const name of readdirSync(this.directory)) {
      if (/^\d{13}_[a-f0-9-]{36}[.]json(?:[.]tmp)?$/i.test(name)) rmSync(path.join(this.directory,name),{force:true});
    }
    if (this.files().length !== 0) throw new Error("崩溃暂存清理失败");
  }

  importPending(insert: (scope:string, events:ClientLogEvent[])=>void) {
    mkdirSync(this.directory,{recursive:true,mode:0o700});
    for(const name of this.files()) {
      const file=path.join(this.directory,name);
      let record:Record;
      try {
        const info=statSync(file);
        if(!info.isFile()||info.size>MAX_BYTES) throw new Error("invalid spool");
        record=JSON.parse(readFileSync(file,"utf8"));
        if(!UUID.test(record.id)||!SCOPE.test(record.scope)||!Number.isSafeInteger(record.occurredAt)
          || name!==`${record.occurredAt}_${record.id}.json`
          || !["main_error","renderer_error"].includes(record.kind)) throw new Error("invalid spool");
      } catch { try{rmSync(file,{force:true});}catch{} continue; }
      const event:ClientLogEvent={...createDiagnosticEvent(record.kind,"failed"),eventId:record.id,
        traceId:record.id,occurredAt:record.occurredAt,elapsedMs:0,sessionId:null,spanId:null,level:"FATAL"};
      // Delete only after synchronous SQLite transaction committed. Stable ID makes retry safe.
      try{insert(record.scope,[event]);rmSync(file,{force:true});}catch{/* retry next startup */}
    }
  }
}
