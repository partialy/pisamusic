export const LINK_SOURCES = ["kg", "kg-lite", "wy", "kw", "qq", "soda", "migu", "qianqian", "fivesing", "bilibili", "apple", "jamendo", "joox", "cloud"] as const;
export type LinkSource = typeof LINK_SOURCES[number];
export type LinkPurpose = "play" | "download";
export type LinkVariant = "quality" | "br" | "level";

export type MusicLinkRequest = {
  source: LinkSource;
  variant: LinkVariant;
  id: string;
  value: string;
  realIp?: string;
  extra?: Record<string, string>;
  allowFallback?: boolean;
  durationMs?: number;
};

export class MusicLinkError extends Error {
  constructor(public readonly status: number, message: string) { super(message); }
}

export type MusicLinkResponse = {
  status: number;
  body: unknown;
  effectiveQuality?: string;
  credentialId?: string;
  contributionUsage?: import("../../db/musicContributionRewardStore").ContributionUsage;
  /** 仅回源内部使用，最终校验前不得写入缓存或响应。 */
  completeCredentialAttempt?: (success: boolean) => Promise<void>;
};

export type MusicLinkEntry = MusicLinkResponse & {
  source?: LinkSource;
  mediaUrl: string;
  fetchedAt: number;
  version: string;
  expiresAt?: number;
};
