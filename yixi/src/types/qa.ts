import type { ActionBinding } from "../action/protocol";

export type QaDiscoverTab = "feed" | "checkin" | "faq";
export type QaPermission = "commentable" | "readonly";
export type QaItemStatus = "published" | "hidden";
export type QaMyQuestionStatus = "pending" | "replied" | "published" | "unpublished";

export type QaTextBlock = {
  sort: number;
  type: "text";
  content: string;
  color?: string;
  bold?: boolean;
  italic?: boolean;
  action?: ActionBinding | null;
  unsupportedAction?: boolean;
  end_wrap?: number;
};

export type QaImageBlock = {
  sort: number;
  type: "image";
  fileId: string;
  content: string;
  alt?: string;
  end_wrap?: number;
};

export type QaContentBlock = QaTextBlock | QaImageBlock;

export type QaPublicListItem = {
  id: string;
  title: string;
  isOfficial: boolean;
  askerName: string;
  commentCount: number;
  permission: QaPermission;
  sortOrder: number;
  askedAt: number | null;
  answeredAt: number;
  updatedAt: number;
};

export type QaDetailItem = {
  id: string;
  title: string;
  answer: string;
  isOfficial: boolean;
  askerName: string;
  content: QaContentBlock[];
  commentCount: number;
  permission: QaPermission;
  status: QaItemStatus;
  sortOrder: number;
  askedAt: number | null;
  answeredAt: number;
  updatedAt: number;
};

export type QaReplyItem = {
  id: string;
  rootCommentId: string;
  replyToCommentId: string | null;
  replyToName: string;
  authorName: string;
  isOfficial: boolean;
  content: string;
  hidden: boolean;
  createdAt: number;
};

export type QaCommentItem = {
  id: string;
  faqId: string;
  authorName: string;
  isOfficial: boolean;
  content: string;
  hidden: boolean;
  createdAt: number;
  replyCount: number;
  replies: QaReplyItem[];
  hasMoreReplies: boolean;
};

export type QaMyQuestionItem = {
  id: string;
  title: string;
  description: string;
  status: QaMyQuestionStatus;
  privateReply: string;
  publicFaqId: string | null;
  publicAvailable: boolean;
  askedAt: number;
  answeredAt: number | null;
  updatedAt: number;
};

export type QaPaginatedList<T> = {
  list: T[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

export type QaListQuery = {
  offset?: number;
  limit?: number;
  keyword?: string;
};

export type QaPageQuery = {
  offset?: number;
  limit?: number;
};

export type QaSubmitQuestionInput = {
  requestId: string;
  title: string;
  description?: string;
};

export type QaPostCommentInput = {
  requestId: string;
  content: string;
  rootCommentId?: string | null;
  replyToCommentId?: string | null;
};

export type QaNormalizedPostCommentResult =
  | { kind: "comment"; comment: QaCommentItem }
  | { kind: "reply"; reply: QaReplyItem };

export type QaPostCommentResult =
  | {
      kind: "comment" | "reply";
      comment?: QaCommentItem;
      reply?: QaReplyItem;
    }
  | QaCommentItem
  | QaReplyItem
  | Record<string, unknown>;
