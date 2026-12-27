import type { RefreshResponse } from "./refreshResponse";

export type CredentialDiagnosticMode = "login" | "profile" | "membership";

export type VipDetailStatus = "active" | "expired" | "inactive" | "unknown";

export interface VipDetailItem {
  label: string;
  status: VipDetailStatus;
  startAt?: number;
  expiresAt: number | null;
  rawExpire?: string | number | null;
  note?: string;
}

export interface CredentialDiagnosticProfile {
  accountId: string;
  nickname: string | null;
  avatarUrl: string | null;
  isVip: boolean | null;
  vipExpiresAt?: number;
  vipDetails?: VipDetailItem[];
  detail?: Record<string, unknown>;
}

export interface CredentialDiagnosticResult {
  mode: CredentialDiagnosticMode;
  status: "valid" | "expired" | "invalid" | "partial" | "unavailable";
  message: string;
  checkedAt: number;
  httpStatus?: number;
  profile?: CredentialDiagnosticProfile;
}

export interface CredentialDiagnosticStep {
  path: string;
  response: RefreshResponse | null;
  error?: string;
}
