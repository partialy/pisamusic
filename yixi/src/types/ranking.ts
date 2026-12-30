import type { Song } from "./song";

export type RankingSource = "kg" | "wy" | "qq";

export type KgNewSongTab = "all" | "chinese" | "eu" | "korea" | "japan";

export type WyNewSongArea = 0 | 7 | 96 | 8 | 16;

export interface RankingPreviewTrack {
  rank: number;
  title: string;
  artist: string;
}

export interface RankingSummaryItem {
  source: RankingSource;
  id: string;
  secondaryId?: number;
  name: string;
  updateText: string;
  updateCycleSec?: number;
  playCountText: string;
  coverUrl: string;
  cardCoverUrl: string;
  coverColor?: string;
  totalCount: number;
  intro?: string;
  supportsVol?: boolean;
  previewTracks: RankingPreviewTrack[];
}

export interface RankingSection {
  key: string;
  title: string;
  displayMode: "wide" | "grid";
  items: RankingSummaryItem[];
}

export interface RankingArtistItem {
  rank: number;
  id: string;
  name: string;
  picUrl: string;
  scoreText: string;
}

export interface RankingNewAlbumItem {
  id: string;
  name: string;
  artist: string;
  coverUrl: string;
  areaId?: number;
  publishTime?: number;
  albumType?: string;
}

export interface RankingWyNewAlbumsData {
  weekAlbums: RankingNewAlbumItem[];
  monthAlbums: RankingNewAlbumItem[];
}

export interface RankingHubData {
  source: RankingSource;
  sections: RankingSection[];
  wyArtists?: RankingArtistItem[];
  wyArtistUpdateText?: string;
  wyNewAlbums?: RankingNewAlbumItem[];
}

export interface RankingVolOption {
  year: number;
  volId: number;
  label: string;
  publishTime: string;
}

export interface RankingTrackItem {
  rank: number;
  song: Song;
}

export interface RankingDetailPage {
  total: number;
  hasMore: boolean;
  tracks: RankingTrackItem[];
  titleDetail?: string;
  updateText?: string;
  playCountText?: string;
  coverUrl?: string;
  issueText?: string;
  intro?: string;
}
