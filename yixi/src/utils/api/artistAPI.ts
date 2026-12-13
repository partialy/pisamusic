import electronAPI from "@/utils/electron";
import type {
  ArtistAlbum,
  ArtistAlbumDetail,
  ArtistBiography,
  ArtistDetail,
  ArtistPage,
  ArtistRef,
  ArtistRole,
  ArtistSongSort,
  ArtistSource,
  ArtistSummary,
  ArtistSwitchResult,
  FavoriteArtistItem,
} from "@/types/artist";
import type { Song } from "@/types/song";

export const searchArtists = (params: {
  source: ArtistSource;
  keyword: string;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<ArtistSummary>> => electronAPI.searchArtists(params);

export const getArtistDetail = (params: {
  source: ArtistSource;
  artistId: string;
  forceRefresh?: boolean;
}): Promise<ArtistDetail> => electronAPI.getArtistDetail(params);

export const getArtistSongs = (params: {
  source: ArtistSource;
  artistId: string;
  role?: ArtistRole;
  sort?: ArtistSongSort;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<Song>> => electronAPI.getArtistSongs(params);

export const getArtistAvailableRoles = (params: {
  source: ArtistSource;
  artistId: string;
}): Promise<ArtistRole[]> => electronAPI.getArtistAvailableRoles(params);

export const getArtistAlbums = (params: {
  source: ArtistSource;
  artistId: string;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<ArtistAlbum>> => electronAPI.getArtistAlbums(params);

export const getArtistBiography = (params: {
  source: ArtistSource;
  artistId: string;
  forceRefresh?: boolean;
}): Promise<ArtistBiography> => electronAPI.getArtistBiography(params);

export const getAlbumDetail = (params: {
  source: ArtistSource;
  albumId: string;
  fallback?: ArtistAlbum | null;
  forceRefresh?: boolean;
}): Promise<ArtistAlbumDetail> => electronAPI.getAlbumDetail(params);

export const getAlbumTracks = (params: {
  source: ArtistSource;
  albumId: string;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<Song>> => electronAPI.getAlbumTracks(params);

export const resolveSongArtists = (
  song: Pick<Song, "source" | "id" | "singer" | "kgMixSongId" | "artists" | "musicServiceExtra">,
): Promise<ArtistRef[]> =>
  electronAPI.resolveSongArtists({
    source: song.source === "kg-lite" ? "kg" : song.source,
    id: song.id,
    singer: song.singer,
    kgMixSongId: song.kgMixSongId ?? (song.source === "kg-lite" ? song.musicServiceExtra?.album_audio_id : undefined),
    artists: song.artists,
  });

export const switchArtistSource = (params: {
  targetSource: ArtistSource;
  artistName: string;
}): Promise<ArtistSwitchResult> => electronAPI.switchArtistSource(params);

export const listFavoriteArtists = (): Promise<FavoriteArtistItem[]> =>
  electronAPI.listFavoriteArtists();

export const addFavoriteArtist = (ref: ArtistRef): Promise<FavoriteArtistItem> =>
  electronAPI.addFavoriteArtist(ref);

export const removeFavoriteArtist = (params: {
  source: ArtistSource;
  artistId: string;
}): Promise<boolean> => electronAPI.removeFavoriteArtist(params);

export const toggleFavoriteArtist = (
  ref: ArtistRef,
): Promise<{ collected: boolean; item: FavoriteArtistItem | null }> =>
  electronAPI.toggleFavoriteArtist(ref);

export const containsFavoriteArtist = (params: {
  source: ArtistSource;
  artistId: string;
}): Promise<boolean> => electronAPI.containsFavoriteArtist(params);
