export type FaqType="text"|"article";
export type FaqBlock={type:"html";html:string}|{type:"image";fileId:string;alt:string;url?:string};
export type FaqContent={schemaVersion:1;blocks:FaqBlock[]};
export type FaqSummary={id:string;title:string;type:FaqType;summary:string;visible:boolean;sortOrder:number;createdAt:number;updatedAt:number};
export type FaqDraft={id:string;title:string;type:FaqType;answerHtml:string;content:FaqContent|null;visible:boolean;sortOrder:number;expectedUpdatedAt?:number};
export type FaqDetail=Omit<FaqSummary,"summary">&{answerHtml:string;content:FaqContent|null;plainText:string};
export type FaqPage<T>={list:T[];total:number;offset:number;limit:number;hasMore:boolean};
export type FaqFilters={offset:number;limit:number;keyword:string;type:"all"|FaqType;visible:"all"|"true"|"false"};
