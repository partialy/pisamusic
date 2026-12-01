import { getAccountSession, getCachedBootstrapSync } from "../system/systemClient";
import {
  getQualityAccessLevel,
  normalizeQualityKeyForAccess,
  isQualitySource,
  isQualityKeyAllowed,
  type QualityAccessLevel,
} from "../../src/musicQuality/musicQualityPolicy";
import type { MusicUrlParams, PlayableTrackPayload } from "./types";
import { parseQualityKey } from "./quality";

export function getCurrentQualityAccessLevel(): QualityAccessLevel {
  const session = getAccountSession();
  return getQualityAccessLevel(session);
}

export function isPlaybackTrackAllowed(track: PlayableTrackPayload): boolean {
  if (track.source === "local" || track.source === "cloud") return true;
  if (!isQualitySource(track.source)) return false;
  return isQualityKeyAllowed(track.source, track.qualityKey, getCurrentQualityAccessLevel(), getCachedBootstrapSync());
}

export type CanonicalMusicUrlParams = MusicUrlParams & {
  qualityKey?: string;
};

export type CanonicalPlayableTrackPayload = PlayableTrackPayload & {
  qualityKey?: string;
};

export function normalizeMusicUrlParamsForCurrentAccount(
  params: MusicUrlParams,
): CanonicalMusicUrlParams {
  const access = getCurrentQualityAccessLevel();
  const bootstrap = getCachedBootstrapSync();
  const source = params.source;
  const canonicalKey = normalizeQualityKeyForAccess(source, params.qualityKey, access, bootstrap);
  if (!canonicalKey) throw new Error("当前音源暂无可用播放音质");
  const parsed = parseQualityKey(canonicalKey, bootstrap);

  const result: CanonicalMusicUrlParams = {
    ...params,
    source,
    id: params.id,
    qualityKey: canonicalKey,
    quality: undefined, br: undefined, level: undefined,
  };

  if (parsed?.kind === "kg" || parsed?.kind === "kw" || parsed?.kind === "ms") {
    result.quality = parsed.quality;
  } else if (parsed?.kind === "wy-level") {
    result.level = parsed.level;
  } else if (parsed?.kind === "wy-br") {
    result.br = parsed.br;
  }

  return result;
}

export function normalizePlayableTrackForCurrentAccount<T extends PlayableTrackPayload>(
  track: T,
): T & { qualityKey?: string } {
  if (track.source === "local" || !isQualitySource(track.source)) {
    return track;
  }
  const access = getCurrentQualityAccessLevel();
  const bootstrap = getCachedBootstrapSync();
  // 若客户端未显式指定音质且为酷我/试运行源，则保留空 qualityKey 走自动选档策略
  const explicitKey = track.qualityKey?.trim() || "";
  if (access === "vip" && !explicitKey && track.source !== "kg" && track.source !== "wy" && track.source !== "cloud") {
    return {
      ...track,
      qualityKey: undefined,
      quality: undefined,
      br: undefined,
      level: undefined,
    };
  }
  const canonicalKey = normalizeQualityKeyForAccess(track.source, explicitKey, access, bootstrap);
  if (!canonicalKey) throw new Error("当前音源暂无可用播放音质");
  const parsed = parseQualityKey(canonicalKey, bootstrap);

  const result: T & { qualityKey?: string } = {
    ...track,
    qualityKey: canonicalKey,
    quality: undefined, br: undefined, level: undefined,
  };

  if (parsed?.kind === "kg" || parsed?.kind === "kw" || parsed?.kind === "ms") {
    result.quality = parsed.quality;
    result.br = undefined;
    result.level = undefined;
  } else if (parsed?.kind === "wy-level") {
    result.level = parsed.level;
    result.br = undefined;
    result.quality = undefined;
  } else if (parsed?.kind === "wy-br") {
    result.br = parsed.br;
    result.level = undefined;
    result.quality = undefined;
  }

  return result;
}
