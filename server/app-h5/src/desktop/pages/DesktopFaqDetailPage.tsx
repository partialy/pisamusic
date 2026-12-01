import {useEffect} from "react";
import {useLocation,useNavigate,useOutletContext,useParams} from "react-router-dom";
import {ChevronLeft} from "lucide-react";
import DesktopCard from "../components/DesktopCard";
import FaqArticleContent from "../../components/FaqArticleContent";
import {useFaqDetail} from "../../hooks/useFaq";
import type {DesktopPageContext} from "../components/DesktopShell";
export default function DesktopFaqDetailPage(){
  const {id=""}=useParams(),{pathname,search,state}=useLocation(),navigate=useNavigate(),faq=useFaqDetail(id);
  const {setDetailTitle}=useOutletContext<DesktopPageContext>();
  useEffect(()=>{setDetailTitle({pathname,title:faq.detail?.id===id?faq.detail.title:"常见问题详情"});return()=>setDetailTitle(null);},[pathname,id,faq.detail,setDetailTitle]);
  const back=()=>state?.fromFaqList ? navigate(-1) : navigate({pathname:"/docs",search},{replace:true});
  return <div className="space-y-3"><button type="button" className="faq-desktop-pill inline-flex items-center gap-1" onClick={back}><ChevronLeft size={15}/>返回常见问题</button>
    <DesktopCard>{faq.loading?<p className="py-8 text-center text-sm text-[var(--yixi-text-secondary)]">正在加载详情…</p>:faq.error?<div className="py-8 text-center space-y-3 text-sm"><p>{faq.error}</p><button type="button" className="faq-desktop-pill" onClick={faq.reload}>重新加载</button></div>:faq.detail?<FaqArticleContent detail={faq.detail}/>:null}</DesktopCard>
  </div>;
}
