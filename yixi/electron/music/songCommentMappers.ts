import { normalizeCommentMediaUrl } from "../../src/utils/commentMedia";
import type { CommentImage, CommentPage, SongComment } from "../../src/types/songComments";

export const idPattern = /^[1-9][0-9]{0,18}$/;
export const record = (value: unknown): Record<string, unknown> =>
  value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
export const rows = (value: unknown) => Array.isArray(value) ? value.map(record) : [];
export const scalar = (value: unknown) => typeof value === "string" || typeof value === "number" ? String(value) : "";
export const count = (value: unknown) => Math.max(0, Number(scalar(value)) || 0);
export const numericIdentity = (value: unknown) => {
  const id = scalar(value);
  return (typeof value !== "number" || Number.isSafeInteger(value)) && idPattern.test(id) ? id : null;
};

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

export function explicitCommentBool(value:unknown):boolean|undefined {
  return value===true||value===1||value==="1"||value==="true"?true:value===false||value===0||value==="0"||value==="false"?false:undefined;
}
export function mapComments(value: unknown, kg: boolean, main: boolean, ownerId?: string, authenticated=false): SongComment[] {
  return rows(value).map((row) => {
    const user = record(row.user);
    const avatar = scalar(kg ? row.user_pic : user.avatarUrl);
    const firstBeReplied = !kg && !main ? rows(row.beReplied)[0] : undefined;
    const targetUser = record(firstBeReplied?.user);
    const authorId = numericIdentity(kg ? row.user_id : user.userId);
    return {
      id: numericIdentity(kg ? row.id : row.commentId) ?? "",
      author: scalar(kg ? row.user_name : user.nickname),
      avatar: /^https?:\/\//i.test(avatar) ? avatar : "",
      content: scalar(row.content),
      time: scalar(kg ? row.addtime : row.time),
      likes: count(kg ? record(row.like).count : row.likedCount),
      replyCount: count(kg ? row.reply_num : record(row.showFloorComment).replyCount),
      specialId: scalar(row.special_child_id),
      replyTo: scalar(targetUser.nickname).trim() || null,
      authorId,
      ...(authenticated ? {ownedByMe: ownerId && authorId ? ownerId===authorId : undefined, likedByMe: !kg && ownerId ? explicitCommentBool(row.liked) : undefined} : {}),
      replyToAuthorId: !main ? numericIdentity(kg ? row.puser_id : targetUser.userId) : null,
      replyToCommentId: !main ? numericIdentity(kg
        ? (scalar(row.pid) === "0" ? row.tid : row.pid) : firstBeReplied?.beRepliedCommentId) : null,
      ...mediaFields(row, kg, main),
    };
  }).filter((item) => idPattern.test(item.id));
}

// QQ 的评论 ID 和序号是两个字段，序号参与分页且必须保留字符串精度。
export const qqIdentity = (value: unknown) =>
  typeof value === "string" && /^[^\s\p{Cc}]{1,256}$/u.test(value) ? value : null;
export const qqCursorPattern = /^[0-9]{1,32}$/;
const qqTimestamp = (value: unknown) => {
  const seconds = Number(scalar(value));
  return Number.isSafeInteger(seconds) && seconds > 0 && seconds <= 9_999_999_999 ? String(seconds * 1000) : "";
};
const qqAvatar = (value: unknown) => {
  const url = scalar(value);
  return url.startsWith("//") ? "https:" + url : /^https?:\/\//i.test(url) ? url : "";
};

function qqReplyTarget(target: Record<string, unknown> | undefined) {
  return {
    replyTo: scalar(target?.Nick).trim() || null,
    replyToAuthorId: qqIdentity(target?.EncryptUin),
    replyToCommentId: qqIdentity(target?.CmId),
  };
}

export function mapQqCommentPage(data: Record<string, unknown>, cursor?: string, isThread = false): CommentPage {
  if (!Array.isArray(data.comments)) throw new Error("QQ 评论响应格式无效");
  const raw = rows(data.comments);
  const items = new Map<string, SongComment>();
  for (const row of raw) {
    const id = qqIdentity(row.cmid);
    if (!id) continue;
    items.set(id, {
      id, author: scalar(row.nick), avatar: qqAvatar(row.avatar), content: scalar(row.content),
      time: qqTimestamp(row.pub_time), likes: count(row.praise_num), specialId: "", authorId: qqIdentity(row.encrypt_uin),
      replyCount: isThread ? 0 : count(row.reply_cnt),
      ...(isThread ? qqReplyTarget(rows(row.replied_comments)[0]) : {}),
    });
  }
  const seq = raw.at(-1)?.seq_no;
  const nextCursor = typeof seq === "string" && qqCursorPattern.test(seq) ? seq : undefined;
  const hasMore = items.size > 0 && (data.has_more === true || ["1", "true"].includes(scalar(data.has_more))) &&
    Boolean(nextCursor && nextCursor !== cursor);
  return { items: [...items.values()], total: count(isThread ? data.total : data.total_cm_num), hasMore, cursor: hasMore ? nextCursor : undefined };
}

export function mapQqNativeCommentPage(data: Record<string, unknown>, cursor?: string, isThread = false, authenticated=false): CommentPage {
  const listObj = record(data.CommentList);
  if (!Array.isArray(listObj.Comments)) throw new Error("QQ 评论响应格式无效");
  const raw = rows(listObj.Comments);
  const items = new Map<string, SongComment>();
  for (const row of raw) {
    const id = qqIdentity(row.CmId);
    if (!id) continue;
    items.set(id, {
      id, author: scalar(row.Nick), avatar: qqAvatar(row.Avatar), content: scalar(row.Content),
      time: qqTimestamp(row.PubTime), likes: count(row.PraiseNum), specialId: "", authorId: qqIdentity(row.EncryptUin),
      replyCount: isThread ? 0 : count(row.ReplyCnt),
      ...(authenticated?{ownedByMe:explicitCommentBool(row.IsSelf),likedByMe:explicitCommentBool(row.IsPraised)}:{}),
      ...(isThread ? qqReplyTarget(rows(row.RepliedComments)[0]) : {}),
    });
  }
  const seq = raw.at(-1)?.SeqNo;
  const nextCursor = typeof seq === "string" && qqCursorPattern.test(seq) ? seq : undefined;
  const hasMore = items.size > 0 && (listObj.HasMore === true || ["1", "true"].includes(scalar(listObj.HasMore))) &&
    Boolean(nextCursor && nextCursor !== cursor);
  return { items: [...items.values()], total: count(isThread ? listObj.Total : data.TotalCmNum), hasMore, cursor: hasMore ? nextCursor : undefined };
}
