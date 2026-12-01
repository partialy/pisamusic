import {useRef,useState} from "react";
import {Alert,Button,Col,Input,InputNumber,Modal,Radio,Row,Space,Switch,Typography,message} from "antd";
import {EditOutlined} from "@ant-design/icons";
import {MODAL_BODY_SCROLL_CLASS,MODAL_WIDTH} from "../../constants/theme";
import {ModalTitle} from "../ui/ModalTitle";
import {discardFaqImages,saveFaq,uploadFaqImage} from "../../api/faqs";
import type {FaqBlock,FaqDetail,FaqDraft} from "../../types/faq";
import {FaqBlocksEditor} from "./FaqBlocksEditor";
import {FaqContentPreview} from "./FaqContentPreview";

function initial(item?:FaqDetail):FaqDraft{
  return item?{id:item.id,title:item.title,type:item.type,answerHtml:item.answerHtml,content:item.content,visible:item.visible,sortOrder:item.sortOrder,expectedUpdatedAt:item.updatedAt}:
    {id:crypto.randomUUID(),title:"",type:"text",answerHtml:"",content:null,visible:true,sortOrder:0};
}
export function FaqEditModal({item,onClose,onSaved}:{item?:FaqDetail;onClose:()=>void;onSaved:()=>void}){
  const [draft,setDraft]=useState(()=>initial(item)),[saving,setSaving]=useState(false),[uploading,setUploading]=useState(false),[progress,setProgress]=useState(0),[error,setError]=useState("");
  const reserved=useRef(new Set<string>()),uploadLock=useRef(false),saveLock=useRef(false);
  const blocks=draft.content?.blocks??[];
  function update<K extends keyof FaqDraft>(key:K,value:FaqDraft[K]){setDraft(prev=>({...prev,[key]:value}));}
  function changeBlocks(next:FaqBlock[]){const retained=new Set(next.flatMap(b=>b.type==="image"?[b.fileId]:[]));const removed=blocks.flatMap(b=>b.type==="image"&&reserved.current.has(b.fileId)&&!retained.has(b.fileId)?[b.fileId]:[]);update("content",{schemaVersion:1,blocks:next});void discard(removed); }
  async function discard(ids:string[]){if(!ids.length)return;try{await discardFaqImages(draft.id,ids);ids.forEach(id=>reserved.current.delete(id));}catch{void message.warning("未使用图片已保留回收记录，稍后自动清理");}}
  async function upload(file:File){
    if(uploadLock.current||saveLock.current||blocks.length>=50)return;
    uploadLock.current=true;setUploading(true);setProgress(0);setError("");
    let fileId="";
    try{const result=await uploadFaqImage(draft.id,file,id=>{fileId=id;reserved.current.add(id);},setProgress);
      setDraft(prev=>({...prev,content:{schemaVersion:1,blocks:[...(prev.content?.blocks??[]),{type:"image",fileId:result.fileId,alt:"",url:result.url}]}}));
    }catch(e){setError(e instanceof Error?e.message:"图片上传失败");if(fileId)await discard([fileId]);}
    finally{uploadLock.current=false;setUploading(false);}
  }
  function close(){
    if(uploadLock.current||saveLock.current)return;
    Modal.confirm({title:"放弃本次编辑？",content:"未保存的内容不会生效，本次未使用的图片将登记回收。",okText:"放弃编辑",cancelText:"继续编辑",onOk:async()=>{await discard([...reserved.current]);onClose();}});
  }
  async function save(){
    if(uploadLock.current||saveLock.current)return;
    saveLock.current=true;setSaving(true);setError("");
    try{
      const payload={...draft,title:draft.title.trim(),answerHtml:draft.type==="text"?draft.answerHtml:"",content:draft.type==="article"?draft.content:null};
      await saveFaq(payload);
      const used=new Set(payload.content?.blocks.flatMap(b=>b.type==="image"?[b.fileId]:[])??[]);
      await discard([...reserved.current].filter(id=>!used.has(id)));
      void message.success("常见问题已保存");onSaved();
    }catch(e){setError(e instanceof Error?e.message:"保存失败");}
    finally{saveLock.current=false;setSaving(false);}
  }
  const busy=saving||uploading;
  return <Modal open title={<ModalTitle title={item?"编辑问题":"新增问题"} icon={<EditOutlined/>}/>} width={MODAL_WIDTH.xl} maskClosable={false} closable={!busy} keyboard={!busy} onCancel={close}
    footer={<Space><Button disabled={busy} onClick={close}>取消</Button><Button type="primary" loading={saving} disabled={uploading||!draft.title.trim()||(draft.type==="text"?!draft.answerHtml.trim():!blocks.length)} onClick={()=>void save()}>保存</Button></Space>}>
    <div className={MODAL_BODY_SCROLL_CLASS}>
      {error&&<Alert type="error" showIcon message={error} description="若数据已被其他管理员更新，请保留当前内容并重新加载详情。"/>}
      <div><Typography.Text strong>问题标题</Typography.Text><Input value={draft.title} maxLength={200} showCount disabled={busy} onChange={e=>update("title",e.target.value)} placeholder="请输入问题标题"/></div>
      <Space wrap size="large"><Space>类型<Radio.Group value={draft.type} disabled={busy} onChange={e=>update("type",e.target.value)} options={[{label:"文字",value:"text"},{label:"图文",value:"article"}]}/></Space><Space>排序<InputNumber value={draft.sortOrder} precision={0} disabled={busy} onChange={v=>update("sortOrder",v??0)}/></Space><Space>显示<Switch checked={draft.visible} disabled={busy} onChange={v=>update("visible",v)}/></Space></Space>
      {uploading&&<Alert type="info" showIcon message={"图片上传中 "+progress+"%（上传结束后可保存或取消）"}/>}
      <Row gutter={[16,16]}><Col xs={24} lg={14}><Typography.Title level={5}>内容编辑</Typography.Title>
        {draft.type==="text"?<Input.TextArea rows={14} value={draft.answerHtml} disabled={busy} maxLength={10000} showCount placeholder="输入 HTML 片段，仅支持安全排版标签" onChange={e=>update("answerHtml",e.target.value)}/>:<FaqBlocksEditor blocks={blocks} disabled={busy} onChange={changeBlocks} onUpload={upload}/>}
      </Col><Col xs={24} lg={10}><Typography.Title level={5}>实时预览</Typography.Title><div className="border rounded-lg p-3 dark:border-slate-700"><Typography.Title level={5}>{draft.title||"问题标题"}</Typography.Title><FaqContentPreview type={draft.type} answerHtml={draft.answerHtml} blocks={blocks}/></div></Col></Row>
    </div>
  </Modal>;
}
