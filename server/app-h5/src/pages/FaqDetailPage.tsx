import {Button} from "@heroui/react";
import {useLocation,useNavigate,useParams} from "react-router-dom";
import H5HeaderLayout from "../components/H5HeaderLayout";
import FaqArticleContent from "../components/FaqArticleContent";
import {useFaqDetail} from "../hooks/useFaq";
export default function FaqDetailPage(){
  const {id=""}=useParams(),{search,state}=useLocation(),navigate=useNavigate(),faq=useFaqDetail(id);
  const back=()=>state?.fromFaqList ? navigate(-1) : navigate({pathname:"/docs",search},{replace:true});
  return <H5HeaderLayout title={faq.detail?.title??"常见问题详情"} subtitle={faq.detail?"问题详情":undefined} onBack={back}>
    {faq.loading?<p className="py-8 text-sm text-center text-muted">正在加载…</p>:faq.error?<div className="py-8 text-center space-y-3"><p className="text-danger text-sm">{faq.error}</p><Button size="sm" variant="secondary" onPress={faq.reload}>重新加载</Button><Button size="sm" variant="ghost" onPress={back}>返回常见问题</Button></div>:faq.detail?<FaqArticleContent detail={faq.detail}/>:null}
  </H5HeaderLayout>;
}
