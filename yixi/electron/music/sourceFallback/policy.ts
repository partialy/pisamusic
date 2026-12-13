import { createHash } from "node:crypto";
import type { BootstrapPlaybackSourceFallbackLike, BootstrapPlaybackSourceFallbackRuleLike } from "../../../src/musicQuality/musicSourceRuntime";
import type { FallbackCandidateSource, FallbackOriginSource, FallbackSource } from "./types";

export type PlaybackSourceFallbackMode = "prefer" | "failure";

export type PlaybackSourceFallbackRuleSnapshot = {
  origin: FallbackOriginSource;
  enabled: boolean;
  mode: PlaybackSourceFallbackMode;
  sources: FallbackCandidateSource[];
  minMatchScore: number;
  maxDurationDiffSec: number;
  searchLimit: number;
  matchCacheTtlSec: number;
  negativeCacheTtlSec: number;
};

export type PlaybackSourcePolicySnapshot = {
  schemaVersion: number;
  revision: number;
  rules: Partial<Record<FallbackOriginSource, PlaybackSourceFallbackRuleSnapshot>>;
};

const SUPPORTED_SCHEMA_VERSION = 1;
const ALLOWED_CANDIDATES = new Set<FallbackCandidateSource>(["kg-lite", "kw", "wy", "qq"]);

export const DISABLED_PLAYBACK_SOURCE_POLICY: PlaybackSourcePolicySnapshot = {
  schemaVersion: SUPPORTED_SCHEMA_VERSION,
  revision: 0,
  rules: {},
};

export function buildRuleOrder(rule: PlaybackSourceFallbackRuleSnapshot): FallbackSource[] {
  if (!rule.enabled) return [rule.origin];
  const raw: FallbackSource[] =
    rule.mode === "prefer"
      ? [...rule.sources, rule.origin]
      : [rule.origin, ...rule.sources];
  return [...new Set(raw)];
}

export function matchParamsFingerprint(rule: PlaybackSourceFallbackRuleSnapshot): string {
  const raw = [
    rule.origin,
    String(rule.minMatchScore),
    String(rule.maxDurationDiffSec),
    String(rule.searchLimit),
  ].join("|");
  return sha256Hex(raw);
}

export function policyFingerprint(rule: PlaybackSourceFallbackRuleSnapshot): string {
  const raw = [
    rule.origin,
    String(rule.enabled),
    rule.mode,
    rule.sources.join(","),
    String(rule.minMatchScore),
    String(rule.maxDurationDiffSec),
    String(rule.searchLimit),
    String(rule.matchCacheTtlSec),
    String(rule.negativeCacheTtlSec),
  ].join("|");
  return sha256Hex(raw);
}

export function parsePlaybackSourcePolicySnapshot(
  dto: BootstrapPlaybackSourceFallbackLike | null | undefined,
): PlaybackSourcePolicySnapshot {
  if (!dto || dto.schemaVersion !== SUPPORTED_SCHEMA_VERSION) {
    return DISABLED_PLAYBACK_SOURCE_POLICY;
  }
  const revision =
    typeof dto.revision === "number" && Number.isInteger(dto.revision) && dto.revision > 0
      ? dto.revision
      : 1;
  const rawKg = dto.rules?.kg;
  if (!rawKg) {
    return {
      schemaVersion: SUPPORTED_SCHEMA_VERSION,
      revision,
      rules: {},
    };
  }
  const parsedKg = parseKgRule(rawKg);
  if (!parsedKg) {
    return {
      schemaVersion: SUPPORTED_SCHEMA_VERSION,
      revision,
      rules: {},
    };
  }
  return {
    schemaVersion: SUPPORTED_SCHEMA_VERSION,
    revision,
    rules: { kg: parsedKg },
  };
}

function parseKgRule(raw: BootstrapPlaybackSourceFallbackRuleLike): PlaybackSourceFallbackRuleSnapshot | null {
  if (typeof raw.enabled !== "boolean") return null;
  const mode = typeof raw.mode === "string" ? raw.mode.trim().toLowerCase() : "";
  if (mode !== "prefer" && mode !== "failure") return null;
  const sources = raw.sourcesWithKgLite ?? raw.sources;
  if (!Array.isArray(sources)) return null;

  const candidates: FallbackCandidateSource[] = [];
  const seen = new Set<string>();
  for (const item of sources) {
    if (typeof item !== "string") return null;
    const key = item.trim().toLowerCase();
    if (key === "kg" || !ALLOWED_CANDIDATES.has(key as FallbackCandidateSource)) return null;
    if (seen.has(key)) return null;
    seen.add(key);
    candidates.push(key as FallbackCandidateSource);
  }
  if (raw.enabled && candidates.length === 0) return null;

  const score = Number(raw.minMatchScore);
  if (!Number.isFinite(score) || score < 0.70 || score > 1.00) return null;

  const maxDiff = Number(raw.maxDurationDiffSec);
  if (!Number.isInteger(maxDiff) || maxDiff < 0 || maxDiff > 15) return null;

  const searchLimit = Number(raw.searchLimit);
  if (!Number.isInteger(searchLimit) || searchLimit < 1 || searchLimit > 20) return null;

  const matchTtl = Number(raw.matchCacheTtlSec);
  if (!Number.isInteger(matchTtl) || matchTtl < 60 || matchTtl > 604800) return null;

  const negTtl = Number(raw.negativeCacheTtlSec);
  if (!Number.isInteger(negTtl) || negTtl < 0 || negTtl > 3600) return null;

  return {
    origin: "kg",
    enabled: raw.enabled,
    mode,
    sources: candidates,
    minMatchScore: Math.round(score * 10000) / 10000,
    maxDurationDiffSec: maxDiff,
    searchLimit,
    matchCacheTtlSec: matchTtl,
    negativeCacheTtlSec: negTtl,
  };
}

export function sha256Hex(raw: string): string {
  return createHash("sha256").update(raw, "utf8").digest("hex");
}
