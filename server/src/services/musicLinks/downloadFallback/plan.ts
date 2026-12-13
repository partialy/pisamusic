import type { BootstrapConfig } from "../../../db/configStore";
import { getDownloadSourcePolicy, type DownloadSourceFallbackRule } from "../../../config/downloadSourcePolicy";
import { getDownloadQualityMappingConfig } from "../../../config/downloadQualityMapping";
import { getPlaybackQualityPolicy } from "../../../config/playbackQualityPolicy";
import type { SongDownloadAcquireItemInput } from "../../../db/songDownloadStore";
import { parseLinkRequest } from "../adapter";
import type { MusicLinkRequest } from "../types";
import { planDownloadQualityCandidates, type DownloadQualityCandidate } from "./qualityPlanner";
import { matchDownloadSource, verifyDownloadOrigin } from "./matchResolver";
import type { PlaybackSourceSong, ScoredMatchCandidate, FallbackCandidateSource } from "./types";

export type PreparedDownloadCandidate = { key: string; rank: number; request: MusicLinkRequest; band?: string; downgraded?: boolean; matchScore?: number };
type QualitySnapshot = DownloadQualityCandidate & { value: string; rank: number };
export type DownloadFallbackSnapshot = { policyRevision: number; mappingRevision: number; rule: DownloadSourceFallbackRule; qualities: QualitySnapshot[] };

export function createFallbackSnapshot(bootstrap:BootstrapConfig,item:SongDownloadAcquireItemInput, supportsKgLite = false):DownloadFallbackSnapshot|undefined {
  if (item.source !== "kg" || !bootstrap.musicSources) return;
  const policy = getDownloadSourcePolicy();
  const rule = policy.rules.kg;
  if (!rule.enabled) return;
  const mapping = getDownloadQualityMappingConfig();
  const catalog = bootstrap.musicSources.qualities;
  const sources = supportsKgLite ? rule.sources : rule.sources.filter(source => source !== "kg-lite");
  const qualities = planDownloadQualityCandidates({requestedQualityKey:item.qualityKey,mapping:mapping.mapping,catalog,sources,allowQualityDowngrade:rule.allowQualityDowngrade})
    .flatMap(candidate=>{
      const tier=catalog[candidate.source].find(t=>t.key===candidate.qualityKey && t.downloadable);
      return tier?[{...candidate,value:tier.value,rank:tier.rank}]:[];
    });
  return {policyRevision:policy.revision,mappingRevision:mapping.revision,rule,qualities};
}

export async function resolveFallbackCandidates(
  bootstrap:BootstrapConfig,item:SongDownloadAcquireItemInput,snapshot:DownloadFallbackSnapshot,signal:AbortSignal, group:"all"|"origin"|"target"="all",
):Promise<PreparedDownloadCandidate[]> {
  const { rule }=snapshot;
  const origin:PlaybackSourceSong={id:item.songId,source:"kg",name:item.name,artist:item.singer,album:item.album,durationMs:item.durationMs};
  const qualities=snapshot.qualities.filter(q=>group==="all" || (group==="origin" ? q.source==="kg" : q.source!=="kg"));
  const targets=[...new Set(qualities.filter(q=>q.source!=="kg").map(q=>q.source as FallbackCandidateSource))];
  const matches=new Map<FallbackCandidateSource,ScoredMatchCandidate[]>();
  if (targets.length && !signal.aborted) {
    const metadata=await verifyDownloadOrigin(bootstrap,origin,rule.searchLimit,signal);
    if (metadata && !signal.aborted) {
      await Promise.all(targets.map(async source=>{
        const matched=await matchDownloadSource(bootstrap,rule,origin,metadata,source,signal).catch(()=>[]);
        matches.set(source,matched);
      }));
    }
  }
  const planned:PreparedDownloadCandidate[]=[];
  const ordered=qualities;
  for(const quality of ordered){
    const {source,qualityKey,rank,band,downgraded,value}=quality;
    const currentTier=bootstrap.musicSources?.qualities[source].find(t=>t.key===qualityKey && t.downloadable && t.value===value);
    if(!currentTier || !bootstrap.musicSources?.sources[source].capabilities.includes("download"))continue;
    const candidates=source==="kg"
      ? [{id:item.songId,extra:undefined,score:undefined,durationMs:item.durationMs}]
      : (matches.get(source)??[]).map(match=>({id:match.candidate.playRef,extra:match.candidate.musicServiceExtra,score:match.score,durationMs:match.candidate.durationMs}));
    for(const candidate of candidates){
      try {
        planned.push({key:qualityKey,rank,band,downgraded,matchScore:candidate.score,
          request:parseLinkRequest(source,candidate.id,value,source==="wy"?(qualityKey.startsWith("wy-br:")?"br":"level"):"quality",{
            extra:candidate.extra, durationMs: candidate.durationMs ?? undefined,
            realIp:source==="wy"?(getPlaybackQualityPolicy().wyRealIp||undefined):undefined,
          })});
      } catch { /* 目标源候选参数无效，不参与取链。 */ }
    }
  }
  return planned;
}
