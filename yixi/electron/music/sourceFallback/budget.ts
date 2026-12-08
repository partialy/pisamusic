/** 给原源保留一次完整取链机会，候选预算不能占用这部分。 */
export function candidateBudget(remaining: number, maxPerSource: number, originFollows: boolean, urlTimeout: number): number {
  return Math.max(0, Math.min(maxPerSource, remaining - (originFollows ? urlTimeout + 250 : 0)));
}
