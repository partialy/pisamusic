export const CLIENT_LOG_CATEGORIES = ["playback","download","search","network","source_match","crash","system","webview"] as const;
export type ClientLogCategory = typeof CLIENT_LOG_CATEGORIES[number];
export type ClientLogLevel = "INFO" | "WARN" | "ERROR" | "FATAL";
export type AppLogProcess = "main" | "renderer" | "desktop-lyric" | "startup";

export type AppSerializedError = {
  name: string;
  message: string;
  code?: string | number;
  status?: number;
  stack?: string;
  frames?: string[];
  cause?: AppSerializedError;
  errors?: AppSerializedError[];
};

export type AppUncloneableArgInfo = {
  path: string;
  type: string;
  reason: string;
};

export type AppFileLogEntry = {
  ts: string;
  level: ClientLogLevel;
  process: AppLogProcess;
  category: "crash" | "system";
  event: string;
  message: string;
  traceId?: string | null;
  error?: AppSerializedError | null;
  ipcMethod?: string;
  ipcChannel?: string;
  uncloneableArgs?: AppUncloneableArgInfo[];
  route?: string;
  component?: string;
  filename?: string;
  lineno?: number;
  colno?: number;
  context?: Record<string, unknown> | null;
  responseBody?: string;
};

export type RendererErrorReportPayload = {
  process?: AppLogProcess;
  event?: string;
  level?: ClientLogLevel;
  name?: string;
  message?: string;
  stack?: string;
  code?: string | number;
  status?: number;
  cause?: AppSerializedError;
  ipcMethod?: string;
  ipcChannel?: string;
  uncloneableArgs?: AppUncloneableArgInfo[];
  route?: string;
  component?: string;
  vueInfo?: string;
  filename?: string;
  lineno?: number;
  colno?: number;
  context?: Record<string, unknown>;
  time?: string;
};

export type ClientLogEvent = {
  eventId: string;
  traceId: string | null;
  spanId: string | null;
  parentSpanId: string | null;
  sessionId: string | null;
  occurredAt: number;
  elapsedMs: number;
  category: ClientLogCategory;
  level: ClientLogLevel;
  eventName: string;
  outcome: string | null;
  source: string | null;
  durationMs: number | null;
  errorCode: string | null;
  message: string;
  payloadJson: string;
  schemaVersion: 1;
};
export type ClientLogRow = ClientLogEvent & { uploaded: boolean };
export type ClientLogStats = {
  total: number;
  pending: number;
  eligible: number;
  manualEnabled: boolean;
  autoEnabled: boolean;
  policyRevision: number;
  loggedIn: boolean;
  usedBytes: number;
  diskBytes: number;
};
export type ClientLogUploadResult = {
  batchId: string | null;
  acceptedCount: number;
  duplicateCount: number;
  rejectedCount: number;
  remainingCount: number;
};
export type ClientLogQuery = {
  legacy?: boolean;
  category?: ClientLogCategory;
  level?: ClientLogLevel;
  traceId?: string;
  keyword?: string;
  offset?: number;
  limit?: number;
};
export type ClientLogPage = {
  list: ClientLogRow[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};
