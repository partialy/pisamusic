export type SkipMode = "all" | "none" | "single" | "random";
/** 一轮自动无源跳转中，每个稳定歌曲键只尝试一次。 */
export class NoSourceSkipGuard {
  private failed = new Set<string>();
  reset() { this.failed.clear(); }
  markFailed(key: string) { this.failed.add(key); }
  hasFailed(key: string) { return this.failed.has(key); }
  nextIndex(keys: readonly string[], failedKey: string, mode: SkipMode, random: () => number = Math.random): number {
    this.markFailed(failedKey);
    const start = keys.indexOf(failedKey);
    if (start < 0 || keys.length <= 1) return -1;
    if (mode === "random") {
      const candidates = keys.map((key,index) => ({key,index})).filter(item => !this.failed.has(item.key));
      if (!candidates.length) return -1;
      return candidates[Math.min(candidates.length-1,Math.max(0,Math.floor(random()*candidates.length)))].index;
    }
    for (let step=1; step<keys.length; step++) {
      if (mode === "none" && start+step >= keys.length) break;
      const index = (start+step)%keys.length;
      if (!this.failed.has(keys[index])) return index;
    }
    return -1;
  }
}
