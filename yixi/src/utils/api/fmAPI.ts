import electronAPI from "@/utils/electron";
import type {
  KgConceptSceneDto,
  KgFmCatalogDto,
  KgStationSongsPageDto,
  QqSimilarBundleDto,
  WyDailyStyleDimDto,
  WyFmMoodKey,
  WyFmSceneKey,
} from "@/types/fm";
import type { Song } from "@/types/song";

export const getKgConceptScenes = (): Promise<KgConceptSceneDto[]> =>
  electronAPI.fmGetKgScenes();

export const getKgSceneSongs = (tagId: number): Promise<Song[]> =>
  electronAPI.fmGetKgSceneSongs(tagId);

export const getKgFmCatalog = (forceRefresh = false): Promise<KgFmCatalogDto> =>
  electronAPI.fmGetKgCatalog(forceRefresh);

export const getKgStationSongs = (params: {
  fmId: string;
  fmType?: number;
  offset?: number;
  size?: number;
}): Promise<KgStationSongsPageDto> => electronAPI.fmGetKgStationSongs(params);

export const getWyPersonalFm = (params: {
  mode: WyFmMoodKey | "SCENE_RCMD";
  submode?: WyFmSceneKey;
}): Promise<Song[]> => electronAPI.fmGetWyPersonal(params);

export const getWySportBpm = (bpm: number): Promise<Song[]> =>
  electronAPI.fmGetWySportBpm(bpm);

export const getWyDailyStyleConfigs = (): Promise<WyDailyStyleDimDto[]> =>
  electronAPI.fmGetWyStyleConfigs();

export const getWyDailyStyleSongs = (params: {
  categoryId: number;
  tagId: number;
}): Promise<Song[]> => electronAPI.fmGetWyStyleSongs(params);

export const getQqGuessRecommend = (): Promise<Song[]> =>
  electronAPI.fmGetQqGuess();

export const getQqSimilarSongs = (seedSong: Song): Promise<QqSimilarBundleDto> =>
  electronAPI.fmGetQqSimilar(seedSong);
