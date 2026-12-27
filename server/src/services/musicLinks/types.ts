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
  /** 由主机鉴权后设置，仅在受信任的取链节点间传递。 */
  kgLiteVip?: boolean;
};

export type UpstreamFailureDetail = {
  requestUrl?: string;
  requestMethod?: string;
  requestBody?: unknown;
  upstreamStatus?: number | null;
  upstreamBody?: unknown;
  upstreamRequestId?: string | null;
};

export class MusicLinkError extends Error {
  constructor(
    public readonly status: number,
    message: string,
    public readonly upstreamDetail?: UpstreamFailureDetail,
  ) {
    super(message);
  }
}

/** 远端已发送但执行结果不确定，调用方不得继续自动换源重试。 */
export class RemoteMusicLinkUncertainError extends MusicLinkError {
  constructor(){super(503,"从机响应超时或断开，执行结果未知");}
}
export type MusicLinkResponse = {
  status: number;
  body: unknown;
  /** 上游原始响应，仅用于服务端取链日志落库，不得下发客户端或写入缓存。 */
  rawBody?: unknown;
  /** 上游响应头返回的追踪 ID（x-music-request-id / x-request-id），仅用于服务端取链日志落库。 */
  upstreamRequestId?: string | null;
  effectiveQuality?: string;
  credentialId?: string;
  contributionUsage?: import("../../db/musicContributionRewardStore").ContributionUsage;
  /** 仅回源内部使用，最终校验前不得写入缓存或响应。 */
  completeCredentialAttempt?: (success: boolean) => Promise<void>;
  /** 可序列化延迟凭据计次元信息，供从机纯回源后由主节点收口，不得写入缓存或下发客户端。 */
  deferredCredentialAttempt?: { credentialId: string; revision: number };
};

export type OriginTraceEvent = {
  type: string;
  at: number;
  data: Record<string, string | number | boolean | null | string[]>;
};

export type OriginFetchResult = {
  response: MusicLinkResponse;
  requestUrl?: string;
  requestMethod?: string;
  requestBody?: unknown;
  upstreamRequestId?: string | null;
  qqContext?: { expectedMid: string; qualityValue: string };
  events?: OriginTraceEvent[];
  credentialIds?: string[];
  nodeId?: string;
};

export type MusicLinkEntry = MusicLinkResponse & {
  source?: LinkSource;
  mediaUrl: string;
  fetchedAt: number;
  version: string;
  expiresAt?: number;
};
