import { electronAPI } from "@/utils/electron";
import type {
  KgNewSongTab,
  RankingArtistItem,
  RankingDetailPage,
  RankingHubData,
  RankingNewAlbumItem,
  RankingSource,
  RankingTrackItem,
  RankingVolOption,
  RankingWyNewAlbumsData,
  WyNewSongArea,
} from "@/types/ranking";

/**
 * 获取指定音源的多源排行榜大厅数据（KG / WY / QQ）。
 */
export function getRankingHub(
  source: RankingSource,
  forceRefresh?: boolean,
): Promise<RankingHubData> {
  return electronAPI.rankingGetHub(source, forceRefresh);
}

/**
 * 获取指定榜单的详情与曲目分页数据。
 */
export function getRankingDetail(params: {
  source: RankingSource;
  id: string;
  secondaryId?: number;
  page?: number;
  pageSize?: number;
  updateText?: string;
  updateCycleSec?: number;
  isHistoricalVol?: boolean;
  forceRefresh?: boolean;
}): Promise<RankingDetailPage> {
  return electronAPI.rankingGetDetail(params);
}

/**
 * 获取 KG 榜单往期期数列表。
 */
export function getKgRankingVols(params: {
  rankId: string;
  rankCid?: number;
  forceRefresh?: boolean;
}): Promise<RankingVolOption[]> {
  return electronAPI.rankingGetKgVols(params);
}

/**
 * 获取 KG 新歌速递曲目列表。
 */
export function getKgNewSongs(params: {
  tab: KgNewSongTab;
  page?: number;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<RankingTrackItem[]> {
  return electronAPI.rankingGetKgNewSongs(params);
}

/**
 * 获取 WY 新歌速递曲目列表。
 */
export function getWyNewSongs(params: {
  type?: WyNewSongArea;
  forceRefresh?: boolean;
}): Promise<RankingTrackItem[]> {
  return electronAPI.rankingGetWyNewSongs(params);
}

/**
 * 获取 WY 歌手榜完整列表。
 */
export function getWyRankingArtists(
  forceRefresh?: boolean,
): Promise<RankingArtistItem[]> {
  return electronAPI.rankingGetWyArtists(forceRefresh);
}

/**
 * 异步获取 WY 新碟上架列表（不阻塞排行榜首屏加载）。
 */
export function getWyNewAlbums(forceRefresh?: boolean): Promise<RankingNewAlbumItem[]> {
  return electronAPI.rankingGetWyNewAlbums(forceRefresh);
}

/**
 * 获取 WY 新碟上架完整目录（本周新碟 + 本月新碟）。
 */
export function getWyNewAlbumsCatalog(
  forceRefresh?: boolean,
): Promise<RankingWyNewAlbumsData> {
  return electronAPI.rankingGetWyNewAlbumsCatalog(forceRefresh);
}
