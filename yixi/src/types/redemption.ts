export type RedemptionResult = { rewardType: "vip" | "extra_downloads"; rewardAmount: number };

export function normalizeRedemptionCode(raw: unknown): string {
  return typeof raw === "string" ? raw.trim().toUpperCase() : "";
}

export function validRedemptionCode(code: string): boolean {
  return /^[A-Z0-9_-]{4,32}$/.test(code);
}
