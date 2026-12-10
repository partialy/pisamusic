import { createHash } from "node:crypto";
import type { BootstrapConfig } from "../../../db/configStore";
import type { DownloadSourceFallbackRule } from "../../../config/downloadSourcePolicy";
import { readDownloadSourceMatches, writeDownloadSourceMatches } from "../../../db/downloadSourceMatchStore";
import { PlaybackSourceMatcher } from "./matcher";
import { PlaybackSourceMetadataParser } from "./metadataParser";
import { PlaybackSourceQueryPlanner } from "./queryPlanner";
import { canDownloadSearch, searchDownloadSource, searchKgForIdentity, sourceRouteFingerprint } from "./searchGateway";
import type { TrackMatchMetadata } from "./metadataTypes";
import type { FallbackCandidateSource, PlaybackSourceSong, ScoredMatchCandidate } from "./types";

const matcher = new PlaybackSourceMatcher(), parser = new PlaybackSourceMetadataParser(), planner = new PlaybackSourceQueryPlanner();
const negative = new Map<string,number>();
const inFlight = new Map<string,Promise<ScoredMatchCandidate[]>>();
const MAX_CACHE = 1024;
function hash(value: unknown) { return createHash("sha256").update(JSON.stringify(value)).digest("hex"); }

export async function verifyDownloadOrigin(bootstrap:BootstrapConfig, origin:PlaybackSourceSong, limit:number, signal:AbortSignal):Promise<TrackMatchMetadata|null> {
  if (!origin.name.trim() || !origin.artist.trim() || !/^[0-9a-f]{32}$/i.test(origin.id)) return null;
  const budget = AbortSignal.any([signal,AbortSignal.timeout(5000)]);
  try {
    for (const keyword of planner.planQueries(origin)) {
      if (budget.aborted) break;
      const rows = await searchKgForIdentity(bootstrap,keyword,Math.max(10,limit),budget);
      const result = parser.parseSearchExactHash(rows,origin.id);
      if (!result.ok || !result.value.identityVerified || !result.value.durationMs || !result.value.artists.length) continue;
      return result.value;
    }
  } catch { /* 无法确认原始 hash 时禁止换源。 */ }
  return null;
}

export async function matchDownloadSource(
  bootstrap:BootstrapConfig, rule:DownloadSourceFallbackRule, origin:PlaybackSourceSong,
  metadata:TrackMatchMetadata, source:FallbackCandidateSource, signal:AbortSignal,
):Promise<ScoredMatchCandidate[]> {
  if (signal.aborted || !canDownloadSearch(bootstrap,source)) return [];
  // 缓存只存身份和评分，绝不保存取链结果或凭据。
  const key = hash([PlaybackSourceMatcher.MATCHER_VERSION,origin.id,metadata.primaryTitle,metadata.rawTitle,metadata.artists,
    metadata.versionTokens,metadata.durationMs,metadata.album,source,sourceRouteFingerprint(bootstrap,"kg"),
    sourceRouteFingerprint(bootstrap,source),rule.minMatchScore,rule.maxDurationDiffSec,rule.searchLimit]);
  try {
    const cached = await readDownloadSourceMatches(key);
    if (cached?.length) return cached;
  } catch { /* 缓存不可用不阻塞正常下载。 */ }
  const old = negative.get(key);
  if (old && old > Date.now()) return [];
  if (old) negative.delete(key);
  if (signal.aborted) return [];
  const shared = inFlight.get(key);
  if (shared) return shared;
  if (inFlight.size >= 32) return [];
  const run = (async () => {
    const matches = new Map<string,ScoredMatchCandidate>();
    let complete = true;
    // 使用独立且严格有界的搜索预算；取消后不发布结果或发起后续搜索。
    const budget = AbortSignal.any([signal,AbortSignal.timeout(6500)]);
    const canonical = {...origin,name:metadata.rawTitle||metadata.primaryTitle,artist:metadata.artists.map(x=>x.name).join(" / "),durationMs:metadata.durationMs,album:metadata.album??undefined};
    for (const keyword of planner.planQueries(canonical,metadata)) {
      if (budget.aborted) {complete=false;break;}
      try {
        const found = await searchDownloadSource(bootstrap,source,keyword,rule.searchLimit,budget);
        const scored = matcher.rankCandidates(canonical,found,rule.minMatchScore,rule.maxDurationDiffSec,metadata);
        for (const m of scored) {
          if (!m.sameVersionClass || m.durationDiffMs == null) continue;
          if (!matches.has(m.candidate.stableId) || matches.get(m.candidate.stableId)!.score < m.score) matches.set(m.candidate.stableId,m);
        }
        if (matches.size >= 2) break;
      } catch {complete=false;break;}
    }
    if (budget.aborted) return [];
    const result = [...matches.values()].sort((a,b)=>b.score-a.score || (a.durationDiffMs??Infinity)-(b.durationDiffMs??Infinity)).slice(0,2);
    if (result.length) await writeDownloadSourceMatches(key,result,rule.matchCacheTtlSec).catch(()=>{});
    else if (complete && rule.negativeCacheTtlSec > 0) {
      if (negative.size >= MAX_CACHE) negative.delete(negative.keys().next().value!);
      negative.set(key,Date.now()+rule.negativeCacheTtlSec*1000);
    }
    return result;
  })();
  inFlight.set(key,run);
  try {return await run;} finally {if(inFlight.get(key)===run)inFlight.delete(key);}
}
