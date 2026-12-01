import {Button,Card,Input,Space,Upload,Image,Typography} from "antd";
import {ArrowUpOutlined,ArrowDownOutlined,DeleteOutlined,PlusOutlined,UploadOutlined} from "@ant-design/icons";
import type {FaqBlock} from "../../types/faq";
type Props={blocks:FaqBlock[];disabled:boolean;onChange:(blocks:FaqBlock[])=>void;onUpload:(file:File)=>Promise<void>};
export function FaqBlocksEditor({blocks,disabled,onChange,onUpload}:Props){
  const update=(index:number,block:FaqBlock)=>onChange(blocks.map((b,i)=>i===index?block:b));
  function move(index:number,delta:number){const next=[...blocks];[next[index],next[index+delta]]=[next[index+delta],next[index]];onChange(next);}
  return <div className="space-y-3">
    {blocks.map((block,index)=><Card key={index} size="small" title={index+1+" · "+(block.type==="html"?"文字段":"图片")}
      extra={<Space><Button size="small" icon={<ArrowUpOutlined/>} disabled={disabled||index===0} onClick={()=>move(index,-1)}/><Button size="small" icon={<ArrowDownOutlined/>} disabled={disabled||index===blocks.length-1} onClick={()=>move(index,1)}/><Button size="small" danger icon={<DeleteOutlined/>} disabled={disabled} onClick={()=>onChange(blocks.filter((_,i)=>i!==index))}/></Space>}>
      {block.type==="html"?<Input.TextArea disabled={disabled} value={block.html} rows={4} maxLength={10000} showCount placeholder="输入 HTML 正文" onChange={e=>update(index,{...block,html:e.target.value})}/>:<div className="flex gap-3 items-start">{block.url&&<Image width={112} src={block.url} alt={block.alt}/>}<div className="flex-1"><Typography.Text type="secondary">图片说明（可选）</Typography.Text><Input maxLength={200} disabled={disabled} value={block.alt} onChange={e=>update(index,{...block,alt:e.target.value})}/></div></div>}
    </Card>)}
    <Space wrap><Button disabled={disabled||blocks.length>=50} icon={<PlusOutlined/>} onClick={()=>onChange([...blocks,{type:"html",html:""}])}>新增文字段</Button>
      <Upload showUploadList={false} accept="image/jpeg,image/png,image/webp" disabled={disabled||blocks.length>=50} beforeUpload={file=>{void onUpload(file);return false;}}><Button disabled={disabled||blocks.length>=50} icon={<UploadOutlined/>}>上传图片</Button></Upload><Typography.Text type="secondary">最多50块；单张图片不超过10MB</Typography.Text></Space>
  </div>;
}
