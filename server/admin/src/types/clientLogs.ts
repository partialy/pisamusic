import type { PaginatedListData } from "./config";

export type ClientLogCategory =
  | "playback"
  | "download"
  | "search"
  | "network"
  | "source_match"
  | "crash"
  | "system"
  | "webview";

export type ClientLogLevel = "DEBUG" | "INFO" | "WARN" | "ERROR" | "FATAL";

export type ClientLogEventItem = {
  id: string;
  installation_scope: string;
  event_id: string;
  batch_id: string;
  user_id: string;
  platform: "android" | "desktop" | string;
  device_id: string;
  app_version: string;
  trace_id: string | null;
  span_id: string | null;
  parent_span_id: string | null;
  session_id: string | null;
  occurred_at: number;
  received_at: number;
  elapsed_ms: number;
  category: ClientLogCategory;
  level: ClientLogLevel;
  event_name: string;
  outcome: string | null;
  source: string | null;
  duration_ms: number | null;
  error_code: string | null;
  message: string;
  payload_json: string;
  schema_version: number;
};

export type ClientLogEventPage = PaginatedListData<ClientLogEventItem>;

export type ClientLogBatchItem = {
  batch_id: string;
  user_id: string;
  installation_scope: string;
  platform: string;
  device_id: string;
  app_version: string;
  trigger_mode: "manual" | "auto" | string;
  policy_revision: number;
  received_count: number;
  accepted_count: number;
  duplicate_count: number;
  rejected_count: number;
  payload_bytes: number;
  status: string;
  error_summary: string | null;
  created_at: number;
};

export type ClientLogBatchPage = PaginatedListData<ClientLogBatchItem>;

export type ClientLogOverview = {
  rangeDays: number;
  totalEvents: number;
  deviceCount: number;
  errorCount: number;
  byCategory: Array<{ category: ClientLogCategory; count: number }>;
  byLevel: Array<{ level: ClientLogLevel; count: number }>;
  recentBatches: ClientLogBatchItem[];
};

export type ClientLogModulePolicy = {
  enabled: boolean;
  captureMinLevel: ClientLogLevel;
  manualUploadEnabled: boolean;
  autoUploadEnabled: boolean;
  autoUploadMinLevel: ClientLogLevel;
  trigger: "error_and_periodic" | "periodic" | "next_launch_and_periodic";
  localRetentionDays: number;
  serverRetentionDays: number;
  sampleRate: number;
  includeRelatedContext: boolean;
  detail?: "summary" | "headers_only";
};

export type ClientLoggingPolicy = {
  schemaVersion: 1;
  revision: number;
  issuedAt: number;
  expiresAt: number;
  enabled: boolean;
  manualUploadEnabled: boolean;
  autoUploadEnabled: boolean;
  localStorage: {
    softLimitMiB: number;
    errorRetentionDays: number;
  };
  upload: {
    mode: "error_and_periodic" | "error_only" | "periodic";
    intervalMinutes: number;
    network: "wifi_only" | "any";
    requireBatteryNotLow: boolean;
    batchMaxEvents: number;
    batchMaxBytes: number;
    dailyMaxEvents: number;
    dailyMaxBytes: number;
  };
  modules: Record<ClientLogCategory, ClientLogModulePolicy>;
};

export type ClientLoggingPolicyHistoryItem = {
  revision: number;
  savedAt: number;
  savedBy: string;
  policy: ClientLoggingPolicy;
};

export type ClientLogAuditItem = {
  id: string;
  admin_username: string;
  action: string;
  summary: string;
  detail_json: string;
  created_at: number;
};

export type ClientLogAuditPage = PaginatedListData<ClientLogAuditItem>;
