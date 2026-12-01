import {useCallback,useEffect,useRef,useState} from "react";
import {Alert,Button,Card,Input,Modal,Select,Space,Switch,Table,Tag,Tooltip,Typography,message} from "antd";
import {DeleteOutlined,EditOutlined,EyeOutlined,PlusOutlined,ReloadOutlined,UnorderedListOutlined,FileTextOutlined} from "@ant-design/icons";
import type {ColumnsType} from "antd/es/table";
import {getFaq,listFaqs,removeFaq,setFaqVisible} from "../api/faqs";
import type {FaqDetail,FaqFilters,FaqSummary,FaqBatchDraft} from "../types/faq";
import {FaqEditModal} from "../components/faqs/FaqEditModal";
import {FaqBatchEditModal} from "../components/faqs/FaqBatchEditModal";
import {FaqMarkdownImportModal} from "../components/faqs/FaqMarkdownImportModal";
import {clearFaqBatchSession,readFaqBatchSession,type FaqBatchSession} from "../utils/faqBatch";
import {FaqContentPreview} from "../components/faqs/FaqContentPreview";
import {adminCardClasses,MODAL_BODY_SCROLL_CLASS,MODAL_WIDTH} from "../constants/theme";
import {ModalTitle} from "../components/ui/ModalTitle";
const INITIAL:FaqFilters={offset:0,limit:20,keyword:"",type:"all",visible:"all"};
export default function FaqManagementPage(){
  const [filters,setFilters]=useState(INITIAL),[keyword,setKeyword]=useState(""),[items,setItems]=useState<FaqSummary[]>([]),[total,setTotal]=useState(0),[loading,setLoading]=useState(true),[error,setError]=useState(""),[editing,setEditing]=useState<{item?:FaqDetail}|null>(null),[preview,setPreview]=useState<FaqDetail|null>(null),[busy,setBusy]=useState("");
  const [batch,setBatch]=useState<{mode:"manual"|"import";restored?:FaqBatchSession;initialDrafts?:FaqBatchDraft[]}|null>(null),[recoverable,setRecoverable]=useState(()=>readFaqBatchSession()),[importing,setImporting]=useState(false);
  function openBatch(){if(recoverable){setBatch({mode:recoverable.mode,restored:recoverable});}else setBatch({mode:"manual"});}
  const generation=useRef(0);
  const load=useCallback(async()=>{const id=++generation.current;setLoading(true);setError("");try{const page=await listFaqs(filters);if(id===generation.current){setItems(page.list);setTotal(page.total);if(!page.list.length&&filters.offset>0&&page.total<=filters.offset)setFilters(prev=>({...prev,offset:Math.max(0,Math.floor(Math.max(0,page.total-1)/prev.limit)*prev.limit)}));}}catch(e){if(id===generation.current)setError(e instanceof Error?e.message:"加载失败");}finally{if(id===generation.current)setLoading(false);}},[filters]);
  useEffect(()=>{void load();return()=>{generation.current++;};},[load]);
  function search(){setFilters(prev=>({...prev,keyword:keyword.trim(),offset:0}));}
  async function open(item:FaqSummary,mode:"edit"|"preview"){setBusy(item.id);try{const detail=await getFaq(item.id);if(mode==="edit")setEditing({item:detail});else setPreview(detail);}catch(e){void message.error(e instanceof Error?e.message:"读取详情失败");}finally{setBusy("");}}
  async function toggle(item:FaqSummary,visible:boolean){setBusy(item.id);try{await setFaqVisible(item.id,visible,item.updatedAt);void message.success("显示状态已保存");}catch(e){void message.error(e instanceof Error?e.message:"保存失败");}finally{setBusy("");void load();}}
  function del(item:FaqSummary){Modal.confirm({title:"删除常见问题？",content:"问题及关联图片引用将被删除，无法恢复。",okText:"删除",okButtonProps:{danger:true},cancelText:"取消",onOk:async()=>{try{await removeFaq(item.id,item.updatedAt);void message.success("问题已删除");void load();}catch(e){void message.error(e instanceof Error?e.message:"删除失败");void load();throw e;}}});}
  const columns:ColumnsType<FaqSummary>=[
    {title:"排序",dataIndex:"sortOrder",width:74},
    {title:"问题",render:(_,r)=><div><Typography.Text strong>{r.title}</Typography.Text><div className="text-xs text-slate-500 line-clamp-2 mt-1">{r.summary||"暂无文字摘要"}</div></div>},
    {title:"类型",width:88,render:(_,r)=><Tag color={r.type==="article"?"blue":"default"}>{r.type==="article"?"图文":"文字"}</Tag>},
    {title:"显示",width:86,render:(_,r)=><Switch size="small" checked={r.visible} loading={busy===r.id} disabled={!!busy} onChange={v=>void toggle(r,v)}/>},
    {title:"更新时间",width:175,render:(_,r)=>new Date(r.updatedAt).toLocaleString("zh-CN",{hour12:false})},
    {title:"操作",width:125,render:(_,r)=><Space size={0}><Tooltip title="预览"><Button type="link" size="small" icon={<EyeOutlined/>} disabled={!!busy} onClick={()=>void open(r,"preview")}/></Tooltip><Tooltip title="编辑"><Button type="link" size="small" icon={<EditOutlined/>} disabled={!!busy} onClick={()=>void open(r,"edit")}/></Tooltip><Tooltip title="删除"><Button type="link" size="small" danger icon={<DeleteOutlined/>} disabled={!!busy} onClick={()=>del(r)}/></Tooltip></Space>},
  ];
  return <div className="space-y-4"><Card className={adminCardClasses} size="small"><div className="flex flex-wrap items-center justify-between gap-2">
    <Space wrap><Input.Search allowClear value={keyword} maxLength={100} onChange={e=>{setKeyword(e.target.value);if(!e.target.value)setFilters(prev=>({...prev,keyword:"",offset:0}));}} onSearch={search} placeholder="搜索标题或正文" style={{width:260}}/>
    <Select value={filters.type} onChange={type=>setFilters(p=>({...p,type,offset:0}))} options={[{label:"全部类型",value:"all"},{label:"文字",value:"text"},{label:"图文",value:"article"}]} style={{width:120}}/>
    <Select value={filters.visible} onChange={visible=>setFilters(p=>({...p,visible,offset:0}))} options={[{label:"全部状态",value:"all"},{label:"显示中",value:"true"},{label:"已隐藏",value:"false"}]} style={{width:120}}/></Space>
    <Space wrap><Button icon={<ReloadOutlined/>} loading={loading} onClick={()=>void load()}>刷新</Button><Button icon={<UnorderedListOutlined/>} onClick={openBatch}>批量添加</Button><Button icon={<FileTextOutlined/>} onClick={()=>{if(recoverable){openBatch();void message.info("请先处理已暂存的批量草稿");}else setImporting(true);}}>文件导入</Button><Button type="primary" icon={<PlusOutlined/>} onClick={()=>setEditing({})}>新增问题</Button></Space>
    </div></Card>
    {recoverable&&!batch&&<Alert type="info" showIcon message="本标签页有未完成的批量编辑" action={<Space><Button size="small" onClick={openBatch}>恢复草稿</Button><Button size="small" onClick={()=>Modal.confirm({title:"放弃暂存草稿？",content:"已经保存的问题不会回滚。",onOk:()=>{clearFaqBatchSession();setRecoverable(null);}})}>放弃</Button></Space>}/>}
    {error&&<Alert type="error" showIcon message={error}/>}
    <Card className={adminCardClasses} size="small"><Table rowKey="id" size="middle" bordered loading={loading} columns={columns} dataSource={items} scroll={{x:760}} locale={{emptyText:"暂无常见问题"}} pagination={{total,current:Math.floor(filters.offset/filters.limit)+1,pageSize:filters.limit,showSizeChanger:true,showTotal:n=>"共 "+n+" 条",onChange:(page,limit)=>setFilters(prev=>({...prev,offset:(page-1)*limit,limit}))}}/></Card>
    {importing&&<FaqMarkdownImportModal onClose={()=>setImporting(false)} onParsed={drafts=>{setImporting(false);setBatch({mode:"import",initialDrafts:drafts});}}/>}
    {batch&&<FaqBatchEditModal mode={batch.mode} restored={batch.restored} initialDrafts={batch.initialDrafts} onClose={()=>{setBatch(null);setRecoverable(readFaqBatchSession());}} onSaved={()=>void load()}/>}
    {editing&&<FaqEditModal item={editing.item} onClose={()=>setEditing(null)} onSaved={()=>{setEditing(null);void load();}}/>}
    {preview&&<Modal open title={<ModalTitle title={preview.title} icon={<EyeOutlined/>}/>} width={MODAL_WIDTH.lg} onCancel={()=>setPreview(null)} footer={<Button onClick={()=>setPreview(null)}>关闭</Button>}><div className={MODAL_BODY_SCROLL_CLASS}><FaqContentPreview type={preview.type} answerHtml={preview.answerHtml} blocks={preview.content?.blocks??[]}/></div></Modal>}
  </div>;
}
