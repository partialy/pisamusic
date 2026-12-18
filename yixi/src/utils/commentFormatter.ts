import type { SongComment } from "../types/songComments";

export interface ParsedReplyContent {
  replyTo: string | null;
  body: string;
}

export interface CommentTextSegment {
  type: "text" | "badge";
  value: string;
}

const REPLY_CHAIN_REGEX = /^([\s\S]*?)\s*\/\/@[^:：\r\n]+[:：][\s\S]*$/;
const BRACKET_TOKEN_REGEX = /\[([^\[\]\r\n]{1,12})\]/g;

const EMOJI_MAP: Record<string, string> = {
  大哭: "😭", 哭哭: "😢", 流泪: "😢", 哀伤: "😔", 难过: "😞",
  委屈: "🥺", 可怜: "🥺", 心碎: "💔", 感动: "🥹", 泪目: "🥹",
  微笑: "🙂", 开心: "😊", 大笑: "😄", 偷笑: "🤭", 憨笑: "😁",
  呲牙: "😁", 坏笑: "😏", 奸笑: "😏", 笑哭: "😂", 破涕为笑: "😂",
  可爱: "🥰", 装可爱: "😚", 亲亲: "😘", 色: "😍", 爱心: "❤️",
  红心: "❤️", 紫心: "💜", 蓝心: "💙", 橙心: "🧡", 绿心: "💚",
  黄心: "💛", 黑心: "🖤", 白心: "🤍", 比心: "🫰", 抱抱: "🤗",
  抱抱你: "🫂", 调皮: "😜", 害羞: "😳", 发呆: "😶", 呆: "😶",
  惊讶: "😲", 惊呆: "🤯", 惊恐: "😱", 冷汗: "😰", 尴尬: "😅",
  抓狂: "😫", 晕: "😵", 晕眩: "😵", 困: "😴", 睡: "😴",
  睡着: "😴", 闭嘴: "🤐", 嘘: "🤫", 吐: "🤮", 吐血: "🩸",
  白眼: "🙄", 鄙视: "😒", 傲慢: "😤", 怒: "😡", 生气: "😠",
  发怒: "😡", 撇嘴: "😕", 皱眉: "😟", 衰: "🫠", 唉: "😮‍💨",
  无语: "😑", 疑问: "❓", 阴险: "😈", 抠鼻: "🤧", 敲打: "🔨",
  奋斗: "💪", 加油: "💪", 机智: "🧐", 口罩: "😷", 拜: "🙏",
  祈祷: "🙏", 许愿: "🌠", 抱拳: "🙏", 握手: "🤝", 胜利: "✌️",
  耶: "✌️", 强: "👍", 赞: "👍", 点赞: "👍", 很棒: "👍",
  鼓掌: "👏", "666": "🤙", 捂脸: "🤦", 偷乐: "😆",
  狗头: "🐶", 狗狗: "🐶", 猪头: "🐷", 肥鸭: "🦆",
  玫瑰: "🌹", 花: "🌸", 鲜花: "💐", 凋谢: "🥀",
  吃瓜: "🍉", 咖啡: "☕", 干杯: "🍻", 礼物: "🎁",
  蛋糕: "🎂", 生日: "🎂", 太阳: "☀️", 月亮: "🌙",
  星星: "⭐", 火: "🔥", 幽灵: "👻", 圣诞: "🎄",
  锦鲤: "🎏", 好运: "🍀", 早安: "🌅", 晚安: "🌙",
  听歌: "🎧", 欣赏音乐: "🎵", EMO听歌: "🎧", 音乐: "🎵", 音符: "🎶",
};

const STICKER_BADGE_SET = new Set([
  "超绝", "认可", "超好听", "多多调皮", "神曲", "循环", "单曲循环",
  "上头", "绝绝子", "入坑", "好听", "爆赞", "真香", "太棒了",
  "爱了", "绝了", "心动", "治愈", "催泪", "破防", "宝藏", "满分", "封神",
]);

function pad2(n: number): string {
  return String(n).padStart(2, "0");
}

type ThreadOwner = Pick<SongComment, "id" | "authorId">;

export function isByThreadOwner(reply: SongComment, parent?: ThreadOwner): boolean {
  return Boolean(reply.authorId && reply.authorId === parent?.authorId);
}

export function isReplyToThreadOwner(reply: SongComment, parent?: ThreadOwner): boolean {
  if (!parent) return false;
  return Boolean((reply.replyToCommentId && reply.replyToCommentId === parent.id) ||
    (reply.replyToAuthorId && reply.replyToAuthorId === parent.authorId));
}

export function sortRepliesByLikes(replies: readonly SongComment[]): SongComment[] {
  return [...replies].sort((a, b) => b.likes - a.likes);
}

export function resolveReplyNames(replies: readonly SongComment[]): Map<string, string> {
  const byCommentId = new Map(replies.map((reply) => [reply.id, reply] as const));
  const byAuthorId = new Map<string, string>();
  for (const reply of replies) {
    const name = reply.author.trim();
    if (reply.authorId && name) byAuthorId.set(reply.authorId, name);
  }

  const names = new Map<string, string>();
  for (const reply of replies) {
    const authorId = reply.replyToAuthorId;
    const target = reply.replyToCommentId ? byCommentId.get(reply.replyToCommentId) : undefined;
    const matchedTarget = !authorId || !target?.authorId || target.authorId === authorId ? target : undefined;
    const lookupId = authorId ?? matchedTarget?.authorId;
    const name = (lookupId && byAuthorId.get(lookupId)) || matchedTarget?.author.trim() || reply.replyTo?.trim();
    if (name) names.set(reply.id, name);
  }
  return names;
}

export function parseReplyContent(
  rawContent: string,
  repliesToOwner: boolean,
  replyToName?: string | null,
  hasReplyTarget = false,
): ParsedReplyContent {
  const raw = (rawContent || "").trim();
  const body = raw.match(REPLY_CHAIN_REGEX)?.[1].trim();
  if (repliesToOwner) return { replyTo: null, body: body || raw };
  const target = replyToName?.trim() || (hasReplyTarget || body ? "该用户" : null);
  return { replyTo: target, body: body || raw };
}

export function formatCommentTime(rawTime: string, now: Date = new Date()): string {
  const text = String(rawTime ?? "").trim();
  if (!text || text === "0") return "";

  let date: Date | null = null;
  let hasTime = true;

  if (/^\d{10,13}$/.test(text)) {
    const num = Number(text);
    const ms = text.length <= 10 ? num * 1000 : num;
    const d = new Date(ms);
    if (!Number.isNaN(d.getTime())) date = d;
  } else {
    const m = text.match(/^(\d{4})[-/](\d{1,2})[-/](\d{1,2})(?:[T\s](\d{1,2}):(\d{1,2})(?::(\d{1,2}))?)?$/);
    if (m) {
      hasTime = m[4] !== undefined;
      const d = new Date(
        Number(m[1]),
        Number(m[2]) - 1,
        Number(m[3]),
        m[4] !== undefined ? Number(m[4]) : 0,
        m[5] !== undefined ? Number(m[5]) : 0,
        m[6] !== undefined ? Number(m[6]) : 0,
      );
      if (!Number.isNaN(d.getTime())) date = d;
    }
  }

  if (!date) {
    return text.replace(/(\d{1,2}:\d{2}):\d{2}\b/, "$1");
  }

  const hm = `${pad2(date.getHours())}:${pad2(date.getMinutes())}`;
  const md = `${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`;
  const ymd = `${date.getFullYear()}-${md}`;

  const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const yesterdayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1).getTime();
  const targetDayStart = new Date(date.getFullYear(), date.getMonth(), date.getDate()).getTime();

  if (targetDayStart === todayStart) return hasTime ? hm : "今天";
  if (targetDayStart === yesterdayStart) return hasTime ? `昨天 ${hm}` : "昨天";
  if (date.getFullYear() === now.getFullYear()) return hasTime ? `${md} ${hm}` : md;
  return hasTime ? `${ymd} ${hm}` : ymd;
}

export function formatCommentLikes(likes: number): string {
  if (likes < 10_000) return likes.toLocaleString("en-US");
  return `${(likes / 10_000).toFixed(1).replace(/\.0$/, "")}w`;
}

export function formatVoiceDuration(sec: number): string {
  const safe = Math.max(0, Math.floor(sec));
  return `${pad2(Math.floor(safe / 60))}:${pad2(safe % 60)}`;
}

export function tokenizeCommentText(text: string): CommentTextSegment[] {
  if (!text) return [];
  const segments: CommentTextSegment[] = [];
  let cursor = 0;
  let textBuffer = "";

  const flushText = () => {
    if (textBuffer) {
      segments.push({ type: "text", value: textBuffer });
      textBuffer = "";
    }
  };

  BRACKET_TOKEN_REGEX.lastIndex = 0;
  for (const match of text.matchAll(BRACKET_TOKEN_REGEX)) {
    const index = match.index ?? 0;
    if (index > cursor) {
      textBuffer += text.slice(cursor, index);
    }
    const tokenName = match[1];
    const emoji = EMOJI_MAP[tokenName];
    if (emoji) {
      textBuffer += emoji;
    } else if (STICKER_BADGE_SET.has(tokenName)) {
      flushText();
      segments.push({ type: "badge", value: tokenName });
    } else {
      textBuffer += match[0];
    }
    cursor = index + match[0].length;
  }

  if (cursor < text.length) {
    textBuffer += text.slice(cursor);
  }
  flushText();
  return segments;
}
