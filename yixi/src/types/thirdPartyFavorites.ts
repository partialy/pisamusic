import type { Song } from "./song";

export type ThirdPartyFavoriteSource = "kg" | "wy" | "qq";

export const THIRD_PARTY_FAVORITE_SOURCES: readonly ThirdPartyFavoriteSource[] = ["kg", "wy", "qq"] as const;

export interface ThirdPartyFavoriteSummary {
  source: ThirdPartyFavoriteSource;
  loggedIn: boolean;
  expired: boolean;
  hasSynced: boolean;
  songCount: number;
  lastRefreshedAt: number;
}

export interface ThirdPartyFavoriteSnapshot {
  source: ThirdPartyFavoriteSource;
  loggedIn: boolean;
  expired: boolean;
  hasSynced: boolean;
  lastRefreshedAt: number;
  songs: Song[];
}

export interface ThirdPartyFavoriteRefreshResult {
  addedCount: number;
  removedCount: number;
  updatedCount: number;
  totalCount: number;
  changed: boolean;
}

export interface ThirdPartyFavoriteRefreshOutcome {
  ok: boolean;
  authExpired?: boolean;
  error?: string;
  skipped?: boolean;
  result?: ThirdPartyFavoriteRefreshResult;
  snapshot: ThirdPartyFavoriteSnapshot;
}
