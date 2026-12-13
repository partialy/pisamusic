export const CREDENTIAL_SOURCES = ["kg", "wy", "qq", "migu", "fivesing", "qianqian"] as const;
export const REFRESHABLE_CREDENTIAL_SOURCES = ["kg", "kg-lite", "wy", "qq"] as const;
export type ManagedCredentialSource = (typeof CREDENTIAL_SOURCES)[number];
export type CredentialSource = ManagedCredentialSource | "kg-lite";
export type RefreshableCredentialSource = (typeof REFRESHABLE_CREDENTIAL_SOURCES)[number];
export function isCredentialSource(value: unknown): value is ManagedCredentialSource {
  return typeof value === "string" && (CREDENTIAL_SOURCES as readonly string[]).includes(value);
}
export function isStoredCredentialSource(value: unknown): value is CredentialSource {
  return value === "kg-lite" || isCredentialSource(value);
}
export function isRefreshableCredentialSource(value: unknown): value is RefreshableCredentialSource {
  return typeof value === "string" && (REFRESHABLE_CREDENTIAL_SOURCES as readonly string[]).includes(value);
}
export type CredentialStatus = "pending" | "healthy" | "cooldown" | "invalid";
export type PoolMode = "round-robin" | "priority";
export interface CredentialCandidate {
  id: string;
  source: CredentialSource;
  enabled: boolean;
  status: CredentialStatus;
  priority: number;
  cooldownUntil: number | null;
}

/** 只按实际回源调用；不在缓存命中时推进游标。 */
export class CredentialPool {
  private readonly last = new Map<CredentialSource, string>();

  candidates(source: CredentialSource, rows: readonly CredentialCandidate[], mode: PoolMode, now = Date.now()): CredentialCandidate[] {
    const available = rows.filter(row => row.source === source && row.enabled && row.status !== "invalid" &&
      (row.status !== "cooldown" || (row.cooldownUntil !== null && row.cooldownUntil <= now)));
    available.sort((a, b) => a.priority - b.priority || a.id.localeCompare(b.id));
    if (mode === "priority" || available.length < 2) return available;
    const index = available.findIndex(row => row.id === this.last.get(source));
    return [...available.slice(index + 1), ...available.slice(0, index + 1)];
  }

  markAttempt(source: CredentialSource, id: string): void {
    this.last.set(source, id);
  }
}
