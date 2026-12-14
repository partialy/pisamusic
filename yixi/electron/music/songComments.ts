import { publicRequestCache } from "../requestCache/cacheManager";
import { getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { canMusicSource, sanitizeMusicServiceExtra } from "../../src/musicQuality/musicSourceRuntime";
import { getRuntimeEndpointsCached, requestSignedGateway } from "../system/systemClient";
import { requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { getUserCookie } from "../cookie/cookieService";
import { parseCookieHeader } from "../cookie/cookieStore";
import { recordDiagnostic } from "../clientLogs/capture";
import type { CommentPage, CommentRequest, KgCommentIdentity, QqCommentIdentity } from "../../src/types/songComments";
import { musicApiRouteTicket, resolveMusicApiRouteDecision, requireMusicApiRouteCurrent } from "./native/routePolicy";
import { nativeKgComments, nativeWyComments, nativeSearchRaw } from "./native/client";
import { nativeQqComments, nativeQqDetail } from "./native/qq/qqClient";
import { resolveMusicServiceBaseUrl } from "./musicServiceClient";
import { unwrapQqData } from "./qqSearchAdapter";
import { count, idPattern, mapComments, mapQqCommentPage, mapQqNativeCommentPage, numericIdentity, qqCursorPattern, qqIdentity, record, rows, scalar } from "./songCommentMappers";

const pageSize = 20;
const sortTypes = { recommend: 1, hot: 2, latest: 3 } as const;

async function request(base: string, route: string, params: Record<string, string | number | undefined>, wyMain = false) {
  const url = new URL(route, base.endsWith("/") ? base : base + "/");
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) url.searchParams.set(key, String(value));
  }
  if (wyMain) {
    const values = parseCookieHeader(getUserCookie("wy"));
    values.set("os", "android");
    values.set("appver", "9.6.22");
    const cookie = [...values].map(([key, value]) => `${key}=${value}`).join("; ");
    return record((await requestSignedGatewayWithCookie<unknown>(url.href, { cookie })).data);
  }
  return record(await requestSignedGateway<unknown>(url.href));
}

export async function resolveKgCommentId(song: KgCommentIdentity): Promise<string | null> {
  const hashes = [song?.id, song?.playRef].filter((v): v is string => typeof v === "string" && /^[0-9a-f]{32}$/i.test(v))
    .map((v) => v.toLowerCase());
  const keywords = [song?.artist, song?.title].filter((v) => typeof v === "string").join(" ").trim().slice(0, 240);
  if (!hashes.length || !keywords) return null;
  const decision = resolveMusicApiRouteDecision(musicApiRouteTicket(getCachedBootstrapSync()?.musicSources), "kg", "comments");
  if (decision.route === "direct") {
    const response = await nativeSearchRaw("kg", keywords, 1, 20);
    const matches = rows(record(response?.data).lists)
      .filter((item) => ["FileHash", "HQFileHash", "SQFileHash", "SuperFileHash"].some((key) => hashes.includes(scalar(item[key]).toLowerCase())))
      .map((item) => scalar(item.MixSongID)).filter((id) => idPattern.test(id));
    const ids = [...new Set(matches)];
    return ids.length === 1 ? ids[0] : null;
  }
  const { kgServer } = await getRuntimeEndpointsCached();
  const response = await request(kgServer, "search", { keywords, page: 1, pagesize: 20 });
  if (scalar(response.status) !== "1") throw new Error("酷狗歌曲查询失败");
  const matches = rows(record(response.data).lists)
    .filter((item) => ["FileHash", "HQFileHash", "SQFileHash", "SuperFileHash"].some((key) => hashes.includes(scalar(item[key]).toLowerCase())))
    .map((item) => scalar(item.MixSongID)).filter((id) => idPattern.test(id));
  const ids = [...new Set(matches)];
  return ids.length === 1 ? ids[0] : null;
}

export async function resolveQqCommentId(song: QqCommentIdentity): Promise<string | null> {
  if (!song || typeof song.id !== "string") return null;
  const extra = sanitizeMusicServiceExtra("qq", { song_id: song.songId, songmid: song.songMid, song_type: song.songType });
  const numeric = numericIdentity(extra?.song_id) ?? numericIdentity(song.id);
  if (numeric) return numeric;
  const mid = [extra?.songmid, song.id].find(value => value && /^[A-Za-z0-9]{1,32}$/.test(value) && !/^\d+$/.test(value));
  if (!mid) return null;
  const decision = resolveMusicApiRouteDecision(musicApiRouteTicket(getCachedBootstrapSync()?.musicSources), "qq", "comments");
  if (decision.route === "direct") {
    const track = await nativeQqDetail(mid);
    return numericIdentity(track?.id) ?? null;
  }
  const base = resolveMusicServiceBaseUrl("qq", "play");
  if (!base) throw new Error("QQ 音乐暂不可用");
  const result = unwrapQqData(await request(base, "qq/song/query_song", { value: mid, song_type: extra?.song_type }));
  const ids = new Set(rows(result.tracks).filter(track => track.mid === mid).map(track => numericIdentity(track.id)).filter(Boolean));
  return ids.size === 1 ? [...ids][0] ?? null : null;
}

function validCommentParent({ source, parent }: CommentRequest): boolean {
  if (parent === undefined) return true;
  if (!parent || typeof parent.id !== "string") return false;
  if (source === "qq") return Boolean(qqIdentity(parent.id));
  return idPattern.test(parent.id) && ((source !== "kg" && source !== "kg-lite") ||
    (typeof parent.specialId === "string" && idPattern.test(parent.specialId)));
}

export async function listSongComments(input: CommentRequest): Promise<CommentPage> {
  if (!input || (input.source !== "kg" && input.source !== "kg-lite" && input.source !== "wy" && input.source !== "qq") ||
      typeof input.songId !== "string" || !idPattern.test(input.songId) ||
      !Number.isSafeInteger(input.page) || input.page < 1 || !Object.hasOwn(sortTypes, input.sort) ||
      (input.cursor !== undefined && (typeof input.cursor !== "string" ||
        !(input.source === "qq" ? qqCursorPattern : idPattern).test(input.cursor))) ||
      (input.source === "qq" && (input.sort === "recommend" || (input.page > 1 && !input.cursor))) ||
      !validCommentParent(input)) {
    throw new Error("评论参数无效");
  }

  const ticket = musicApiRouteTicket(getCachedBootstrapSync()?.musicSources);
  const { source, songId, parent, page, cursor, sort } = input;
  const decision = resolveMusicApiRouteDecision(ticket, source, "comments");
  recordDiagnostic("music_api_route", "ok", {
    source,
    protocolSource: decision.protocolSource,
    routeMode: ticket.mode,
    apiRoute: decision.route,
    routeOperation: "comments",
  });

  const guard = () => requireMusicApiRouteCurrent(ticket, musicApiRouteTicket(getCachedBootstrapSync()?.musicSources));
  const loadLive = async () => {
    if (decision.route === "direct") {
      if (source === "qq") {
        const data = await nativeQqComments(songId, sort === "hot", page, pageSize, cursor, parent?.id);
        return mapQqNativeCommentPage(data, cursor, Boolean(parent));
      }
      if (source === "kg" || source === "kg-lite") {
        const result = record(await nativeKgComments(songId, page, pageSize, parent?.specialId, parent?.id));
        if (scalar(result.status) !== "1" || scalar(result.err_code) !== "0") throw new Error("酷狗评论获取失败");
        const total = count(parent ? result.comments_num : result.count);
        const items = mapComments(result.list, true, !parent);
        const maxPage = count(result.maxPage);
        return { items, total, hasMore: !!items.length && (maxPage ? page < maxPage : page * pageSize < total) };
      }
      const cookie = getUserCookie("wy");
      const result = record(await nativeWyComments(songId, sortTypes[sort], page, pageSize, cursor, cookie, parent?.id));
      if (scalar(result.code) !== "200" || !result.data) throw new Error("网易评论获取失败");
      const data = record(result.data);
      const nextCursor = scalar(parent ? data.time : data.cursor);
      const needsCursor = Boolean(parent || sort === "latest");
      const items = mapComments(data.comments, false, !parent);
      return {
        items,
        total: count(data.totalCount),
        hasMore: !!items.length && data.hasMore === true && (!needsCursor || idPattern.test(nextCursor) && nextCursor !== cursor),
        cursor: needsCursor && idPattern.test(nextCursor) ? nextCursor : undefined,
      };
    }
    const { kgServer, wyServer } = await getRuntimeEndpointsCached();
    const qqServer = source === "qq" ? resolveMusicServiceBaseUrl("qq", "play") : null;
    if (source === "qq" && !qqServer) throw new Error("QQ 音乐暂不可用");
    return qqServer ? readQqComments(input, qqServer) : readLiveComments(input, kgServer, wyServer);
  };

  const loader = async () => { const result = await loadLive(); guard(); return result; };
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(source, "play", getCachedBootstrapSync(), localMode) ||
      (source === "wy" && !parent && sort === "recommend")) return loader();
  const namespace = (localMode ? "local" : "online") + "|" + decision.cacheNamespace;
  const result = await publicRequestCache.load<CommentPage>(parent ? "commentReplies" : "comments", namespace,
    [songId, sort, page, cursor, parent?.id, parent?.specialId, source === "qq" ? 5 : 3],
    result => result.items.length > 0 && result.items.every(item => !item.audioUrl && !item.images?.length &&
      !item.avatar.includes("?")),
    loader);
  guard();
  return result;
}

async function readQqComments({ songId, sort, page, cursor, parent }: CommentRequest, base: string): Promise<CommentPage> {
  const action = parent ? "replies" : sort === "hot" ? "hot" : "new";
  const result = await request(base, `qq/song/${songId}/comments/${action}`, {
    ...(parent ? { root_cm_id: parent.id } : { biz_type: 1 }),
    page_num: page, page_size: pageSize, last_comment_seq_no: cursor,
  }).catch((error: unknown) => {
    if (parent && error instanceof Error && "status" in error && error.status === 404) {
      throw Object.assign(new Error("QQ 回复接口暂不可用，请重试"), { status: error.status, cause: error });
    }
    throw error;
  });
  const data = unwrapQqData(result);
  return mapQqCommentPage(data, cursor, Boolean(parent));
}

async function readLiveComments(input: CommentRequest, kgServer: string, wyServer: string): Promise<CommentPage> {
  const { source, songId, parent, page, cursor, sort } = input;
  if (source === "kg") {
    const result = await request(kgServer, parent ? "comment/floor" : "comment/music", {
      mixsongid: songId, page, pagesize: pageSize, special_id: parent?.specialId, tid: parent?.id,
    });
    if (scalar(result.status) !== "1" || scalar(result.err_code) !== "0") throw new Error("酷狗评论获取失败");
    const total = count(parent ? result.comments_num : result.count);
    const items = mapComments(result.list, true, !parent);
    const maxPage = count(result.maxPage);
    return { items, total, hasMore: !!items.length && (maxPage ? page < maxPage : page * pageSize < total) };
  }

  const result = await request(wyServer, parent ? "comment/floor" : "comment/new", parent
    ? { id: songId, type: 0, parentCommentId: parent.id, limit: pageSize, time: cursor }
    : { id: songId, type: 0, sortType: sortTypes[sort], pageNo: page, pageSize, cursor }, !parent);
  if (scalar(result.code) !== "200" || !result.data) throw new Error("网易评论获取失败");
  const data = record(result.data);
  const nextCursor = scalar(parent ? data.time : data.cursor);
  const needsCursor = Boolean(parent || sort === "latest");
  const items = mapComments(data.comments, false, !parent);
  return {
    items,
    total: count(data.totalCount),
    hasMore: !!items.length && data.hasMore === true && (!needsCursor || idPattern.test(nextCursor) && nextCursor !== cursor),
    cursor: needsCursor && idPattern.test(nextCursor) ? nextCursor : undefined,
  };
}
