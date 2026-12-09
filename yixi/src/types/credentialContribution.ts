export type ContributionSource = "kg" | "wy" | "qq";
export type ContributionMethod = "qr" | "sms";
export type ContributionCapabilities = {
  sources: { source: ContributionSource; qr: boolean; sms: boolean }[];
  consentVersion: string;
  consentText: string;
  rulesText?: string;
};
export type ContributionStart = {
  source: ContributionSource;
  method: ContributionMethod;
  consentVersion: string;
  consentAccepted: true;
  updateCredentialId?: string;
};
export type ContributionSession = {
  sessionId: string;
  source: ContributionSource;
  method: ContributionMethod;
  state: string;
  expiresAt: number;
  qrImage?: string;
  result?: { submissionId?: string; credentialId?: string; decision?: string; reason?: string; enabled?: boolean };
  reason?: string;
};
export type ContributionReward = {
  credential_id: string;
  source: string;
  day_key: string;
  eligible_count: number;
  ratio_bps: number;
  amount: number;
  status: "granted";
  created_at: number;
  updated_at: number;
};
export type RewardPage = { list: ContributionReward[]; total: number; offset: number; limit: number; hasMore: boolean };
