import {
  ARTIST_ROLES,
  ARTIST_ROLE_META,
  artistKey,
  createArtistRef,
  isArtistSource,
  isValidAlbumId,
  isValidArtistId,
  type ArtistAlbum,
  type ArtistAlbumDetail,
  type ArtistBiography,
  type ArtistBiographySection,
  type ArtistDetail,
  type ArtistPage,
  type ArtistRef,
  type ArtistRole,
  type ArtistSongSort,
  type ArtistSource,
  type ArtistSummary,
  type ArtistSwitchResult,
} from "../../../src/types/artist";
import type { Song } from "../../../src/types/song";
import { canMusicSource } from "../../../src/musicQuality/musicSourceRuntime";
import { publicRequestCache, type Operation } from "../../requestCache/cacheManager";
import {
  getCachedBootstrapSync,
  getRuntimeEndpointsCached,
  getStartupServiceState,
  requestSignedGateway,
} from "../../system/systemClient";
import { resolveMusicServiceBaseUrl } from "../musicServiceClient";
import {
  asRecord,
  asRecordArray,
  buildArtistPage,
  checkArtistEnvelope,
  dedupeBy,
  extractKgHonours,
  extractQqDescBiography,
  extractQqWikiHonours,
  mapArtistAlbum,
  mapArtistAlbumDetail,
  mapArtistDetail,
  mapArtistSong,
  mapArtistSummary,
  mapListChecked,
  parseCursor,
  readCount,
  readFlag,
  readStr,
} from "./artistMappers";
import { resolveArtistsFromSong, resolveCrossSourceSwitch } from "./artistResolver";
import { nativeKgMixMetadata, nativeWyDetail, nativePublicArtistRead } from "../native/client";
import { nativeQqDetail, nativeQqPublicArtistRead } from "../native/qq/qqClient";
import { prepareNativeDevice } from "../native/identity";
import { musicApiRouteTicket, resolveMusicApiRouteDecision, requireMusicApiRouteCurrent } from "../native/routePolicy";
import { recordDiagnostic } from "../../clientLogs/capture";

type RuntimeSourceContext = {
  source: ArtistSource;
  baseUrl: string;
  namespace: string;
  ticket: ReturnType<typeof musicApiRouteTicket>;
};

function assertArtistSource(source: unknown): ArtistSource {
  if (!isArtistSource(source)) {
    throw new Error("仅支持 KG / WY / QQ 歌手能力");
  }
  return source;
}

export function isArtistSourceAvailable(source: unknown): boolean {
  if (!isArtistSource(source)) return false;
  const bootstrap = getCachedBootstrapSync();
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(source, "search", bootstrap, localMode)) return false;
  if (source === "qq") {
    return Boolean(resolveMusicServiceBaseUrl("qq", "search"));
  }
  return true;
}

async function captureRuntimeContext(source: ArtistSource): Promise<RuntimeSourceContext> {
  if (!isArtistSourceAvailable(source)) {
    throw new Error("当前音源已停用");
  }
  const ticket = musicApiRouteTicket(getCachedBootstrapSync()?.musicSources);
  if (source === "qq") {
    const baseUrl = resolveMusicServiceBaseUrl("qq", "search");
    if (!baseUrl) throw new Error("QQ 音乐已停用");
    return { source, baseUrl, ticket, namespace: `artist-v4|qq|${baseUrl}|${ticket.mode}|${ticket.revision}` };
  }
  const endpoints = await getRuntimeEndpointsCached();
  const baseUrl = source === "kg" ? endpoints.kgServer : endpoints.wyServer;
  if (!baseUrl) throw new Error("当前音源端点不可用");
  return { source, baseUrl, ticket, namespace: `artist-v4|${source}|${baseUrl}|${ticket.mode}|${ticket.revision}` };
}

async function verifyRuntimeContext(ctx: RuntimeSourceContext): Promise<void> {
  const current = await captureRuntimeContext(ctx.source);
  if (current.namespace !== ctx.namespace) {
    throw new Error("音源配置已变化");
  }
}

function buildGatewayUrl(
  baseUrl: string,
  routePath: string,
  params: Record<string, string | number | undefined> = {},
): string {
  const normalizedBase = baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`;
  const url = new URL(routePath.replace(/^\//, ""), normalizedBase);
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== "") {
      url.searchParams.set(k, String(v));
    }
  }
  return url.toString();
}

function publicArtistOperation(source: ArtistSource, path: string): "artist" | "album" | undefined {
  if(source==="kg"){
    if(["search","artist/detail","artist/audios/new","artist/albums","artist/honour"].includes(path))return "artist";
    if(["album/detail","album/songs"].includes(path))return "album";
  }else if(source==="wy"){
    if(["cloudsearch","artist/detail","artist/songs","artist/album","artist/desc","artist/follow/count"].includes(path))return "artist";
    if(path==="album")return "album";
  }else{
    if(path==="search/search_by_type"||/^singer\/[a-zA-Z0-9]{5,30}\/(similar|info|songs|desc|tabs\/(album|wiki|composer|lyricist|arranger|producer|musician))$/.test(path))return "artist";
    if(/^album\/[a-zA-Z0-9]{5,30}\/(detail|songs)$/.test(path)&&!/^\d+$/.test(path.split("/")[1]))return "album";
  }
  return undefined;
}

async function readArtistGateway(
  ctx: RuntimeSourceContext,
  routePath: string,
  params: Record<string, string | number | undefined> = {},
) {
  await verifyRuntimeContext(ctx);
  const fullPath = ctx.source === "qq" ? `qq/${routePath.replace(/^\//, "")}` : routePath;
  const op = publicArtistOperation(ctx.source, routePath);
  const decision = op ? resolveMusicApiRouteDecision(ctx.ticket,ctx.source,op) : undefined;
  if(decision)recordDiagnostic("music_api_route","ok",{source:ctx.source,protocolSource:decision.protocolSource,routeMode:ctx.ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
  let raw: unknown;
  if(decision?.route==="direct"){
    if(ctx.source==="qq")raw=await nativeQqPublicArtistRead(routePath,params);
    else { prepareNativeDevice();raw=await nativePublicArtistRead(ctx.source,routePath,params); }
  }else raw=await requestSignedGateway<unknown>(buildGatewayUrl(ctx.baseUrl,fullPath,params));
  await verifyRuntimeContext(ctx);
  return checkArtistEnvelope(ctx.source, raw);
}

async function cachedPublicLoad<T>(
  source: ArtistSource,
  operation: Operation,
  params: readonly unknown[],
  forceRefresh: boolean,
  valid: (value: T) => boolean,
  loader: (ctx: RuntimeSourceContext) => Promise<T>,
): Promise<T> {
  const ctx = await captureRuntimeContext(source);
  const result = await publicRequestCache.load<T>(
    operation,
    ctx.namespace,
    params,
    valid,
    async () => { const value = await loader(ctx); await verifyRuntimeContext(ctx); return value; },
    (value) => value,
    true,
    forceRefresh,
  );
  await verifyRuntimeContext(ctx);
  return result;
}

export async function searchArtists(input: {
  source: ArtistSource;
  keyword: string;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<ArtistSummary>> {
  const source = assertArtistSource(input.source);
  const keyword = input.keyword.trim();
  if (!keyword) {
    return { items: [], total: 0, hasMore: false, nextKey: null };
  }
  const size = Math.min(100, Math.max(1, Math.trunc(input.pageSize ?? 30)));
  const cursor = parseCursor(source, input.nextKey);

  return cachedPublicLoad<ArtistPage<ArtistSummary>>(
    source,
    "songSearch",
    ["artist-search", keyword, cursor, size],
    Boolean(input.forceRefresh),
    (page) => page.items.length > 0 && page.items.every((item) => item.ref.source === source),
    async (ctx) => {
      const body =
        source === "kg"
          ? await readArtistGateway(ctx, "search", {
              keywords: keyword,
              type: "author",
              page: cursor,
              pagesize: size,
            })
          : source === "wy"
            ? await readArtistGateway(ctx, "cloudsearch", {
                keywords: keyword,
                type: 100,
                offset: cursor,
                limit: size,
              })
            : await readArtistGateway(ctx, "search/search_by_type", {
                keyword,
                search_type: 1,
                page: cursor,
                num: size,
                highlight: "false",
              });

      const data = asRecord(source === "wy" ? body.result : body.data);
      if (!data) throw new Error("歌手搜索响应为空");

      const raw = asRecordArray(
        source === "kg" ? data.lists : source === "wy" ? data.artists : data.singer,
      );
      const total = readCount(
        data,
        source === "kg" ? "total" : source === "wy" ? "artistCount" : "total_num",
      );
      const items = dedupeBy(
        mapListChecked(raw, (row) => mapArtistSummary(source, row)),
        (item) => artistKey(item.ref.source, item.ref.id),
      );
      const qqNext = source === "qq" ? readCount(data, "nextpage") : null;
      const explicitMore = qqNext !== null && qqNext > 0 ? qqNext > cursor : null;
      return buildArtistPage(source, cursor, size, raw.length, total, items, explicitMore);
    },
  );
}

export async function getArtistDetail(input: {
  source: ArtistSource;
  artistId: string;
  forceRefresh?: boolean;
}): Promise<ArtistDetail> {
  const source = assertArtistSource(input.source);
  const artistId = input.artistId.trim();
  if (!isValidArtistId(source, artistId)) {
    throw new Error("歌手标识无效");
  }

  const detail = await cachedPublicLoad<ArtistDetail>(
    source,
    "metadata",
    ["artist-detail", artistId],
    Boolean(input.forceRefresh),
    (value) => value.summary.ref.source === source && value.summary.ref.id === artistId,
    async (ctx) => {
      const body =
        source === "kg"
          ? await readArtistGateway(ctx, "artist/detail", { id: artistId })
          : source === "wy"
            ? await readArtistGateway(ctx, "artist/detail", { id: artistId })
            : await readArtistGateway(ctx, `singer/${artistId}/info`);
      return mapArtistDetail(source, artistId, body);
    },
  );

  // WY follow/count 包含账号关注态，严禁进入公共缓存，仅实时提取公开 fansCnt
  if (source === "wy") {
    try {
      const ctx = await captureRuntimeContext("wy");
      const followBody = await readArtistGateway(ctx, "artist/follow/count", { id: artistId });
      const fanCount = readCount(asRecord(followBody.data), "fansCnt");
      if (fanCount !== null) {
        return {
          ...detail,
          summary: {
            ...detail.summary,
            stats: {
              ...detail.summary.stats,
              fanCount,
            },
          },
        };
      }
    } catch {
      // 粉丝数读取失败不影响主页详情展示
    }
  }

  return detail;
}

export async function getArtistSongs(input: {
  source: ArtistSource;
  artistId: string;
  role?: ArtistRole;
  sort?: ArtistSongSort;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<Song>> {
  const source = assertArtistSource(input.source);
  const artistId = input.artistId.trim();
  if (!isValidArtistId(source, artistId)) {
    throw new Error("歌手标识无效");
  }
  const role: ArtistRole = input.role ?? "sing";
  if (source !== "qq" && role !== "sing") {
    throw new Error("仅 QQ 音乐支持创作角色筛选");
  }
  const sort: ArtistSongSort = input.sort === "latest" ? "latest" : "hot";
  const size = Math.min(100, Math.max(1, Math.trunc(input.pageSize ?? 30)));
  const cursor = parseCursor(source, input.nextKey);

  return cachedPublicLoad<ArtistPage<Song>>(
    source,
    "playlistTracks",
    ["artist-songs", artistId, role, sort, cursor, size],
    Boolean(input.forceRefresh),
    (page) => page.items.length > 0 && page.items.every((song) => song.source === source),
    async (ctx) => {
      const body =
        source === "kg"
          ? await readArtistGateway(ctx, "artist/audios/new", {
              id: artistId,
              page: cursor,
              pagesize: size,
              sort: sort === "hot" ? "hot" : "new",
            })
          : source === "wy"
            ? await readArtistGateway(ctx, "artist/songs", {
                id: artistId,
                offset: cursor,
                limit: size,
                order: sort === "hot" ? "hot" : "time",
              })
            : await readArtistGateway(
                ctx,
                role === "sing"
                  ? `singer/${artistId}/songs`
                  : `singer/${artistId}/tabs/${ARTIST_ROLE_META[role].qqPath}`,
                {
                  page: cursor,
                  num: size,
                  order: sort === "hot" ? 1 : 0,
                },
              );

      const data = source === "wy" ? body : asRecord(body.data);
      if (!data) throw new Error("歌曲响应为空");

      const raw =
        source === "qq" && role !== "sing"
          ? asRecordArray(asRecord(data.song_tab)?.songs)
          : source === "qq"
            ? asRecordArray(data.song_list)
            : asRecordArray(data.songs);

      const total = readCount(data, "total") ?? readCount(data, "total_num");
      const items = dedupeBy(
        mapListChecked(raw, (row) => mapArtistSong(source, row)),
        (song) => `${song.source}:${song.id}`,
      );
      const explicitMore = readFlag(data, "more") ?? readFlag(data, "has_more");
      return buildArtistPage(source, cursor, size, raw.length, total, items, explicitMore);
    },
  );
}

export async function getArtistAvailableRoles(input: {
  source: ArtistSource;
  artistId: string;
}): Promise<ArtistRole[]> {
  const source = assertArtistSource(input.source);
  const artistId = input.artistId.trim();
  if (!isValidArtistId(source, artistId)) return ["sing"];
  if (source !== "qq") return ["sing"];

  const nonSingRoles = ARTIST_ROLES.filter((role) => role !== "sing");
  const checks = await Promise.all(
    nonSingRoles.map(async (role): Promise<ArtistRole | null> => {
      try {
        const page = await getArtistSongs({
          source: "qq",
          artistId,
          role,
          sort: "hot",
          pageSize: 1,
        });
        return page.items.length > 0 ? role : null;
      } catch {
        return null;
      }
    }),
  );
  return ["sing", ...checks.filter((role): role is ArtistRole => role !== null)];
}

export async function getArtistAlbums(input: {
  source: ArtistSource;
  artistId: string;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<ArtistAlbum>> {
  const source = assertArtistSource(input.source);
  const artistId = input.artistId.trim();
  if (!isValidArtistId(source, artistId)) {
    throw new Error("歌手标识无效");
  }
  const size = Math.min(100, Math.max(1, Math.trunc(input.pageSize ?? 30)));
  const cursor = parseCursor(source, input.nextKey);

  return cachedPublicLoad<ArtistPage<ArtistAlbum>>(
    source,
    "playlistDetail",
    ["artist-albums", artistId, cursor, size],
    Boolean(input.forceRefresh),
    (page) => page.items.length > 0 && page.items.every((item) => item.source === source),
    async (ctx) => {
      const body =
        source === "kg"
          ? await readArtistGateway(ctx, "artist/albums", {
              id: artistId,
              page: cursor,
              pagesize: size,
            })
          : source === "wy"
            ? await readArtistGateway(ctx, "artist/album", {
                id: artistId,
                offset: cursor,
                limit: size,
              })
            : await readArtistGateway(ctx, `singer/${artistId}/tabs/album`, {
                page: cursor,
                num: size,
              });

      const data = source === "qq" ? asRecord(body.data) : body;
      if (!data) throw new Error("专辑响应为空");

      const raw =
        source === "kg"
          ? asRecordArray(body.data)
          : source === "wy"
            ? asRecordArray(body.hotAlbums)
            : asRecordArray(asRecord(data.album_tab)?.albums);

      const items = dedupeBy(
        mapListChecked(raw, (row) => mapArtistAlbum(source, row)),
        (album) => `${album.source}:${album.id}`,
      );
      const total =
        readCount(data, "total") ??
        readCount(asRecord(data.artist), "albumSize");
      const explicitMore = readFlag(data, "more") ?? readFlag(data, "has_more");
      return buildArtistPage(source, cursor, size, raw.length, total, items, explicitMore);
    },
  );
}

export async function getArtistBiography(input: {
  source: ArtistSource;
  artistId: string;
  forceRefresh?: boolean;
}): Promise<ArtistBiography> {
  const source = assertArtistSource(input.source);
  const artistId = input.artistId.trim();
  if (!isValidArtistId(source, artistId)) {
    throw new Error("歌手标识无效");
  }

  const ctx = await captureRuntimeContext(source);
  const detail = await getArtistDetail({ source, artistId, forceRefresh: input.forceRefresh });

  const [descResult, honoursResult, similarResult] = await Promise.allSettled([
    (async (): Promise<Pick<ArtistBiography, "summary" | "attributes" | "sections">> => {
      if (source === "kg") {
        return {
          summary: detail.intro ?? null,
          attributes: detail.birthday ? [{ label: "生日", value: detail.birthday }] : [],
          sections: detail.sections,
        };
      }
      if (source === "wy") {
        const body = await readArtistGateway(ctx, "artist/desc", { id: artistId });
        const sections: ArtistBiographySection[] = [];
        for (const row of asRecordArray(body.introduction)) {
          const text = readStr(row, "txt");
          if (text) sections.push({ title: readStr(row, "ti"), text });
        }
        return {
          summary: readStr(body, "briefDesc") ?? detail.intro ?? null,
          attributes: [],
          sections,
        };
      }
      const body = await readArtistGateway(ctx, `singer/${artistId}/desc`);
      const parsed = extractQqDescBiography(body, artistId);
      return {
        summary: parsed.summary,
        attributes: parsed.attributes,
        sections: [],
      };
    })(),
    (async (): Promise<string[]> => {
      if (source === "kg") {
        const body = await readArtistGateway(ctx, "artist/honour", { id: artistId });
        return extractKgHonours(body);
      }
      if (source === "qq") {
        const body = await readArtistGateway(ctx, `singer/${artistId}/tabs/wiki`);
        return extractQqWikiHonours(body);
      }
      return [];
    })(),
    (async (): Promise<ArtistSummary[]> => {
      if (source === "wy") {
        const body = await readArtistGateway(ctx, "simi/artist", { id: artistId });
        const raw = asRecordArray(body.artists);
        return dedupeBy(
          mapListChecked(raw, (row) => mapArtistSummary("wy", row)),
          (item) => artistKey(item.ref.source, item.ref.id),
        );
      }
      if (source === "qq") {
        const body = await readArtistGateway(ctx, `singer/${artistId}/similar`);
        const raw = asRecordArray(asRecord(body.data)?.singerlist);
        return dedupeBy(
          mapListChecked(raw, (row) => mapArtistSummary("qq", row)),
          (item) => artistKey(item.ref.source, item.ref.id),
        );
      }
      return [];
    })(),
  ]);

  await verifyRuntimeContext(ctx);
  const baseBio =
    descResult.status === "fulfilled"
      ? descResult.value
      : {
          summary: detail.intro ?? null,
          attributes: detail.birthday ? [{ label: "生日", value: detail.birthday }] : [],
          sections: detail.sections,
        };

  return {
    summary: baseBio.summary,
    attributes: baseBio.attributes,
    sections: baseBio.sections,
    honours: honoursResult.status === "fulfilled" ? honoursResult.value : [],
    similarArtists: similarResult.status === "fulfilled" ? similarResult.value : [],
  };
}

export async function getAlbumDetail(input: {
  source: ArtistSource;
  albumId: string;
  fallback?: ArtistAlbum | null;
  forceRefresh?: boolean;
}): Promise<ArtistAlbumDetail> {
  const source = assertArtistSource(input.source);
  const albumId = input.albumId.trim();
  if (!isValidAlbumId(source, albumId)) {
    throw new Error("专辑标识无效");
  }

  return cachedPublicLoad<ArtistAlbumDetail>(
    source,
    "playlistDetail",
    ["album-detail", albumId],
    Boolean(input.forceRefresh),
    (value) => value.album.source === source && value.album.id === albumId,
    async (ctx) => {
      const body =
        source === "kg"
          ? await readArtistGateway(ctx, "album/detail", { id: albumId })
          : source === "wy"
            ? await readArtistGateway(ctx, "album", { id: albumId })
            : await readArtistGateway(ctx, `album/${albumId}/detail`);
      return mapArtistAlbumDetail(source, albumId, body, input.fallback);
    },
  );
}

export async function getAlbumTracks(input: {
  source: ArtistSource;
  albumId: string;
  nextKey?: string | null;
  pageSize?: number;
  forceRefresh?: boolean;
}): Promise<ArtistPage<Song>> {
  const source = assertArtistSource(input.source);
  const albumId = input.albumId.trim();
  if (!isValidAlbumId(source, albumId)) {
    throw new Error("专辑标识无效");
  }
  const size = Math.min(100, Math.max(1, Math.trunc(input.pageSize ?? 30)));
  const cursor = parseCursor(source, input.nextKey);

  return cachedPublicLoad<ArtistPage<Song>>(
    source,
    "playlistTracks",
    ["album-tracks", albumId, cursor, size],
    Boolean(input.forceRefresh),
    (page) => page.items.length > 0 && page.items.every((song) => song.source === source),
    async (ctx) => {
      const body =
        source === "kg"
          ? await readArtistGateway(ctx, "album/songs", {
              id: albumId,
              page: cursor,
              pagesize: size,
            })
          : source === "wy"
            ? await readArtistGateway(ctx, "album", { id: albumId })
            : await readArtistGateway(ctx, `album/${albumId}/songs`, {
                page: cursor,
                num: size,
              });

      const data = asRecord(body.data) ?? body;
      const raw =
        source === "kg"
          ? (() => {
              const songs = asRecordArray(data.songs);
              if (songs.length) return songs;
              const info = asRecordArray(data.info);
              if (info.length) return info;
              return asRecordArray(body.data);
            })()
          : source === "wy"
            ? asRecordArray(body.songs)
            : asRecordArray(data.song_list);

      const items = dedupeBy(
        mapListChecked(raw, (row) => mapArtistSong(source, row)),
        (song) => `${song.source}:${song.id}`,
      );
      if (source === "wy") {
        return {
          items,
          total: raw.length,
          hasMore: false,
          nextKey: null,
        };
      }
      const total =
        readCount(data, "total_num") ??
        readCount(data, "total") ??
        readCount(body, "total");
      const explicitMore = readFlag(data, "has_more");
      return buildArtistPage(source, cursor, size, raw.length, total, items, explicitMore);
    },
  );
}

async function resolveTrackDetailArtists(
  song: Pick<Song, "source" | "id" | "kgMixSongId">,
): Promise<ArtistRef[]> {
  if (!isArtistSource(song.source) || !isArtistSourceAvailable(song.source)) return [];
  const ticketNow = () => musicApiRouteTicket(getStartupServiceState().localMode ? undefined : getCachedBootstrapSync()?.musicSources);
  const ticket = ticketNow();
  const decision = resolveMusicApiRouteDecision(ticket, song.source, song.source === "kg" ? "metadataAux" : "metadata");
  const guard = () => requireMusicApiRouteCurrent(ticket, ticketNow());
  const direct = decision.route === "direct";
  const proxy = async (path: string, query: Record<string,string>) => readArtistGateway(await captureRuntimeContext(song.source as ArtistSource), path, query);
  recordDiagnostic("music_api_route","ok",{source:song.source,protocolSource:decision.protocolSource,routeMode:ticket.mode,apiRoute:decision.route,routeOperation:decision.operation});
  if (direct) prepareNativeDevice();

  if (song.source === "kg") {
    const mixId = typeof song.kgMixSongId === "string" ? song.kgMixSongId.trim() : "";
    if (!mixId) return [];
    const body = direct ? await nativeKgMixMetadata(mixId) : await proxy("krm/audio", {album_audio_id:mixId,fields:"base,authors.base"});
    guard();
    const refs: ArtistRef[] = [];
    for (const row of asRecordArray(body.data)) {
      if (readStr(asRecord(row.base), "album_audio_id") !== mixId) continue;
      for (const authorEntry of asRecordArray(row.authors)) {
        const author = asRecord(authorEntry.base) ?? authorEntry;
        const ref = createArtistRef("kg", readStr(author, "author_id"), readStr(author, "author_name"));
        if (ref) refs.push(ref);
      }
    }
    return dedupeBy(refs, (ref) => artistKey(ref.source, ref.id));
  }

  if (song.source === "wy") {
    const songId = String(song.id ?? "").trim();
    if (!/^[1-9][0-9]{0,19}$/.test(songId)) return [];
    const row = direct ? asRecord(await nativeWyDetail(songId)) : asRecordArray((await proxy("song/detail", {ids:songId})).songs).find(row => readStr(row,"id") === songId);
    guard();
    if (!row) return [];
    const refs: ArtistRef[] = [];
    for (const ar of asRecordArray(row.ar)) {
      const ref = createArtistRef("wy", readStr(ar, "id"), readStr(ar, "name"));
      if (ref) refs.push(ref);
    }
    return dedupeBy(refs, (ref) => artistKey(ref.source, ref.id));
  }

  const mid = String(song.id ?? "").trim();
  if (!mid) return [];
  const matched = direct ? asRecord(await nativeQqDetail(mid)) : asRecordArray(asRecord((await proxy("song/query_song", {value:mid})).data)?.tracks).find(row => readStr(row,"mid") === mid || readStr(row,"id") === mid);
  guard();
  if (!matched) return [];
  const refs: ArtistRef[] = [];
  for (const s of asRecordArray(matched.singer)) {
    const ref = createArtistRef("qq", readStr(s, "mid"), readStr(s, "name") ?? readStr(s, "title"));
    if (ref) refs.push(ref);
  }
  return dedupeBy(refs, (ref) => artistKey(ref.source, ref.id));
}

const resolutionDeps = {
  isSourceAvailable: isArtistSourceAvailable,
  searchExactSource: async (source: ArtistSource, keyword: string) =>
    (await searchArtists({ source, keyword, pageSize: 50 })).items,
  getArtistDetail: (source: ArtistSource, artistId: string) =>
    getArtistDetail({ source, artistId }),
  resolveTrackDetailArtists,
};

export async function resolveSongArtists(
  song: Pick<Song, "source" | "id" | "singer" | "kgMixSongId" | "artists">,
): Promise<ArtistRef[]> {
  return resolveArtistsFromSong(song, resolutionDeps);
}

export async function switchArtistSource(input: {
  targetSource: ArtistSource;
  artistName: string;
}): Promise<ArtistSwitchResult> {
  const target = assertArtistSource(input.targetSource);
  return resolveCrossSourceSwitch(target, input.artistName, resolutionDeps);
}
