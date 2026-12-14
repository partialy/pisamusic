export type ConceptVipAccountView = {
  userid: string;
  nickname: string;
  hasDeviceBinding: boolean;
  autoCheckinEnabled: boolean;
  expired?: boolean;
};
export type KlImportChoice = {userid:string;nickname:string;sourceRevision:string;targetRevision:string|null};

export type ConceptVipQrView = {
  id: string;
  state: "waiting" | "confirming" | "expired" | "unknown" | "completed" | "cancelled";
  qrUrl?: string;
  expiresAt: number;
  nextPollAt: number;
  userid?: string;
  hasDeviceBinding?: boolean;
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
    }
  | { state: "select_account"; candidates: ConceptVipSmsAccountCandidate[] }
  | { state: "risk_control"; message: string };

export type ConceptVipVipView =
  | { state: "known"; entries: { productType: string; active: boolean; endAt: number | null }[]; checkedAt: number }
  | { state: "unknown"; checkedAt: number };

export type ConceptVipHistoryView = {
  state: "known" | "unknown";
  month: string;
  records: { date: string; received: boolean }[];
  checkedAt: number;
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
  | { status: "refreshed" }
  | { status: "unchanged" }
  | { status: "auth_expired"; reason: string }
  | { status: "failed"; reason: string };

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

export type ConceptVipCheckinCompletedPayload = {
  trigger: "manual" | "startup" | "alarm";
  results: ConceptVipCheckinOutcome[];
  systemNotified: boolean;
  allowHiddenFallback: boolean;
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
