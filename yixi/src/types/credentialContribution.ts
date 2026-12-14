import type { ContributorGrowth } from "./account";

export type ContributionSource = "kg" | "kg-lite" | "wy" | "qq";
export type ContributionMethod = "qr" | "sms";
export type ContributionLoginMode = "client_login" | "server_login";
export type ContributionSourceCapability = { source: ContributionSource; qr: boolean; sms: boolean; loginModes?: ContributionLoginMode[]; clientMethods?: ContributionMethod[]; remoteMethods?: ContributionMethod[]; defaultLoginMode?: ContributionLoginMode | null };

export type ContributionCapabilities = {
  sources: ContributionSourceCapability[];
  consentVersion: string;
  consentText: string;
  rulesText?: string;
  revision?: number;
  leaderboardEnabled?: boolean;
  leaderboardLimit?: number;
  maskNickname?: boolean;
  maskAvatar?: boolean;
  maskRewardCount?: boolean;
  includeHistorical?: boolean;
  showRankGap?: boolean;
};

export type ContributionStart = {
  source: ContributionSource;
  method: ContributionMethod;
  consentVersion: string;
  consentAccepted: true;
  updateCredentialId?: string;
  loginMode?: ContributionLoginMode;
};

export type ContributionSession = {
  sessionId: string;
  source: ContributionSource;
  method: ContributionMethod;
  state: string;
  expiresAt: number;
  qrImage?: string;
  qrUrl?: string;
  loginMode?: ContributionLoginMode;
  candidates?: {userid:string;nickname:string}[];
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

export type RewardPage = {
  list: ContributionReward[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
  sourceFilter?: string | null;
};

export type ContributionRankItem = {
  rank: number;
  displayName: string;
  avatarUrl: string | null;
  isContributor: boolean;
  level: number | null;
  levelName: string | null;
  totalDownloadsEarned: number | null;
  rewardDisplay: string;
  isSelf: boolean;
};

export type ContributionLeaderboard = {
  list: ContributionRankItem[];
  limit: number;
  updatedAt: number;
  enabled: boolean;
  revision: number;
  rankGap: number | null;
  selfSummary?: { isContributor: boolean; rank: number | null; level: number | null; levelName: string | null; totalDownloadsEarned: number; gapToTop3: number | null } | null;
};

export type ContributionAccountItem = {
  id: string;
  source: string;
  enabled: number;
  next_check_at?: number | null;
  withdrawn_at: number | null;
  todayCount: number;
};

export type ContributionSubmissionItem = {
  submissionId: string;
  source: string;
  decision: string;
  reason?: string;
};

export type ContributionMineSummary = {
  isContributor: boolean;
  activeAccountCount: number;
  totalDownloadsEarned: number;
  contributorGrowth?: ContributorGrowth | null;
  todayContributionCount?: number;
  recheckHour?: number;
};

export type ContributionMinePage = {
  userId: string;
  list: ContributionAccountItem[];
  submissions: ContributionSubmissionItem[];
  rewards: {
    credential_id: string;
    source: string;
    day_key: string;
    eligible_count: number;
    ratio_bps: number;
    amount: number;
    status: string;
  }[];
  hasMore: boolean;
  submissionsHasMore?: boolean;
  summary: ContributionMineSummary;
};
