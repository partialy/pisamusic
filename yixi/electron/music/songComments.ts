import { publicRequestCache } from "../requestCache/cacheManager";
import { getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { getRuntimeEndpointsCached, requestSignedGateway } from "../system/systemClient";
import { requestSignedGatewayWithCookie } from "../cookie/cookieRequest";
import { getUserCookie } from "../cookie/cookieService";
import { parseCookieHeader } from "../cookie/cookieStore";
import { normalizeCommentMediaUrl } from "../../src/utils/commentMedia";
import type { CommentImage, CommentPage, CommentRequest, KgCommentIdentity, SongComment } from "../../src/types/songComments";

const pageSize = 20;
const sortTypes = { recommend: 1, hot: 2, latest: 3 } as const;
const idPattern = /^[1-9][0-9]{0,18}$/;
const record = (value: unknown): Record<string, unknown> =>
  value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
const rows = (value: unknown) => Array.isArray(value) ? value.map(record) : [];
const scalar = (value: unknown) => typeof value === "string" || typeof value === "number" ? String(value) : "";
const count = (value: unknown) => Math.max(0, Number(scalar(value)) || 0);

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
  const { kgServer } = await getRuntimeEndpointsCached();
  const response = await request(kgServer, "search", { keywords, page: 1, pagesize: 20 });
  if (scalar(response.status) !== "1") throw new Error("酷狗歌曲查询失败");
  const matches = rows(record(response.data).lists)
    .filter((item) => ["FileHash", "HQFileHash", "SQFileHash", "SuperFileHash"].some((key) => hashes.includes(scalar(item[key]).toLowerCase())))
    .map((item) => scalar(item.MixSongID)).filter((id) => idPattern.test(id));
  const ids = [...new Set(matches)];
  return ids.length === 1 ? ids[0] : null;
}

export async function listSongComments(input: CommentRequest): Promise<CommentPage> {
  if (!input || (input.source !== "kg" && input.source !== "wy") ||
      typeof input.songId !== "string" || !idPattern.test(input.songId) ||
      !Number.isSafeInteger(input.page) || input.page < 1 || !Object.hasOwn(sortTypes, input.sort) ||
      (input.cursor !== undefined && (typeof input.cursor !== "string" || !idPattern.test(input.cursor))) ||
      (input.parent && (typeof input.parent.id !== "string" || !idPattern.test(input.parent.id) ||
        (input.source === "kg" && (typeof input.parent.specialId !== "string" || !idPattern.test(input.parent.specialId)))))) {
    throw new Error("评论参数无效");
  }

  const { source, songId, parent, page, cursor, sort } = input;
  const { kgServer, wyServer } = await getRuntimeEndpointsCached();
  const loader = () => readLiveComments(input, kgServer, wyServer);
  const localMode = Boolean(getStartupServiceState().localMode);
  if (!canMusicSource(source, "play", getCachedBootstrapSync(), localMode) ||
      (source === "wy" && !parent && sort === "recommend")) return loader();
  const namespace = (localMode ? "local" : "online") + "|" + source + "|" + (source === "kg" ? kgServer : wyServer);
  return publicRequestCache.load<CommentPage>(parent ? "commentReplies" : "comments", namespace,
    [songId, sort, page, cursor, parent?.id, parent?.specialId],
    result => result.items.length > 0 && result.items.every(item => !item.audioUrl && !item.images?.length && !item.avatar.includes("?")),
    loader);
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

function positive(value: unknown): number | undefined {
  const n = Number(scalar(value));
  return Number.isSafeInteger(Math.round(n)) && n > 0 ? Math.round(n) : undefined;
}

function mediaFields(row: Record<string, unknown>, kg: boolean, main: boolean): Pick<SongComment, "images" | "audioUrl" | "durationMs" | "transcript"> {
  const empty = { images: null, audioUrl: null, durationMs: null, transcript: null };
  if (!main) return empty;
  if (kg) {
    const images = rows(row.images).flatMap((image): CommentImage[] => {
      const url = normalizeCommentMediaUrl(scalar(image.url), "image");
      return url ? [{ url, width: positive(image.width), height: positive(image.height) }] : [];
    });
    return { ...empty, images: images.length ? images : null };
  }
  const resource = record(row.contentResource);
  if (scalar(resource.resourceType) !== "1014") return empty;
  const audioUrl = normalizeCommentMediaUrl(scalar(resource.url), "voice");
  const ext = record(row.voiceExt);
  const seconds = Number(scalar(resource.duration));
  return { ...empty, audioUrl, durationMs: positive(row.voiceDurationMillSecond) ?? positive(seconds * 1000) ?? null,
    transcript: ext.asrFinished === true && typeof ext.asrText === "string" && ext.asrText.trim() ? ext.asrText : null };
}

export function mapComments(value: unknown, kg: boolean, main: boolean): SongComment[] {
  return rows(value).map((row) => {
    const user = record(row.user);
    const avatar = scalar(kg ? row.user_pic : user.avatarUrl);
    const firstBeReplied = !kg && !main ? rows(row.beReplied)[0] : undefined;
    const replyTo = firstBeReplied ? scalar(record(firstBeReplied.user).nickname).trim() || null : null;
    return {
      id: scalar(kg ? row.id : row.commentId),
      author: scalar(kg ? row.user_name : user.nickname),
      avatar: /^https?:\/\//i.test(avatar) ? avatar : "",
      content: scalar(row.content),
      time: scalar(kg ? row.addtime : row.time),
      likes: count(kg ? record(row.like).count : row.likedCount),
      replyCount: count(kg ? row.reply_num : record(row.showFloorComment).replyCount),
      specialId: scalar(row.special_child_id),
      replyTo,
      ...mediaFields(row, kg, main),
    };
  }).filter((item) => idPattern.test(item.id));
}
