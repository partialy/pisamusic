import type { ActionBinding } from "../shared/pmAction/protocol";

export type FaqType="text"|"article";
export type FaqBlock={type:"html";html:string}|{type:"image";fileId:string;alt:string;url?:string};
export type FaqContent={schemaVersion:1;blocks:FaqBlock[]};
type FaqLegacySummary={id:string;title:string;type:FaqType;summary:string;visible:boolean;sortOrder:number;createdAt:number;updatedAt:number};
export type FaqSummary=FaqLegacySummary&{status:QaStatus;permission:QaPermission;askerName:string;isOfficial:boolean;sourceQuestionId:string|null};
export type FaqDraft={id:string;title:string;type:FaqType;answerHtml:string;content:FaqContent|null;visible:boolean;sortOrder:number;expectedUpdatedAt?:number};
export type FaqDetail=Omit<FaqLegacySummary,"summary">&{answerHtml:string;content:FaqContent|null;plainText:string};
export type FaqPage<T>={list:T[];total:number;offset:number;limit:number;hasMore:boolean};
export type FaqBatchDraft=Omit<FaqDraft,"type"|"content"|"expectedUpdatedAt">&{type:"text";content:null};
export type FaqBatchRow={draft:FaqBatchDraft;status:"pending"|"failed"|"uncertain"|"conflict"|"saved";message:string};
export type FaqBatchResult={total:number;succeeded:number;failed:number;results:Array<{id:string;index:number;status:"created"|"already_saved";updatedAt:number}|{id:string;index:number;status:"failed";code:number;message:string}>};
export type FaqFilters = {
  offset:number; limit:number; keyword:string; type:"all"|FaqType; visible:"all"|"true"|"false";
  status?: QaStatus | "all"; permission?: QaPermission | "all"; format?: "legacy";
};

export type QaStatus = "published" | "hidden";
export type QaPermission = "commentable" | "readonly";
export type QaBlock = { sort: number; end_wrap: number } & (
  { type: "text"; content: string; color?: string; bold?: boolean; italic?: boolean; action?: ActionBinding | null } |
  { type: "image"; fileId: string; alt: string; content?: string }
);
export type QaFaqDraft = {
  id: string; title: string; content: QaBlock[]; status: QaStatus; permission: QaPermission;
  sortOrder: number; askerName: string; answerSummary: string; expectedUpdatedAt?: number;
};
export type QaFaqDetail = {
  id: string; title: string; content: QaBlock[]; permission: QaPermission; status: QaStatus; answer: string;
  sortOrder: number; askerName: string; isOfficial: boolean; commentCount: number; sourceQuestionId: string | null;
  scope: "all" | "native"; askedAt: number | null; answeredAt: number; createdAt: number; updatedAt: number;
};
export type QaQuestionStatus = "pending" | "replied" | "published" | "unpublished";
export type QaQuestion = {
  id: string; userId: string; title: string; description: string; status: QaQuestionStatus;
  privateReply: string; repliedBy: string | null; publicAvailable: boolean; publicFaqId: string | null;
  askedAt: number; answeredAt: number | null; updatedAt: number;
};
export type QaQuestionDetail = QaQuestion & { draftFaqId: string; askerName: string; publicFaq: QaFaqDetail | null };
export type QaComment = {
  id: string; faqId: string; rootCommentId: string | null; replyToCommentId: string | null;
  replyToNickname: string; authorNickname: string; isOfficial: boolean; hidden: boolean; content: string;
  createdAt: number; updatedAt: number; replies?: QaComment[]; replyCount?: number; hasMoreReplies?: boolean;
};
