import {Button} from "@heroui/react";
import {ChevronDown,ChevronRight,Search,X} from "lucide-react";
import H5HeaderLayout from "../components/H5HeaderLayout";
import SafeHtmlContent from "../components/SafeHtmlContent";
import {FAQ_TITLE,FAQ_SUBTITLE,useFaqList} from "../hooks/useFaq";
export default function FaqListPage(){
  const faq=useFaqList();
  return <H5HeaderLayout title={FAQ_TITLE} subtitle={FAQ_SUBTITLE} stickySlot={<div className="flex items-center gap-2 rounded-full px-4 py-2.5" style={{background:"var(--field-background, var(--surface-tertiary))"}}>
    <Search size={17} className="shrink-0 text-muted"/><input aria-label="搜索常见问题" value={faq.keyword} maxLength={100} onChange={e=>faq.setKeyword(e.target.value)} placeholder="搜索标题或正文" className="min-w-0 w-full bg-transparent outline-none text-sm text-foreground"/>
    {faq.keyword&&<button type="button" aria-label="清空搜索" onClick={()=>faq.setKeyword("")}><X size={16} className="text-muted"/></button>}
  </div>}>
    {faq.loading?<div className="py-10 text-center text-sm text-muted">正在加载常见问题…</div>:<>
      {faq.items.length?<div className="divide-y divide-separator border-y border-separator">{faq.items.map(item=><div key={item.id}>
        <button type="button" aria-expanded={item.type==="text"?!!faq.expanded[item.id]:undefined} onClick={()=>item.type==="text"?faq.toggle(item.id):faq.openArticle(item.id)} className="flex w-full gap-3 items-center justify-between py-4 text-left text-[14px] font-medium">
          <span className="min-w-0 break-words">{item.title}</span>{item.type==="text"?<ChevronDown className={"h-4 w-4 shrink-0 text-muted transition-transform "+(faq.expanded[item.id]?"rotate-180":"")}/>:<ChevronRight className="h-4 w-4 shrink-0 text-muted"/>}
        </button>{item.type==="text"&&faq.expanded[item.id]&&<div className="pb-4 text-sm text-muted"><SafeHtmlContent html={item.answerHtml}/></div>}
      </div>)}</div>:!faq.error&&<div className="py-10 text-center text-sm text-muted">{faq.keyword?"没有匹配的常见问题":"暂无常见问题"}</div>}
      {faq.error&&<div className="py-4 space-y-2 text-center"><p className="text-sm text-danger">{faq.error}</p><Button size="sm" variant="secondary" className="rounded-full" onPress={faq.items.length?faq.loadMore:faq.reload}>重新加载</Button></div>}
      {!faq.error&&faq.hasMore?<div className="flex justify-center py-3"><Button size="sm" variant="secondary" className="rounded-full px-6" isDisabled={faq.loadingMore} onPress={faq.loadMore}>{faq.loadingMore?"加载中…":"加载更多"}</Button></div>:!faq.error&&faq.items.length>0&&<p className="py-3 text-center text-xs text-muted">已加载全部 {faq.total} 条问题</p>}
    </>}
  </H5HeaderLayout>;
}
