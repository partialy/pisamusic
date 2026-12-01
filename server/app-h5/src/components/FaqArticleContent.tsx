import {useEffect,useRef,useState} from "react";
import {ImageOff,X} from "lucide-react";
import type {FaqBlock,FaqDetail} from "../hooks/useFaq";
import SafeHtmlContent,{safeFaqUrl} from "./SafeHtmlContent";
function FaqImage({block}:{block:Extract<FaqBlock,{type:"image"}>}){
  const [failed,setFailed]=useState(false),dialog=useRef<HTMLDialogElement>(null);
  useEffect(()=>{setFailed(false);},[block.url]);
  const url=block.url&&safeFaqUrl(block.url)?block.url:undefined;
  return <figure className="m-0 space-y-2">
    {!url||failed?<div className="flex min-h-24 flex-col items-center justify-center gap-2 rounded-xl border border-current opacity-60 text-sm"><ImageOff className="h-6 w-6"/>{block.alt||"图片暂不可用"}</div>:
      <button type="button" className="block max-w-full rounded-xl overflow-hidden" onClick={()=>dialog.current?.showModal()} aria-label="放大查看图片"><img src={url} alt={block.alt||"问题配图"} loading="lazy" className="max-w-full h-auto block rounded-xl" onError={()=>setFailed(true)}/></button>}
    {block.alt&&url&&!failed&&<figcaption className="text-xs opacity-70">{block.alt}</figcaption>}
    {url&&<dialog ref={dialog} className="faq-image-dialog" onClick={e=>{if(e.target===e.currentTarget)dialog.current?.close();}}><button type="button" className="faq-image-close" aria-label="关闭图片预览" onClick={()=>dialog.current?.close()}><X size={24}/></button><img src={url} alt={block.alt||"问题配图"} className="faq-image-full"/></dialog>}
  </figure>;
}
export default function FaqArticleContent({detail}:{detail:FaqDetail}){
  return detail.type==="text"?<SafeHtmlContent html={detail.answerHtml}/>:<div className="space-y-4">{detail.content?.blocks.map((b,i)=>b.type==="html"?<SafeHtmlContent key={i} html={b.html}/>:<FaqImage key={i} block={b}/>)}</div>;
}
