export type CredentialSource = "kg" | "wy" | "qq";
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
