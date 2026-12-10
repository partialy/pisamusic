
import {useEffect,useState} from "react";
import {Alert,Button,Input,Modal,Segmented,Space,Table,Typography,message} from "antd";
import {fetchWithAuth} from "../../api/client";
import {formatTimestamp} from "../../utils/date";

type Batch={id:string;userId:string|null;createdAt:number;clientIp:string;itemCount:number;regularCount:number;extraCount:number;instanceId:string|null};
type Operation={id:string;batchId:string;fromInstance:string|null;toInstance:string|null;actor:string;reason:string;createdAt:number};
type Page<T>={list:T[];total:number};
function short(v:string|null){return v?v.slice(0,8):"原共享组";}
function Id({value}:{value:string|null}){return value?<Typography.Text copyable={{text:value}}>{short(value)}</Typography.Text>:<Typography.Text type="secondary">原共享组</Typography.Text>;}
export default function DeviceLegacyBatchPanel({path,revision,active=true,onReviewed}:{path:string;revision:number;active?:boolean;onReviewed?:()=>void}){
  const [page,setPage]=useState<Page<Batch>|null>(null),[ops,setOps]=useState<Page<Operation>|null>(null);
  const [offset,setOffset]=useState(0),[opOffset,setOpOffset]=useState(0),[refresh,setRefresh]=useState(0),[error,setError]=useState(""),[loading,setLoading]=useState(false);
  const [tab,setTab]=useState("list"),[limit,setLimit]=useState(20),[opLimit,setOpLimit]=useState(20),[opLoading,setOpLoading]=useState(false);
  const [selected,setSelected]=useState<Batch|null>(null),[instance,setInstance]=useState(""),[reason,setReason]=useState(""),[saving,setSaving]=useState(false);
  useEffect(()=>{
    if(!active||tab!=="list")return;
    let alive=true;setLoading(true);setError("");
    fetchWithAuth(path+"?offset="+offset+"&limit="+limit).then(async r=>{const b=await r.json();if(!r.ok||!b.success)throw Error(b.msg||"历史批次查询失败");if(alive)setPage(b.data);}).catch(e=>{if(alive)setError(e.message)}).finally(()=>{if(alive)setLoading(false)});
    return()=>{alive=false};
  },[path,offset,limit,revision,refresh,tab,active]);
  useEffect(()=>{
    if(!active||tab!=="operations")return;
    let alive=true;setOpLoading(true);setError("");
    fetchWithAuth(path+"/operations?offset="+opOffset+"&limit="+opLimit).then(async r=>{const b=await r.json();if(!r.ok||!b.success)throw Error(b.msg||"历史归属日志查询失败");if(alive)setOps(b.data);}).catch(e=>{if(alive)setError(e.message)}).finally(()=>{if(alive)setOpLoading(false)});
    return()=>{alive=false};
  },[path,opOffset,opLimit,revision,refresh,tab,active]);
  async function apply(){
    if(!selected||!reason.trim())return;
    setSaving(true);
    try{
      const r=await fetchWithAuth(path+"/review",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({batchId:selected.id,instanceId:instance.trim()||null,reason:reason.trim()})});
      const b=await r.json();if(!r.ok||!b.success)throw Error(b.msg||"历史归属调整失败");
      message.success("历史归属已更新，原始下载流水保留");setSelected(null);setRefresh(v=>v+1);onReviewed?.();
    }catch(e){message.error(e instanceof Error?e.message:"历史归属调整失败");}finally{setSaving(false);}
  }
  return <Space direction="vertical" style={{width:"100%"}}>
    <Alert type="info" showIcon message="旧下载流水的设备归属" description="仅在有明确证据时，将没有验签归属的旧批次分配至已核实实例。未分配批次留在原共享组；可以撤回人工分配。账号次数和永久余额均不变。"/>
    {error&&<Alert type="error" message={error}/>}
    <Space><Button onClick={()=>setRefresh(v=>v+1)}>刷新</Button><Segmented value={tab} onChange={setTab} options={[{label:"批次列表",value:"list"},{label:"归属操作记录",value:"operations"}]}/></Space>
    {tab==="list"?<Table<Batch> bordered size="small" rowKey="id" dataSource={page?.list??[]} loading={loading} scroll={{x:800}} columns={[
      {title:"批次 / 时间",render:(_,r)=><Space direction="vertical" size={0}><Typography.Text copyable={{text:r.id}}>{r.id.slice(0,8)}</Typography.Text>{formatTimestamp(r.createdAt)}</Space>},
      {title:"账号",render:(_,r)=>r.userId?<Typography.Text copyable={{text:r.userId}}>{r.userId.slice(0,8)}</Typography.Text>:"游客"},
      {title:"IP",dataIndex:"clientIp"},
      {title:"计次",render:(_,r)=>"常规 "+r.regularCount+" / 额外 "+r.extraCount+" / 合计 "+r.itemCount},
      {title:"人工归属",render:(_,r)=><Id value={r.instanceId}/>},
      {title:"操作",render:(_,r)=><Button type="link" onClick={()=>{setSelected(r);setInstance(r.instanceId??"");setReason("");}}>核实批次</Button>}
    ]} pagination={{current:Math.floor(offset/limit)+1,pageSize:limit,total:page?.total??0,onChange:(p,size)=>{setOffset(size===limit?(p-1)*size:0);setLimit(size)},showSizeChanger:true,pageSizeOptions:[10,20,50,100]}}/>
    :<Table<Operation> loading={opLoading} bordered size="small" rowKey="id" dataSource={ops?.list??[]} scroll={{x:650}} columns={[
      {title:"时间",dataIndex:"createdAt",render:(v:number)=>formatTimestamp(v)},
      {title:"批次",dataIndex:"batchId",render:(v:string)=><Typography.Text copyable={{text:v}}>{v.slice(0,8)}</Typography.Text>},
      {title:"原归属",dataIndex:"fromInstance",render:(v:string|null)=><Id value={v}/>},
      {title:"新归属",dataIndex:"toInstance",render:(v:string|null)=><Id value={v}/>},
      {title:"管理员",dataIndex:"actor"},{title:"核实原因",dataIndex:"reason"}
    ]} pagination={{current:Math.floor(opOffset/opLimit)+1,pageSize:opLimit,total:ops?.total??0,onChange:(p,size)=>{setOpOffset(size===opLimit?(p-1)*size:0);setOpLimit(size)},showSizeChanger:true,pageSizeOptions:[10,20,50,100]}}/>}
    <Modal title="核实历史下载批次" open={!!selected} onCancel={()=>{if(!saving)setSelected(null)}} onOk={()=>void apply()} confirmLoading={saving} okButtonProps={{disabled:!reason.trim()||!!instance.trim()&&!/^[a-f0-9]{64}$/.test(instance.trim())}} okText="确认归属" cancelText="取消">
      <Space direction="vertical" style={{width:"100%"}}>
        <Typography.Text type="secondary">从安装实例 Tab 的验签实例表复制完整密钥 ID（64 位），留空则撤回到原共享组。不得仅凭账号或 IP 猜测物理设备。</Typography.Text>
        <Input value={instance} onChange={e=>setInstance(e.target.value)} placeholder="完整实例密钥 ID（可留空）" maxLength={64}/>
        <Input.TextArea value={reason} onChange={e=>setReason(e.target.value)} rows={3} maxLength={512} showCount placeholder="核实依据（必填）"/>
      </Space>
    </Modal>
  </Space>;
}
