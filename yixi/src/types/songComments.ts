export type CommentSource = "kg" | "wy";
export type CommentSort = "recommend" | "hot" | "latest";

export interface SongComment {
  id: string;
  author: string;
  avatar: string;
  content: string;
  time: string;
  likes: number;
  replyCount: number;
  specialId: string;
}

export interface CommentRequest {
  source: CommentSource;
  songId: string;
  sort: CommentSort;
  page: number;
  cursor?: string;
  parent?: Pick<SongComment, "id" | "specialId">;
}

export interface CommentPage {
  items: SongComment[];
  total: number;
  hasMore: boolean;
  cursor?: string;
}

export interface KgCommentIdentity {
  id: string;
  playRef: string;
  title: string;
  artist: string;
}
