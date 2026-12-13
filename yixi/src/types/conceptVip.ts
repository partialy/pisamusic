export type ConceptVipAccountView = {
  userid: string;
  nickname: string;
  hasDeviceBinding: boolean;
  autoCheckinEnabled: boolean;
};

export type ConceptVipQrView = {
  id: string;
  state: "waiting" | "confirming" | "expired" | "unknown" | "completed" | "cancelled";
  qrUrl?: string;
  expiresAt: number;
  nextPollAt: number;
  userid?: string;
  hasDeviceBinding?: boolean;
  syncResult?: ConceptVipRenewalResult;
};

export type ConceptVipSmsSendResult =
  | { state: "sent"; maskedMobile: string; cooldownUntil: number }
  | { state: "risk_control"; message: string };

export type ConceptVipSmsAccountCandidate = { userid: string; nickname: string };

export type ConceptVipSmsVerifyResult =
  | {
      state: "completed";
      userid: string;
      hasDeviceBinding: boolean;
      syncResult?: ConceptVipRenewalResult;
    }
  | { state: "select_account"; candidates: ConceptVipSmsAccountCandidate[] }
  | { state: "risk_control"; message: string };

export type ConceptVipVipView =
  | { state: "known"; entries: { productType: string; active: boolean; endAt: number | null }[]; checkedAt: number }
  | { state: "unknown"; checkedAt: number };

export type ConceptContributionConsent = {
  id: string;
  userid: string;
  consentText: string;
  expiresAt: number;
  updating?: boolean;
};

export type ConceptContributionResult = {
  decision: string;
  credentialId?: string;
  submissionId?: string;
  revision?: number;
  enabled: boolean;
};

export type ConceptVipHistoryView = {
  state: "known" | "unknown";
  month: string;
  records: { date: string; received: boolean }[];
  checkedAt: number;
};

export type ConceptVipSyncState = {
  credentialId: string;
  revision: number;
  enabled: boolean;
  autoSync: boolean;
  refreshOwner: "client" | "server";
  loginMode: "client_login" | "server_login" | "unknown";
  revokeTicket?: string;
  enableTicket?: string;
  pendingSync?: boolean;
  pendingConflict?: boolean;
};

export type ConceptVipRefreshState = {
  userid: string;
  lastRefreshAt: number;
  lastRefreshWeekKey: string;
  lastResult: "refreshed" | "unchanged" | "auth_expired" | "transient_error" | "";
  consecutiveFailures: number;
  needsRelogin: boolean;
};

export type ConceptVipRefreshFlowResult =
  | { status: "refreshed"; syncResult?: string }
  | { status: "unchanged"; syncResult?: string }
  | { status: "skipped"; reason: string; needsConfirm?: boolean }
  | { status: "auth_expired"; reason: string }
  | { status: "failed"; reason: string };

export type ConceptVipRenewalResult = "synced" | "unchanged" | "skipped" | "unconfirmed" | "conflict";

export type ConceptVipMonitorSettings = {
  startup: boolean;
  daily: boolean;
  minute: number;
  notify: boolean;
  accounts: string[];
};

export type ConceptVipMonitorData = {
  settings: ConceptVipMonitorSettings;
  records: { uid: string; at: number; state: "checking" | "known" | "unknown" | "error"; active?: number; trigger: "startup" | "daily" }[];
};

export type ConceptVipReceiptView = {
  day: string;
  state: "claimed" | "unclaimed" | "unknown" | "conflict";
  local: "none" | "pending" | "confirmed";
  checkedAt: number;
};

export type ConceptVipLogLevel = "INFO" | "ACCOUNT" | "STEP" | "SUCCESS" | "DATETIME" | "WARN" | "ERROR";

export type ConceptVipLogEvent = {
  timeText: string;
  level: ConceptVipLogLevel;
  message: string;
};

export type ConceptVipRunState = {
  running: boolean;
  source: "idle" | "manual" | "startup" | "alarm";
  startedAt: number;
  lastDurationMs: number;
};

export type ConceptVipDailyRecord = {
  userid: string;
  day: string;
  success: boolean;
  summary: string;
  updatedAt: number;
};

export type ConceptVipActiveEntry = {
  productType: string;
  endTime: string;
  endAtMillis: number;
  remainDays: number;
};

export type ConceptVipCheckinOutcome = {
  userid: string;
  nickname: string;
  success: boolean;
  listenStatus: string;
  adClaimCount: number;
  adClaimTotal: number;
  dayVipStatus: string;
  upgradeStatus: string;
  vipEndTime: string;
  vipType: string;
  vipRemainDays: number;
  vipList: ConceptVipActiveEntry[];
  error: string;
};

export type ConceptVipAutoMode = "window" | "fixed";

export type ConceptVipAutoSettings = {
  autoEnabled: boolean;
  openToCheckin: boolean;
  autoRefreshWeekly: boolean;
  mode: ConceptVipAutoMode;
  startMinute: number;
  endMinute: number;
  nextPickEpochMillis: number;
  notify: boolean;
  accounts: string[];
};
