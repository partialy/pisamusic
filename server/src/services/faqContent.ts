import sanitizeHtml from "sanitize-html";
import { Parser } from "htmlparser2";
export class FaqError extends Error {
  constructor(message: string, public readonly status = 400) { super(message); }
}
export type FaqBlock = {type:"html";html:string} | {type:"image";fileId:string;alt:string;url?:string};
export type FaqContent = {schemaVersion:1;blocks:FaqBlock[]};
export type FaqInput = {id:string;title:string;type:"text"|"article";answerHtml:string;content:FaqContent|null;plainText:string;visible:boolean;sortOrder:number};
export const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
export function faqId(value:unknown): string {
  if(typeof value!=="string"||!uuidPattern.test(value)) throw new FaqError("问题或图片标识不合法");
  return value;
}
export function faqObject(value:unknown): Record<string,unknown> {
  if(!value||typeof value!=="object"||Array.isArray(value)) throw new FaqError("请求参数格式错误");
  return value as Record<string,unknown>;
}
export function sizeOf(value:unknown) { return Buffer.byteLength(JSON.stringify(value),"utf8"); }
export function safeHttps(value:string) {
  try {const u=new URL(value);return /^https:\/\//i.test(value)&&u.protocol==="https:"&&!u.username&&!u.password&&!/[\x00-\x20\x7f]/.test(value);} catch{return false;}
}
export const FAQ_TAGS=["div","p","span","br","strong","b","em","i","u","s","del","small","ul","ol","li","h1","h2","h3","h4","h5","h6","blockquote","pre","code","hr","table","thead","tbody","tr","td","th","a"];
export function cleanFaqHtml(value:unknown): {html:string;text:string} {
  if(typeof value!=="string"||value.length>10000) throw new FaqError("HTML 片段最多10000字符");
  let nodes=0,depth=0;
  const preflight=new Parser({onopentag:()=>{if(++nodes>3000||++depth>32)throw new FaqError("HTML 结构过于复杂");},onclosetag:()=>{depth=Math.max(0,depth-1);}});
  preflight.end(value);
  nodes=0;
  const html=sanitizeHtml(value,{
    allowedTags:FAQ_TAGS,allowedAttributes:{a:["href"]},allowedSchemes:["https"],allowProtocolRelative:false,
    nonTextTags:["script","style","textarea","option","iframe","object","embed","form","svg","math","template","noscript"],
    nestingLimit:32,
    transformTags:{"*":(tag,attrs)=>{if(++nodes>3000)throw new FaqError("HTML 节点过多");const attribs: Record<string,string>={};if(tag==="a"&&typeof attrs.href==="string"&&safeHttps(attrs.href))attribs.href=attrs.href;return {tagName:tag,attribs};}},

  });
  const parts:string[]=[];
  const blockTags=new Set(["div","p","li","br","h1","h2","h3","h4","h5","h6","tr","td","th","blockquote","pre","hr"]);
  const parser=new Parser({ontext:text=>parts.push(text),onopentag:tag=>{if(blockTags.has(tag))parts.push(" ");},onclosetag:tag=>{if(blockTags.has(tag))parts.push(" ");}},{decodeEntities:true});
  parser.end(html);
  const decoded=parts.join("").replace(/\s+/g," ").trim();
  if(!decoded||html.length>10000) throw new FaqError("清洗后的正文为空或过长");
  return {html,text:decoded};
}
export function normalizeFaq(id:string, raw:unknown):FaqInput {
  const r=faqObject(raw);faqId(id);
  const title=typeof r.title==="string"?r.title.trim():"";
  if(!title||title.length>200)throw new FaqError("标题须为1至200字符");
  if(r.type!=="text"&&r.type!=="article")throw new FaqError("问题类型不合法");
  if(typeof r.visible!=="boolean"||!Number.isSafeInteger(r.sortOrder))throw new FaqError("显隐或排序设置不合法");
  let answerHtml="",content:FaqContent|null=null,plainText="";
  if(r.type==="text"){const clean=cleanFaqHtml(r.answerHtml);answerHtml=clean.html;plainText=clean.text;}
  else {
    const c=faqObject(r.content);
    if(c.schemaVersion!==1||!Array.isArray(c.blocks)||c.blocks.length<1||c.blocks.length>50||sizeOf(c)>512*1024)throw new FaqError("图文须有1至50个内容块，且不超过512 KiB");
    const text:string[]=[];
    const blocks: FaqBlock[]=c.blocks.map((rawBlock)=>{
      const b=faqObject(rawBlock);
      if(b.type==="html"){const clean=cleanFaqHtml(b.html);text.push(clean.text);return {type:"html",html:clean.html};}
      if(b.type==="image"){const fileId=faqId(b.fileId);if(typeof b.alt!=="string"||b.alt.length>200)throw new FaqError("图片说明最多200字符");text.push(b.alt);return {type:"image",fileId,alt:b.alt};}
      throw new FaqError("不支持的内容块");
    });
    content={schemaVersion:1,blocks};plainText=text.join(" ").trim();
    if(sizeOf(content)>512*1024)throw new FaqError("图文内容过大");
  }
  const result:FaqInput={id,title,type:r.type,answerHtml,content,plainText,visible:r.visible,sortOrder:Number(r.sortOrder)};
  if(sizeOf({id,title,type:r.type,answerHtml,sortOrder:r.sortOrder,updatedAt:Number.MAX_SAFE_INTEGER})>40*1024)throw new FaqError("文字内容序列化后超过40 KiB");
  return result;
}
export function imageIds(content:FaqContent|null):string[] {return [...new Set(content?.blocks.flatMap(b=>b.type==="image"?[b.fileId]:[])??[])];}
export function expectedVersion(raw:unknown):number {if(!Number.isSafeInteger(raw)||Number(raw)<0)throw new FaqError("缺少有效编辑版本");return Number(raw);}
