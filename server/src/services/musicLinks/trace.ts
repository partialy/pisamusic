import { trackBusinessRequest } from "../../operations/maintenance";
import { randomUUID } from "node:crypto";
import { finishMusicLinkLog, insertMusicLinkLog, type LinkLogRow, type LinkLogStatus } from "../../db/musicLinkLogStore";
import { MusicLinkError } from "./types";

type TraceValue = string | number | boolean | null | string[];
export type LinkTraceEvent = { type: string; at: number; data: Record<string, TraceValue> };
const MAX_JSON = 64 * 1024;
const MAX_EVENTS = 100;
let writeFailures = 0;
const activeLogIds=new Set<string>();
export function activeMusicLinkLogIds(): ReadonlySet<string> { return activeLogIds; }
let lastWriteFailure = 0;
const bounded = (s: string, n: number) => Array.from(s).slice(0,n).join("");
export function musicLinkLogWriteFailures() { return writeFailures; }
function writeFailed() {
  writeFailures++;
  if (Date.now() - lastWriteFailure >= 60_000) {
    lastWriteFailure = Date.now();
    console.warn("[music-link-log] 日志写入失败，部分记录可能缺失");
  }
}
export function safeLogText(raw: unknown, max = 2048) {
  if (typeof raw !== "string") return null;
  return bounded(raw.replace(/[\u0000-\u001f\u007f]/g, " "), max);
}
export function safeLogId(raw: unknown, max: number) {
  return typeof raw === "string" && /^[A-Za-z0-9_:+|=./-]+$/.test(raw) ? bounded(raw,max) : null;
}
export function sanitizeLinkResponse(value: unknown, depth=0): unknown {
  if (depth > 12) return "[深度截断]";
  if (value === null || typeof value === "number" || typeof value === "boolean" || typeof value === "string") return value;
  if (Array.isArray(value)) return value.map(item=>sanitizeLinkResponse(item,depth+1));
  if (!value || typeof value !== "object") return null;
  const out: Record<string,unknown> = {};
  for (const [key, item] of Object.entries(value)) out[key]=sanitizeLinkResponse(item,depth+1);
  return out;
}
function boundedJson(value: unknown): string {
  const json=JSON.stringify(value);
  return Buffer.byteLength(json,"utf8") <= MAX_JSON ? json : JSON.stringify({ truncated:true, reason:"超过日志存储上限" });
}
function isResponseEnvelope(value: unknown): value is { req: unknown; res: unknown } {
  if (!value || typeof value !== "object" || Array.isArray(value)) return false;
  const keys = Object.keys(value);
  return keys.length === 2 && keys.includes("req") && keys.includes("res");
}
export type LinkResponseCaptureMeta = {
  method?: string;
  params?: unknown;
  upstreamStatus?: number | null;
  upstreamRequestId?: string | null;
  clientInput?: unknown;
};

function boundedResponseEnvelope(body: unknown, req?: string, meta?: LinkResponseCaptureMeta): string {
  const hasMeta = Boolean(
    meta && (meta.method || meta.params !== undefined || meta.upstreamStatus != null || meta.upstreamRequestId || meta.clientInput !== undefined),
  );
  if (req === undefined && !hasMeta) return boundedJson(body);
  const envelope: Record<string, unknown> = {};
  if (req !== undefined) envelope.req = req;
  if (meta?.method) envelope.method = meta.method;
  if (meta?.params !== undefined) envelope.params = meta.params;
  if (meta?.upstreamStatus != null) envelope.upstreamStatus = meta.upstreamStatus;
  if (meta?.upstreamRequestId) envelope.upstreamRequestId = meta.upstreamRequestId;
  if (meta?.clientInput !== undefined) envelope.clientInput = meta.clientInput;
  envelope.res = body;
  const json = JSON.stringify(envelope);
  if (Buffer.byteLength(json, "utf8") <= MAX_JSON) return json;
  return boundedJson({ ...envelope, res: { truncated: true, reason: "超过日志存储上限" } });
}
export function sanitizeStoredResponseJson(raw: string | null): string | null {
  return raw ?? null;
}
export class LinkOperationTrace {
  readonly id = randomUUID();
  readonly events: LinkTraceEvent[] = [];
  readonly credentialIds: string[] = [];
  cacheHitNoCredential = false;
  cacheStatus: string | null = null;
  url: string | null = null;
  response: string | null = null;
  errorStage: string | null = null;
  errorCode: string | null = null;
  truncated = false;
  add(type: string, data: Record<string, TraceValue> = {}) {
    if (this.events.length >= MAX_EVENTS) { this.truncated=true; return; }
    const event={type,at:Date.now(),data};
    if (Buffer.byteLength(JSON.stringify([...this.events,event]),"utf8") > MAX_JSON-1024) { this.truncated=true; return; }
    this.events.push(event);
  }
  recordCredential(id: string | null | undefined) {
    const token = typeof id === "string" && id.trim() ? id.trim() : "anonymous";
    if (this.credentialIds[this.credentialIds.length - 1] !== token) {
      this.credentialIds.push(token);
    }
  }
  credentialSummary(): string | null {
    if (this.credentialIds.length) return bounded(this.credentialIds.join(","), 512);
    if (this.cacheHitNoCredential) return "no";
    return null;
  }
  captureResponse(body: unknown, req?: string, meta?: LinkResponseCaptureMeta) {
    this.response = boundedResponseEnvelope(body, req, meta);
  }
}
export class MusicLinkTrace {
  readonly id: string;
  readonly row: LinkLogRow;
  private events: LinkTraceEvent[] = [];
  private truncated = false;
  private finished = false;
  private inserted = false;
  private release: (()=>void) | undefined;
  private stage = "request";
  private failureCode: string | null = null;
  private clientInput: unknown = undefined;
  constructor(source: unknown, purpose: string, ip: string, deviceKind: string | null = null, id?: string) {
    this.id = id && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id) ? id : randomUUID();
    this.row={id:this.id,created_at:Date.now(),completed_at:null,duration_ms:null,user_id:null,device_id:null,
      device_kind:deviceKind,client_ip:safeLogText(ip,128),source:safeLogId(source,32),song_id:null,purpose,
      requested_quality:null,effective_quality:null,cache_status:null,cache_hit:null,cache_key:null,operation_id:null,status:"processing",
      http_status:null,error_stage:null,error_code:null,error_message:null,media_url:null,trace_json:null,response_json:null,credential_id:null};
  }
  setClientInput(input: unknown) {
    this.clientInput = input;
  }
  async begin() {
    this.release=trackBusinessRequest(); activeLogIds.add(this.id);
    try { await insertMusicLinkLog(this.row); this.inserted=true; } catch { writeFailed(); }
  }
  add(type: string, data: Record<string,TraceValue> = {}) {
    if (this.events.length >= MAX_EVENTS) { this.truncated=true; return; }
    const event={type,at:Date.now(),data};
    if (Buffer.byteLength(JSON.stringify([...this.events,event]),"utf8")>MAX_JSON-1024) { this.truncated=true; return; }
    this.events.push(event);
  }
  setStage(stage: string) { this.stage=stage; this.failureCode=null; }
  identify(userId: string | null, deviceId: string | null, kind: string | null) {
    this.row.user_id=safeLogId(userId,32);
    this.row.device_id=safeLogId(deviceId,36);
    this.row.device_kind=kind;
    this.add("identity",{userId:this.row.user_id,deviceId:this.row.device_id,deviceKind:kind});
  }
  song(id: string, requestedQuality: string | null) {
    this.row.song_id=safeLogId(id,255); this.row.requested_quality=safeLogId(requestedQuality,64);
  }
  effective(key: string | null) {
    this.row.effective_quality=safeLogId(key,64);
    this.add("quality",{requested:this.row.requested_quality,effective:this.row.effective_quality});
  }
  operation(op: LinkOperationTrace, key: string, joined: boolean) {
    this.row.operation_id=op.id; this.row.cache_key=key; this.row.cache_hit=0;
    this.row.cache_status=joined?"coalesced":op.cacheStatus;
    this.row.media_url=op.url; this.row.response_json=op.response;
    const opCred = op.credentialSummary();
    if (opCred) {
      if (opCred === "no") {
        if (!this.row.credential_id) this.row.credential_id = "no";
      } else if (!this.row.credential_id || this.row.credential_id === "no") {
        this.row.credential_id = opCred;
      } else {
        const merged = this.row.credential_id.split(",").filter(Boolean);
        for (const token of opCred.split(",").filter(Boolean)) {
          if (merged[merged.length - 1] !== token) merged.push(token);
        }
        this.row.credential_id = bounded(merged.join(","), 512);
      }
    }
    this.add("operation",{operationId:op.id,cacheKey:key,joined,cacheStatus:op.cacheStatus});
    for (const event of op.events) {
      if (this.events.length >= MAX_EVENTS || Buffer.byteLength(JSON.stringify([...this.events,event]),"utf8")>MAX_JSON-1024) { this.truncated=true; break; }
      this.events.push(event);
    }
    this.truncated ||= op.truncated;
    if (op.errorStage) { this.stage=op.errorStage; this.failureCode=op.errorCode; }
  }
  remoteSnapshot(): LinkLogRow {
    return {...this.row,trace_json:boundedJson({events:this.events,truncated:this.truncated}),error_stage:this.stage,error_code:this.failureCode};
  }
  mergeRemote(row: LinkLogRow) {
    this.row.operation_id=row.operation_id;this.row.cache_key=row.cache_key;this.row.cache_hit=row.cache_hit;this.row.cache_status=row.cache_status;
    this.row.media_url=row.media_url;this.row.response_json=row.response_json;
    if (row.credential_id) this.row.credential_id = row.credential_id;
    if(row.error_stage)this.setStage(row.error_stage);
    this.failureCode=row.error_code;
    try {
      const decoded=JSON.parse(row.trace_json||"{}");
      if(Array.isArray(decoded.events))for(const event of decoded.events.slice(0,MAX_EVENTS))if(typeof event.type==="string"&&event.data&&typeof event.data==="object")this.add(event.type,event.data);
      this.truncated ||= Boolean(decoded.truncated);
    }catch {}
  }
  captureResponse(body: unknown, req?: string, meta?: LinkResponseCaptureMeta) {
    this.row.response_json = boundedResponseEnvelope(body, req, meta);
  }
  error(error: unknown) {
    this.row.error_message=error instanceof Error ? safeLogText(error.message) : safeLogText(String(error)) ?? "取链处理异常";
    this.row.error_stage=this.stage;
    this.row.error_code=this.failureCode;
    this.add("error",{stage:this.stage,code:this.failureCode,message:this.row.error_message});
  }
  async finish(status: LinkLogStatus, httpStatus: number | null, message?: string) {
    if (this.finished) return;
    this.finished=true;
    this.row.status=status; this.row.http_status=httpStatus;
    this.row.completed_at=Date.now(); this.row.duration_ms=Math.max(0,this.row.completed_at-this.row.created_at);
    if (status!=="success") {
      this.row.error_stage??=this.stage; this.row.error_code??=this.failureCode;
      this.row.error_message??=safeLogText(message??"取链未成功");
    } else { this.row.error_stage=null; this.row.error_code=null; this.row.error_message=null; }
    if (this.clientInput !== undefined) {
      if (!this.row.response_json) {
        this.row.response_json = boundedResponseEnvelope(null, undefined, { clientInput: this.clientInput });
      } else {
        try {
          const parsed = JSON.parse(this.row.response_json);
          if (parsed && typeof parsed === "object" && !Array.isArray(parsed) && parsed.clientInput === undefined) {
            const merged = { ...parsed, clientInput: this.clientInput };
            const json = JSON.stringify(merged);
            if (Buffer.byteLength(json, "utf8") <= MAX_JSON) this.row.response_json = json;
          }
        } catch {
          // 保留原 response_json
        }
      }
    }
    this.add("finish",{status,httpStatus,durationMs:this.row.duration_ms});
    this.row.trace_json=boundedJson({events:this.events,truncated:this.truncated});
    try { if (this.inserted) await finishMusicLinkLog(this.row); } catch { writeFailed(); } finally { activeLogIds.delete(this.id); this.release?.(); }
  }
}
