import { getAppDb } from "./appDb";
import type { DbTransaction, SqlParams } from "./core/types";
import type { FaqContent, FaqInput } from "../services/faqContent";
import { buildPaginatedList } from "../utils/pagination";
export type FaqRow={id:string;title:string;type:"text"|"article";answer_html:string;blocks_json:string;plain_text:string;visible:number;sort_order:number;created_at:number;updated_at:number};
export function mapFaq(row:FaqRow) {
  return {id:row.id,title:row.title,type:row.type,answerHtml:row.answer_html,content:row.type==="article"?JSON.parse(row.blocks_json) as FaqContent:null,plainText:row.plain_text,visible:Number(row.visible)===1,sortOrder:Number(row.sort_order),createdAt:Number(row.created_at),updatedAt:Number(row.updated_at)};
}
export function readFaq(id:string,db:DbTransaction=getAppDb(),lock=false) {
  return db.queryOne<FaqRow>("SELECT * FROM faq_items WHERE id=?"+(lock&&db.dialect==="mysql"?" FOR UPDATE":""),[id]);
}
export type FaqQuery={offset:number;limit:number;keyword:string;type?:"text"|"article";visible?:boolean};
export async function listFaqs(q:FaqQuery,db:DbTransaction=getAppDb()){
  const where:string[]=[];const args:(string|number)[]=[];
  if(q.visible!==undefined){where.push("visible=?");args.push(q.visible?1:0);}
  if(q.type){where.push("type=?");args.push(q.type);}
  if(q.keyword){const pattern="%"+q.keyword.toLowerCase().replace(/[!%_]/g,s=>"!"+s)+"%";where.push("(LOWER(title) LIKE ? ESCAPE '!' OR LOWER(plain_text) LIKE ? ESCAPE '!')");args.push(pattern,pattern);}
  const filter=where.length?" WHERE "+where.join(" AND "):"";
  const total=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM faq_items"+filter,args);
  const rows=await db.query<FaqRow>("SELECT id,title,type,answer_html,SUBSTR(plain_text,1,200) AS plain_text,visible,sort_order,created_at,updated_at FROM faq_items"+filter+" ORDER BY sort_order ASC,updated_at DESC,id ASC LIMIT ? OFFSET ?",[...args,q.limit,q.offset]);
  return buildPaginatedList(rows,total?.total??0,q.offset,q.limit);
}
export async function writeFaq(tx:DbTransaction,item:FaqInput,previous:FaqRow|null){
  const now=Math.max(Date.now(),Number(previous?.updated_at??0)+1);
  const values:SqlParams=[item.title,item.type,item.answerHtml,item.content?JSON.stringify(item.content):"",item.plainText,item.visible?1:0,item.sortOrder,now];
  if(previous)await tx.execute("UPDATE faq_items SET title=?,type=?,answer_html=?,blocks_json=?,plain_text=?,visible=?,sort_order=?,updated_at=? WHERE id=?",[...values,item.id]);
  else await tx.execute("INSERT INTO faq_items(title,type,answer_html,blocks_json,plain_text,visible,sort_order,updated_at,id,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",[...values,item.id,now]);
  return now;
}
