import type { PmDoc } from "../shared/pmDoc/protocol";

export type FaqType = "text" | "article";
export type QaStatus = "published" | "hidden";
export type QaPermission = "commentable" | "readonly";

export type FaqSummary = {
  id: string;
  title: string;
  type: FaqType;
  summary: string;
  visible: boolean;
  sortOrder: number;
  createdAt: number;
  updatedAt: number;
  status: QaStatus;
  permission: QaPermission;
  askerName: string;
  isOfficial: boolean;
  sourceQuestionId: string | null;
};

export type FaqPage<T> = {
  list: T[];
  total: number;
  offset: number;
  limit: number;
  hasMore: boolean;
};

export type FaqBatchDraft = {
  id: string;
  title: string;
  content: PmDoc;
  visible: boolean;
  sortOrder: number;
};

export type FaqBatchRow = {
  draft: FaqBatchDraft;
  status: "pending" | "failed" | "uncertain" | "conflict" | "saved";
  message: string;
};

export type FaqBatchResult = {
  total: number;
  succeeded: number;
  failed: number;
  results: Array<
    | { id: string; index: number; status: "created" | "already_saved"; updatedAt: number }
    | { id: string; index: number; status: "failed"; code: number; message: string }
  >;
};

export type FaqFilters = {
  offset: number;
  limit: number;
  keyword: string;
  type: "all" | FaqType;
  visible: "all" | "true" | "false";
  status?: QaStatus | "all";
  permission?: QaPermission | "all";
};

export type QaFaqDraft = {
  id: string;
  title: string;
  content: PmDoc;
  status: QaStatus;
  permission: QaPermission;
  sortOrder: number;
  askerName: string;
  answerSummary: string;
  expectedUpdatedAt?: number;
};

export type QaFaqDetail = {
  id: string;
  title: string;
  content: PmDoc;
  permission: QaPermission;
  status: QaStatus;
  answer: string;
  sortOrder: number;
  askerName: string;
  isOfficial: boolean;
  commentCount: number;
  sourceQuestionId: string | null;
  scope: "all" | "native";
  askedAt: number | null;
  answeredAt: number;
  createdAt: number;
  updatedAt: number;
};

export type QaQuestionStatus = "pending" | "replied" | "published" | "unpublished";

export type QaQuestion = {
  id: string;
  userId: string;
  title: string;
  description: string;
  status: QaQuestionStatus;
  privateReply: string;
  repliedBy: string | null;
  publicAvailable: boolean;
  publicFaqId: string | null;
  askedAt: number;
  answeredAt: number | null;
  updatedAt: number;
};

export type QaQuestionDetail = QaQuestion & {
  draftFaqId: string;
  askerName: string;
  publicFaq: QaFaqDetail | null;
};

export type QaComment = {
  id: string;
  faqId: string;
  rootCommentId: string | null;
  replyToCommentId: string | null;
  replyToNickname: string;
  authorNickname: string;
  isOfficial: boolean;
  hidden: boolean;
  content: string;
  createdAt: number;
  updatedAt: number;
  replies?: QaComment[];
  replyCount?: number;
  hasMoreReplies?: boolean;
};
