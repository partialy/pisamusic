export type CommentSource = "kg" | "kg-lite" | "wy" | "qq";
export function isSongCommentSource(source: unknown): source is CommentSource {
  return source === "kg" || source === "kg-lite" || source === "wy" || source === "qq";
}
export type CommentSort = "recommend" | "hot" | "latest";

export interface CommentImage { url: string; width?: number; height?: number }

export type CommentVoiceState = "IDLE" | "LOADING" | "PLAYING" | "PAUSED" | "ERROR";

export interface SongComment {
  id: string;
  author: string;
  avatar: string;
  content: string;
  time: string;
  likes: number;
  replyCount: number;
  specialId: string;
  replyTo?: string | null;
  images?: CommentImage[] | null;
  audioUrl?: string | null;
  durationMs?: number | null;
  transcript?: string | null;
  authorId?: string | null;
  replyToAuthorId?: string | null;
  replyToCommentId?: string | null;
  ownedByMe?: boolean;
  likedByMe?: boolean;
}

export interface CommentRequest {
  source: CommentSource;
  songId: string;
  sort: CommentSort;
  page: number;
  cursor?: string;
  parent?: Pick<SongComment, "id" | "specialId">;
  selectedLiteId?: string;
}

export interface CommentPage {
  items: SongComment[];
  total: number;
  hasMore: boolean;
  cursor?: string;
  resourceId?: string;
  accountRevision?: string;
  canSend?: boolean;
}

export interface CommentWriteRequest {
  source: CommentSource;
  songId: string;
  accountRevision: string;
  action: "send" | "reply" | "delete" | "like" | "unlike";
  selectedLiteId?: string;
  rootId?: string;
  commentId?: string;
  content?: string;
}
export interface CommentWriteResult { status: string; commentId?: string; code?: string }
export interface CommentAccountChoice { id: string; nickname: string }

export interface KgCommentIdentity {
  id: string;
  playRef: string;
  title: string;
  artist: string;
}

export interface QqCommentIdentity {
  id: string;
  songId?: string;
  songMid?: string;
  songType?: string;
}
