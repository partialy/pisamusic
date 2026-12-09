export const CLIENT_LOG_CATEGORIES = ["playback","download","search","network","source_match","crash","system","webview"] as const;
export type ClientLogCategory = typeof CLIENT_LOG_CATEGORIES[number];
export type ClientLogLevel = "INFO" | "WARN" | "ERROR" | "FATAL";
export type ClientLogEvent = {
 eventId:string; traceId:string|null; spanId:string|null; parentSpanId:string|null; sessionId:string|null;
 occurredAt:number; elapsedMs:number; category:ClientLogCategory; level:ClientLogLevel;
 eventName:string; outcome:string|null; source:string|null; durationMs:number|null; errorCode:string|null;
 message:string; payloadJson:string; schemaVersion:1;
};
export type ClientLogRow = ClientLogEvent & {uploaded:boolean};
export type ClientLogStats = {total:number;pending:number;eligible:number;manualEnabled:boolean;autoEnabled:boolean;policyRevision:number;loggedIn:boolean;usedBytes:number;diskBytes:number};
export type ClientLogUploadResult = {batchId:string|null;acceptedCount:number;duplicateCount:number;rejectedCount:number;remainingCount:number};
export type ClientLogQuery = {legacy?:boolean;category?:ClientLogCategory;level?:ClientLogLevel;traceId?:string;keyword?:string;offset?:number;limit?:number};
export type ClientLogPage = {list:ClientLogRow[];total:number;offset:number;limit:number;hasMore:boolean};