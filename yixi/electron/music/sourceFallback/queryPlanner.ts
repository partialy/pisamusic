import type { TrackMatchMetadata } from "./metadataTypes";
import { PlaybackSourceNormalizer } from "./normalizer";
import type { PlaybackSourceSong } from "./types";

const MAX_QUERIES = 2;

export class PlaybackSourceQueryPlanner {
  private readonly normalizer: PlaybackSourceNormalizer;

  constructor(normalizer: PlaybackSourceNormalizer = new PlaybackSourceNormalizer()) {
    this.normalizer = normalizer;
  }

  planQueries(originSong: PlaybackSourceSong, metadata?: TrackMatchMetadata | null): string[] {
    const queries: string[] = [];
    const normFallback = this.normalizer.normalizeTitle(originSong.name);

    const primaryTitle =
      metadata?.primaryTitle?.trim() ||
      normFallback.lowConfidenceCore ||
      normFallback.baseTitle ||
      originSong.name.trim();

    const firstArtist =
      metadata?.artists?.[0]?.name?.trim() || this.extractFirstRawArtist(originSong.artist);

    const addUnique = (q: string) => {
      const trimmed = q.trim();
      if (!trimmed) return;
      const key = this.normalizer.cleanTokensText(trimmed);
      if (queries.some((item) => this.normalizer.cleanTokensText(item) === key)) return;
      queries.push(trimmed);
    };

    if (primaryTitle) {
      addUnique([primaryTitle, firstArtist].filter(Boolean).join(" "));
    }

    const aliasTitle = metadata?.titleAliases?.find((t) => t.trim().length > 0)?.trim();
    if (aliasTitle) {
      addUnique([aliasTitle, firstArtist].filter(Boolean).join(" "));
    }

    if (queries.length < MAX_QUERIES && primaryTitle) {
      addUnique(primaryTitle);
    }

    if (queries.length === 0) {
      addUnique([originSong.name.trim(), originSong.artist.trim()].filter(Boolean).join(" "));
    }

    return queries.slice(0, MAX_QUERIES);
  }

  private extractFirstRawArtist(rawArtist: string): string {
    const trimmed = rawArtist.trim();
    if (!trimmed) return "";
    return (
      trimmed
        .split(/\s*[、/,;；&×]\s*/)
        .find((s) => s.trim().length > 0)
        ?.trim() ?? trimmed
    );
  }
}
