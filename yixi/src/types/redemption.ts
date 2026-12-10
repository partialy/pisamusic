export type RedemptionResult = { rewardType: "vip" | "extra_downloads"; rewardAmount: number };

export type RedemptionHistoryItem = {
  id: string; code: string; rewardType: "vip" | "extra_downloads"; rewardAmount: number; createdAt: number;
};
export type RedemptionHistoryPage = {
  list: RedemptionHistoryItem[]; total: number; offset: number; limit: number; hasMore: boolean;
};

export function normalizeRedemptionCode(raw: unknown): string {
  return typeof raw === "string" ? raw.trim().toUpperCase() : "";
}

export function validRedemptionCode(code: string): boolean {
  return /^[A-Z0-9_-]{4,32}$/.test(code);
}
