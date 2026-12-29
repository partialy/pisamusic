import { publicRequestCache } from "../requestCache/cacheManager";
import { getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { canMusicSource, sanitizeMusicServiceExtra } from "../../src/musicQuality/musicSourceRuntime";
import { captureCommentAccount, isCurrentCommentAccount } from "./songCommentAccount";
import { commentEpoch, commentResource, recordCommentEvidence } from "./songCommentEvidence";
import { recordDiagnostic } from "../clientLogs/capture";
import type { CommentPage, CommentRequest, KgCommentIdentity, QqCommentIdentity } from "../../src/types/songComments";
import { musicApiRouteTicket, resolveMusicApiRouteDecision, requireMusicApiRouteCurrent } from "./native/routePolicy";
import { nativeKgAudioNameByHash, nativeKgComments, nativeWyComments, nativeWyCommentAccountId, nativeSearchRaw } from "./native/client";
import { nativeQqComments, nativeQqDetail } from "./native/qq/qqClient";
import { count, idPattern, mapComments, mapQqNativeCommentPage, numericIdentity, qqCursorPattern, qqIdentity, record, rows, scalar } from "./songCommentMappers";

const pageSize = 20;
const sortTypes = { recommend: 1, hot: 2, latest: 3 } as const;

const KG_HASH_FIELDS = ["FileHash", "HQFileHash", "SQFileHash", "ResFileHash", "SuperFileHash"] as const;

function matchKgMixSongId(lists: Record<string, unknown>[], hashes: string[]): string | null {
  const matches = lists
    .filter((item) => KG_HASH_FIELDS.some((key) => hashes.includes(scalar(item[key]).toLowerCase())))
    .map((item) => scalar(item.MixSongID))
    .filter((id) => idPattern.test(id));
  const ids = [...new Set(matches)];
  return ids.length === 1 ? ids[0] : null;
}

export async function resolveKgCommentId(song: KgCommentIdentity): Promise<string | null> {
  const hashes = [song?.id, song?.playRef].filter((v): v is string => typeof v === "string" && /^[0-9a-f]{32}$/i.test(v))
    .map((v) => v.toLowerCase());
  if (!hashes.length) return null;
  const keywords = [song?.artist, song?.title].filter((v) => typeof v === "string").join(" ").trim().slice(0, 240);
  if (keywords) {
    const response = await nativeSearchRaw("kg", keywords, 1, 20);
    const matched = matchKgMixSongId(rows(record(response?.data).lists), hashes);
    if (matched) return matched;
  }
  const audioName = await nativeKgAudioNameByHash(hashes[0]).catch(() => null);
  if (!audioName) return null;
  const fallbackResponse = await nativeSearchRaw("kg", audioName, 1, 30);
  return matchKgMixSongId(rows(record(fallbackResponse?.data).lists), hashes);
}

export async function resolveQqCommentId(song: QqCommentIdentity): Promise<string | null> {
  if (!song || typeof song.id !== "string") return null;
  const extra = sanitizeMusicServiceExtra("qq", { song_id: song.songId, songmid: song.songMid, song_type: song.songType });
  const numeric = numericIdentity(extra?.song_id) ?? numericIdentity(song.id);
  if (numeric) return numeric;
  const mid = [extra?.songmid, song.id].find(value => value && /^[A-Za-z0-9]{1,32}$/.test(value) && !/^\d+$/.test(value));
  if (!mid) return null;
  const track = await nativeQqDetail(mid);
  return numericIdentity(track?.id) ?? null;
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
  const decision = resolveMusicApiRouteDecision(ticket, source, "comments", true);
  recordDiagnostic("music_api_route", "ok", {
    source,
    routeMode: ticket.mode,
    apiRoute: decision.route,
    routeOperation: "comments",
  });

  const session = captureCommentAccount(source);
  const cookie=session?.cookie??"";
  const epoch=commentEpoch(source,songId);
  const ownerId=source==="wy"&&session ? await nativeWyCommentAccountId(cookie).catch(()=>null)??undefined : session?.userId||undefined;
  const readLive = async ():Promise<CommentPage> => {
    if (source === "qq") {
      const data = await nativeQqComments(songId, sort === "hot", page, pageSize, cursor, parent?.id,cookie);
      return mapQqNativeCommentPage(data, cursor, Boolean(parent),Boolean(session));
    }
    if (source === "kg" || source === "kg-lite") {
      const result = record(await nativeKgComments(songId, page, pageSize, parent?.specialId, parent?.id,cookie,source==="kg-lite"));
      if (scalar(result.status) !== "1" || scalar(result.err_code) !== "0") throw new Error("酷狗评论获取失败");
      const total = count(parent ? result.comments_num : result.count);
      const items = mapComments(result.list, true, !parent, ownerId, Boolean(session));
      const maxPage = count(result.maxPage);
      const resources=[...new Set([numericIdentity(result.childrenid),...items.map(item=>numericIdentity(item.specialId))].filter((v):v is string=>Boolean(v)))];
      return { items, total, hasMore: !!items.length && (maxPage ? page < maxPage : page * pageSize < total),resourceId:resources.length===1?resources[0]:undefined };
    }
    const result = record(await nativeWyComments(songId, sortTypes[sort], page, pageSize, cursor, cookie, parent?.id));
    if (scalar(result.code) !== "200" || !result.data) throw new Error("网易评论获取失败");
    const data = record(result.data);
    const nextCursor = scalar(parent ? data.time : data.cursor);
    const needsCursor = Boolean(parent || sort === "latest");
    const items = mapComments(data.comments, false, !parent, ownerId, Boolean(session));
    return {
      items,
      total: count(data.totalCount),
      hasMore: !!items.length && data.hasMore === true && (!needsCursor || idPattern.test(nextCursor) && nextCursor !== cursor),
      cursor: needsCursor && idPattern.test(nextCursor) ? nextCursor : undefined,
    };
  };

  const loader = async ():Promise<CommentPage> => {
    const result=await readLive();
    requireMusicApiRouteCurrent(ticket,musicApiRouteTicket(getCachedBootstrapSync()?.musicSources));
    if(commentEpoch(source,songId)!==epoch)throw new Error("评论已更新，请刷新");
    if(session){
      if(!isCurrentCommentAccount(session))throw new Error("评论账号已变化，请刷新");
      if(source==="wy"&&!ownerId)return result;
      if(!recordCommentEvidence(session,songId,parent?.id,parent?.specialId,result,epoch))throw new Error("评论已更新，请刷新");
      return {...result,accountRevision:session.revision,canSend:commentResource(session,songId)!==undefined};
    }
    return result;
  };
  const localMode = Boolean(getStartupServiceState().localMode);
  if (session || !canMusicSource(source, "play", getCachedBootstrapSync(), localMode) ||
      (source === "wy" && sort === "recommend")) return loader();
  const namespace = (localMode ? "local" : "online") + "|" + decision.cacheNamespace;
  const cached=await publicRequestCache.load<CommentPage>(parent ? "commentReplies" : "comments", namespace,
    [songId, sort, page, cursor, parent?.id, parent?.specialId, source === "qq" ? 7 : 5,epoch],
    result => result.items.length > 0 && result.items.every(item => !item.audioUrl && !item.images?.length &&
      !item.avatar.includes("?")),
    loader);
  if(commentEpoch(source,songId)!==epoch||captureCommentAccount(source))throw new Error("评论已变化，请刷新");
  return cached;
}
