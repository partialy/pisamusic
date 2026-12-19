import { getDownloadSongQualities } from "../music/songDownloadQualities";
import { ipcMain } from "electron";
import { listSongComments, resolveKgCommentId, resolveQqCommentId } from "../music/songComments";
import { writePersonalComment, listCommentAccounts } from "../music/songCommentWrites";
import type { CommentRequest, CommentWriteRequest, KgCommentIdentity, QqCommentIdentity } from "../../src/types/songComments";
import {
  fetchLyrics,
  getDynamicCover,
  getHomeRecommendations,
  getKgDailyRecommend,
  getKgLiteSongQualities,
  getKgHotSearch,
  getKgPlaylistTags,
  getPlaylistDetail,
  getPlaylistTags,
  getPlaylistTracks,
  getPlaylistSessionKey,
  getTopPlaylists,
  getTopSongs,
  getWyPersonalizedNewSongs,
  getWyPersonalizedPlaylists,
  resolveMusicUrl,
  searchMusic,
  searchSuggest,
  searchPlaylists,
  parseOnlinePlaylist,
} from "../music/musicService";
import type {
  DynamicCoverParams,
  MusicLyricParams,
  MusicSearchParams,
  MusicSuggestParams,
  MusicUrlParams,
  PlayableTrackPayload,
  PlaylistDetailParams,
  PlaylistSearchParams,
  PlaylistTagsParams,
  PlaylistTracksParams,
  TopPlaylistParams,
  TopSongsParams,
  WyPersonalizedNewSongParams,
  WyPersonalizedPlaylistParams,
} from "../music/types";
import { getGuestPlaybackQuota } from "../music/guestPlaybackQuota";
import { NoAvailableSourceError } from "../music/sourceFallback/types";
import { prepareMediaPlaybackUrl } from "../mediaCache";
import { beginDiagnostic,withDiagnostic,withDiagnosticTrace } from "../clientLogs/capture";
import { diagnosticErrorDetails } from "../clientLogs/searchDetails";

let registered = false;

export function setupMusicApiIpc() {
  if (registered) return;
  registered = true;

  ipcMain.handle("music:comments", (_event, params: CommentRequest) => params?.parent
    ? withDiagnostic("comment_replies", { source: params.source }, () => listSongComments(params))
    : listSongComments(params));
  ipcMain.handle("music:comment-write", (_event, input: CommentWriteRequest) => writePersonalComment(input));
  ipcMain.handle("music:comment-accounts", () => listCommentAccounts());
  ipcMain.handle("music:kg-comment-id", (_event, song: KgCommentIdentity) => resolveKgCommentId(song));
  ipcMain.handle("music:qq-comment-id", (_event, song: QqCommentIdentity) => resolveQqCommentId(song));
  ipcMain.handle("music:search", (_event, params: MusicSearchParams) => withDiagnostic("search_songs",{source:params.source},()=>searchMusic(params)));
  ipcMain.handle("music:search-suggest", (_event, params: MusicSuggestParams) =>
    withDiagnostic("search_suggest",{source:"kg"},()=>searchSuggest(params))
  );
  ipcMain.handle("music:search-playlists", (_event, params: PlaylistSearchParams) =>
    withDiagnostic("search_playlists",{source:params.source},()=>searchPlaylists(params))
  );
  ipcMain.handle("music:playlist-parse", (_event, params: Parameters<typeof parseOnlinePlaylist>[0]) => parseOnlinePlaylist(params));
  ipcMain.handle("music:playlist-session-key", (_event, source: "qq" | "wy") => getPlaylistSessionKey(source));
  ipcMain.handle("music:kg-playlist-tags", () => getKgPlaylistTags());
  ipcMain.handle("music:playlist-tags", (_event, params: PlaylistTagsParams) =>
    getPlaylistTags(params)
  );
  ipcMain.handle("music:top-playlists", (_event, params: TopPlaylistParams) => getTopPlaylists(params));
  ipcMain.handle("music:top-songs", (_event, params: TopSongsParams) =>
    getTopSongs(params)
  );
  ipcMain.handle("music:kg-hot-search", () => getKgHotSearch());
  ipcMain.handle("music:wy-personalized-playlists", (_event, params: WyPersonalizedPlaylistParams) =>
    getWyPersonalizedPlaylists(params)
  );
  ipcMain.handle("music:wy-personalized-new-songs", (_event, params: WyPersonalizedNewSongParams) =>
    getWyPersonalizedNewSongs(params)
  );
  ipcMain.handle("music:kg-daily-recommend", (_event, platform?: string) =>
    getKgDailyRecommend(platform)
  );
  ipcMain.handle("music:home-recommendations", (_event, forceRefresh?: unknown) => getHomeRecommendations(forceRefresh === true));
  ipcMain.handle("music:playlist-detail", (_event, params: PlaylistDetailParams) =>
    getPlaylistDetail(params)
  );
  ipcMain.handle("music:playlist-tracks", (_event, params: PlaylistTracksParams) =>
    getPlaylistTracks(params)
  );
  ipcMain.handle("music:dynamic-cover", (_event, params: DynamicCoverParams) =>
    getDynamicCover(params)
  );
  ipcMain.handle("music:kg-lite-song-qualities", (_event, params: import("../../src/types/kgLite").KgLiteSongQualitiesParams) =>
    getKgLiteSongQualities(params)
  );
  ipcMain.handle("music:download-song-qualities", (_event, params: import("../../src/types/songDownloadQualities").SongDownloadQualityParams) =>
    getDownloadSongQualities(params)
  );
  ipcMain.handle("music:resolve-url", (_event, params: MusicUrlParams) => resolveMusicUrl(params));
  ipcMain.handle("music:resolve-playable-url", (_event, track: PlayableTrackPayload) => withDiagnosticTrace(async () => {
    const finish=beginDiagnostic("playback_resolve",{source:track.source});
    const match=beginDiagnostic("source_match",{source:track.source});
    try { const result=await prepareMediaPlaybackUrl(track);finish(result.url?"ok":"unavailable");if("isSwitched" in result&&result.isSwitched)match("ok",{switched:true});return result; }
    catch (error) {
      finish(NoAvailableSourceError.isNoAvailableSourceError(error)?"unavailable":"failed",diagnosticErrorDetails(error));
      if(NoAvailableSourceError.isNoAvailableSourceError(error))match("unavailable",diagnosticErrorDetails(error));
      const quota = getGuestPlaybackQuota(error);
      if (quota) return quota;
      if (NoAvailableSourceError.isNoAvailableSourceError(error)) {
        const id = String(track.urlParam || track.id || "");
        const originExhausted = (error.attempts ?? []).some(attempt => attempt.source === track.source && attempt.candidateId === id && attempt.stage === "resolve_url" && ["error","invalid_url","timeout"].includes(attempt.outcome));
        return { noAvailableSource: true, originExhausted, message: error.message || "该歌曲无可用源" };
      }
      throw error;
    }
  }));
  ipcMain.handle("music:fetch-lyrics", (_event, params: MusicLyricParams) => fetchLyrics(params));
}
