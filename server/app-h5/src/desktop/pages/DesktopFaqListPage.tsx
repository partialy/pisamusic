import {ChevronDown,ChevronRight,Search,X} from "lucide-react";
import DesktopCard from "../components/DesktopCard";
import SafeHtmlContent from "../../components/SafeHtmlContent";
import {useFaqList} from "../../hooks/useFaq";
export default function DesktopFaqListPage(){
  const faq=useFaqList();
  return <div className="space-y-4">
    <div className="flex items-center gap-2 rounded-full border border-[var(--yixi-border)] bg-[var(--yixi-surface-subtle)] px-4 py-2.5 max-w-lg">
      <Search size={16} className="text-[var(--yixi-text-tertiary)] shrink-0"/>
      <input className="flex-1 min-w-0 text-sm bg-transparent outline-none text-[var(--yixi-text-primary)]" value={faq.keyword} maxLength={100} aria-label="搜索常见问题" placeholder="搜索标题或正文" onChange={e=>faq.setKeyword(e.target.value)}/>
      {faq.keyword&&<button type="button" aria-label="清空搜索" onClick={()=>faq.setKeyword("")}><X size={16}/></button>}
    </div>
    <DesktopCard>
      {faq.loading?<p className="py-8 text-center text-sm text-[var(--yixi-text-secondary)]">正在加载常见问题…</p>:<>
        {faq.items.length?<div className="divide-y yixi-divider">{faq.items.map(item=><section key={item.id} className="py-1">
          <button type="button" aria-expanded={item.type==="text"?!!faq.expanded[item.id]:undefined} className="flex items-center justify-between text-left w-full gap-4 px-1 py-3 text-[14px] font-medium text-[var(--yixi-text-primary)]" onClick={()=>item.type==="text"?faq.toggle(item.id):faq.openArticle(item.id)}>
            <span className="break-words min-w-0">{item.title}</span><span className="flex items-center gap-2 shrink-0 text-[var(--yixi-text-tertiary)]">{item.type==="article"?<><span className="text-xs">图文</span><ChevronRight size={16}/></>:<ChevronDown size={16} className={"transition-transform "+(faq.expanded[item.id]?"rotate-180":"")}/>}</span>
          </button>
          {item.type==="text"&&faq.expanded[item.id]&&<div className="px-1 pb-3 text-[var(--yixi-text-secondary)]"><SafeHtmlContent html={item.answerHtml}/></div>}
        </section>)}</div>:!faq.error&&<p className="py-8 text-center text-sm text-[var(--yixi-text-secondary)]">{faq.keyword?"没有匹配的常见问题":"暂无常见问题"}</p>}
        {faq.error&&<div className="py-4 text-center space-y-3 text-sm"><p>{faq.error}</p><button className="faq-desktop-pill" onClick={faq.items.length?faq.loadMore:faq.reload}>重新加载</button></div>}
        {!faq.error&&faq.hasMore?<div className="flex justify-center pt-4"><button type="button" className="faq-desktop-pill" disabled={faq.loadingMore} onClick={faq.loadMore}>{faq.loadingMore?"加载中…":"加载更多"}</button></div>:!faq.error&&faq.items.length>0&&<p className="pt-4 text-center text-xs text-[var(--yixi-text-tertiary)]">已加载全部 {faq.total} 条问题</p>}
      </>}
    </DesktopCard>
  </div>;
}
