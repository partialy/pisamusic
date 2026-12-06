import type { RefreshResponse } from "./refreshResponse";

export type CredentialDiagnosticMode = "login" | "profile" | "membership";

export interface CredentialDiagnosticProfile {
  accountId: string;
  nickname: string | null;
  avatarUrl: string | null;
  isVip: boolean | null;
  vipExpiresAt?: number;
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
