import {useCallback,useEffect,useRef,useState} from "react";
import {useLocation,useNavigate} from "react-router-dom";
import {requestHostSystemApi,HostProxyError} from "../utils/hostBridge";
import {getAdminPreviewState} from "../utils/previewBridge";
export type FaqListItem={id:string;title:string;type:"text"|"article";answerHtml:string;sortOrder:number;updatedAt:number};
export type FaqBlock={type:"html";html:string}|{type:"image";fileId:string;alt:string;url?:string};
export type FaqDetail=FaqListItem&{content:{schemaVersion:1;blocks:FaqBlock[]}|null};
type Page={list:FaqListItem[];total:number;offset:number;limit:number;hasMore:boolean};
const LIMIT=20;
export const FAQ_TITLE="常见问题",FAQ_SUBTITLE="关于软件的使用方式和常见问题解决方案";
const PREVIEW: FaqDetail[]=[
  {id:"00000000-0000-4000-8000-000000000001",title:"如何查询剩余下载次数？",type:"text",answerHtml:"<p>打开服务中心，进入<strong>下载配额查询</strong>即可查看剩余次数。</p>",sortOrder:0,updatedAt:0,content:null},
  {id:"00000000-0000-4000-8000-000000000002",title:"如何使用服务中心？",type:"article",answerHtml:"",sortOrder:1,updatedAt:0,content:{schemaVersion:1,blocks:[{type:"html",html:"<p>在应用中打开服务中心，即可使用各项业务功能。</p>"},{type:"image",fileId:"00000000-0000-4000-8000-000000000003",alt:"图文预览示意（正式内容由后台上传）"},{type:"html",html:"<p>选择对应的服务入口，按照提示操作即可。</p>"}]}},
];
const UUID=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
function errorMessage(error:unknown){
  if(error instanceof HostProxyError){if(error.httpStatus===404)return "该问题不存在或已隐藏";if(["PROXY_DISABLED","ORIGIN_NOT_ALLOWED","PATH_NOT_ALLOWED","METHOD_NOT_ALLOWED"].includes(error.code))return "当前页面接口尚未授权，请联系管理员";}
  return error instanceof Error?error.message:"加载失败，请重试";
}
let cachedFaqFirstPage: Page | null = null;
const cachedFaqDetails = new Map<string, FaqDetail>();

async function readList(keyword:string,offset:number,forceRefresh=false):Promise<Page>{
  if(getAdminPreviewState().authorized){const term=keyword.toLowerCase();const items=PREVIEW.filter(r=>(r.title+" "+r.answerHtml+" "+JSON.stringify(r.content)).toLowerCase().includes(term));return {list:items.slice(offset,offset+LIMIT).map(({content,...item})=>item),total:items.length,offset,limit:LIMIT,hasMore:offset+LIMIT<items.length};}
  if(!forceRefresh&&keyword===""&&offset===0&&cachedFaqFirstPage){return cachedFaqFirstPage;}
  const page=await requestHostSystemApi<Page>({method:"GET",path:"/api/v1/biss/faq/list?"+new URLSearchParams({offset:String(offset),limit:String(LIMIT),keyword})});
  if(keyword===""&&offset===0){cachedFaqFirstPage=page;}
  return page;
}
async function readDetail(id:string,forceRefresh=false):Promise<FaqDetail>{
  if(!UUID.test(id))throw new Error("问题标识不合法");
  if(getAdminPreviewState().authorized){const item=PREVIEW.find(r=>r.id===id);if(!item)throw new Error("该问题不存在或已隐藏");return item;}
  if(!forceRefresh){const cached=cachedFaqDetails.get(id);if(cached)return cached;}
  const detail=await requestHostSystemApi<FaqDetail>({method:"GET",path:"/api/v1/biss/faq/detail?id="+encodeURIComponent(id)});
  cachedFaqDetails.set(id,detail);
  return detail;
}
export function useFaqList(){
  const location=useLocation(),navigate=useNavigate();
  const keyword=(new URLSearchParams(location.search).get("faqKeyword")??"").slice(0,100);
  const [items,setItems]=useState<FaqListItem[]>([]),[total,setTotal]=useState(0),[hasMore,setHasMore]=useState(false),[loading,setLoading]=useState(true),[loadingMore,setLoadingMore]=useState(false),[error,setError]=useState(""),[expanded,setExpanded]=useState<Record<string,boolean>>({});
  const generation=useRef(0),pending=useRef(false),offset=useRef(0);
  const fetchPage=useCallback(async(append:boolean,current:number,forceRefresh=false)=>{
    if(pending.current)return;
    pending.current=true;setError("");if(append)setLoadingMore(true);else setLoading(true);
    try{
      const page=await readList(keyword.trim(),append?offset.current:0,forceRefresh);
      if(generation.current!==current)return;
      offset.current=page.offset+page.list.length;setTotal(page.total);setHasMore(page.hasMore&&page.list.length>0);
      setItems(prev=>{const rows=append?[...prev,...page.list]:page.list;return [...new Map(rows.map(r=>[r.id,r])).values()];});
    }catch(e){if(generation.current===current)setError(errorMessage(e));}
    finally{if(generation.current===current){pending.current=false;setLoading(false);setLoadingMore(false);}}
  },[keyword]);
  const reset=useCallback(()=>{generation.current++;pending.current=false;offset.current=0;setItems([]);setTotal(0);setHasMore(false);setExpanded({});setError("");setLoading(true);setLoadingMore(false);},[]);
  useEffect(()=>{reset();const current=generation.current;const timer=setTimeout(()=>void fetchPage(false,current),keyword.trim()?250:0);return()=>{clearTimeout(timer);generation.current++;pending.current=false;};},[keyword,fetchPage,reset]);
  function setKeyword(value:string){
    if(value===keyword)return;reset();
    const params=new URLSearchParams(location.search);if(value)params.set("faqKeyword",value.slice(0,100));else params.delete("faqKeyword");
    navigate({pathname:location.pathname,search:params.toString()?("?"+params.toString()):""},{replace:true});
  }
  function openArticle(id:string){navigate({pathname:"/docs/"+encodeURIComponent(id),search:location.search},{state:{fromFaqList:true}});}
  const toggle=(id:string)=>setExpanded(prev=>({...prev,[id]:!prev[id]}));
  const reload=()=>{reset();void fetchPage(false,generation.current,true);};
  const loadMore=()=>{if(hasMore&&!loading)void fetchPage(true,generation.current);};
  return {keyword,setKeyword,items,total,hasMore,loading,loadingMore,error,expanded,toggle,openArticle,reload,loadMore};
}
export function useFaqDetail(id:string){
  const [detail,setDetail]=useState<FaqDetail|null>(null),[loading,setLoading]=useState(true),[error,setError]=useState(""),[attempt,setAttempt]=useState(0);
  useEffect(()=>{let active=true;setDetail(null);setLoading(true);setError("");void readDetail(id,attempt>0).then(data=>{if(active)setDetail(data);}).catch(e=>{if(active)setError(errorMessage(e));}).finally(()=>{if(active)setLoading(false);});return()=>{active=false;};},[id,attempt]);
  return {detail,loading,error,reload:()=>setAttempt(n=>n+1)};
}
