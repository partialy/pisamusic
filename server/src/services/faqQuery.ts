import { normalizePagination } from "../utils/pagination";
import { FaqError, faqObject } from "./faqContent";
import type { FaqQuery } from "../db/faqStore";
export function parseFaqQuery(raw:unknown,admin=false):FaqQuery {
  const q=faqObject(raw);
  const allowed=admin?["offset","limit","keyword","type","visible","status","permission","format"]:["offset","limit","keyword"];
  for(const [key,value] of Object.entries(q))if(!allowed.includes(key)||typeof value!=="string")throw new FaqError("查询参数不合法");
  for(const key of ["offset","limit"]){const value=q[key];if(value!==undefined&&(!/^\d+$/.test(String(value))||!Number.isSafeInteger(Number(value))||(key==="limit"&&Number(value)<1)))throw new FaqError("分页参数不合法");}
  const keyword=String(q.keyword??"").trim();if(keyword.length>100)throw new FaqError("搜索关键词最多100字符");
  const page=normalizePagination(q.offset,q.limit,{defaultLimit:20,maxLimit:admin?100:20});
  let type: FaqQuery["type"];let visible: boolean|undefined=true;
  if(admin){if(q.type!==undefined&&q.type!=="all"&&q.type!=="text"&&q.type!=="article")throw new FaqError("筛选类型不合法");type=q.type==="text"||q.type==="article"?q.type:undefined;
    if(q.visible!==undefined&&!["all","true","false"].includes(String(q.visible)))throw new FaqError("显隐筛选不合法");visible=q.visible==="true"?true:q.visible==="false"?false:undefined;}
  if (q.format !== undefined && q.format !== "legacy") throw new FaqError("列表格式不合法");
  if (q.status !== undefined && !["all", "published", "hidden"].includes(String(q.status))) throw new FaqError("公开状态不合法");
  if (q.permission !== undefined && !["all", "commentable", "readonly"].includes(String(q.permission))) throw new FaqError("评论权限不合法");
  return {...page,keyword,type,visible,legacy: !admin || q.format === "legacy",
    status: !admin ? "published" : q.status === "published" || q.status === "hidden" ? q.status : undefined,
    permission: q.permission === "commentable" || q.permission === "readonly" ? q.permission : undefined};
}
