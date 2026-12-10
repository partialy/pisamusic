

import { useEffect,useState } from "react";
import { Alert,Button,Input,Modal,Select,Segmented,Space,Table,Tag,Typography,message } from "antd";
import { fetchWithAuth } from "../../api/client";
import { formatTimestamp } from "../../utils/date";

type Instance={id:string;installationId:string;groupId:string;reviewed:boolean;firstSeenAt:number;lastSeenAt:number;lastIp:string;userIds:string[]};
type Page={list:Instance[];total:number;offset:number;limit:number;requiresReview:boolean};
type Operation={id:string;instanceId:string;fromGroup:string;toGroup:string;actor:string;reason:string;createdAt:number};
type OperationPage={list:Operation[];total:number};
const groupLabel=(v:string)=>v==="legacy"?"原共享组":v.slice(0,8);
export default function DeviceInstancePanel({path,active=true,externalRevision=0,onReviewed}:{path:string;active?:boolean;externalRevision?:number;onReviewed?:()=>void}){
  const [page,setPage]=useState<Page|null>(null),[offset,setOffset]=useState(0),[revision,setRevision]=useState(0),[error,setError]=useState(""),[loading,setLoading]=useState(false);
  const [tab,setTab]=useState("list"),[limit,setLimit]=useState(20),[opLimit,setOpLimit]=useState(20),[opLoading,setOpLoading]=useState(false);
  const [selected,setSelected]=useState<Instance|null>(null),[target,setTarget]=useState("split"),[reason,setReason]=useState(""),[saving,setSaving]=useState(false);
  const [operations,setOperations]=useState<OperationPage|null>(null),[operationOffset,setOperationOffset]=useState(0);
  const [groups,setGroups]=useState<{value:string;label:string}[]>([]);
  useEffect(()=>{
    if(!active||tab!=="list")return;
    let alive=true;setLoading(true);setError("");
    fetchWithAuth(path+"?offset="+offset+"&limit="+limit).then(async r=>{const b=await r.json();if(!r.ok||!b.success)throw Error(b.msg||"实例查询失败");if(alive){setPage(b.data);setGroups((b.data.groups??[]).map((v:string)=>({value:v,label:"合并至 "+groupLabel(v)})));}}).catch(e=>{if(alive)setError(e.message);}).finally(()=>{if(alive)setLoading(false);});
    return()=>{alive=false};
  },[path,offset,limit,revision,externalRevision,tab,active]);
  useEffect(()=>{
    if(!active||tab!=="operations")return;
    let alive=true;setOpLoading(true);setError("");
    fetchWithAuth(path+"/operations?offset="+operationOffset+"&limit="+opLimit).then(async r=>{const b=await r.json();if(!r.ok||!b.success)throw Error(b.msg||"操作日志查询失败");if(alive)setOperations(b.data);}).catch(e=>{if(alive)setError(e.message);}).finally(()=>{if(alive)setOpLoading(false)});
    return()=>{alive=false};
  },[path,operationOffset,opLimit,revision,externalRevision,tab,active]);
  async function apply(){
    if(!selected||!reason.trim())return;
    setSaving(true);
    try{
      const res=await fetchWithAuth(path+"/review",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({instanceId:selected.id,target,reason:reason.trim()})});
      const b=await res.json();if(!res.ok||!b.success)throw Error(b.msg||"设备核实失败");
      message.success("设备归属已更新，原实例凭证已失效");setSelected(null);setRevision(v=>v+1);onReviewed?.();
    }catch(e){message.error(e instanceof Error?e.message:"设备核实失败");}finally{setSaving(false);}
  }
  return <Space direction="vertical" style={{width:"100%"}}>
    <Alert showIcon type={page?.requiresReview?"warning":"info"} message={page?.requiresReview?"已进入设备冲突审核模式：未核实实例和旧版无签名凭证暂不能下载":"安装实例已验签不代表不同物理设备；新实例默认共享原配额组。"} description="请结合实际用户、登录记录和设备证据核实。拆分会移动已明确归属的实例下载流水，未归属旧流水留在原共享组；不会清空账号配额或永久次数。"/>
    {error&&<Alert type="error" message={error}/>}
    <Space><Button onClick={()=>setRevision(v=>v+1)}>刷新</Button><Typography.Text type="secondary">验签实例 {page?.total??0} 个</Typography.Text></Space>
    <Segmented value={tab} onChange={setTab} options={[{label:"实例列表",value:"list"},{label:"拆分 / 合并记录",value:"operations"}]}/>
    {tab==="list"?<Table<Instance> bordered size="small" rowKey="id" loading={loading} scroll={{x:850}} dataSource={page?.list??[]} columns={[
      {title:"安装实例 / 密钥",render:(_,r)=><Space direction="vertical" size={0}><Typography.Text copyable={{text:r.installationId}}>{r.installationId.slice(0,8)}</Typography.Text><Typography.Text type="secondary" copyable={{text:r.id}}>密钥 {r.id.slice(0,8)}</Typography.Text></Space>},
      {title:"账号（验签后关联）",render:(_,r)=><Space direction="vertical" size={0}>{r.userIds.map(id=><Typography.Text key={id} copyable={{text:id}}>{id.slice(0,8)}</Typography.Text>)}</Space>},
      {title:"配额归属",render:(_,r)=><Space direction="vertical" size={0}><Typography.Text copyable={{text:r.groupId}}>{groupLabel(r.groupId)}</Typography.Text><Tag color={r.reviewed?"green":"default"}>{r.reviewed?"已核实":"待核实"}</Tag></Space>},
      {title:"首次 / 最近验签",render:(_,r)=><Space direction="vertical" size={0}>{formatTimestamp(r.firstSeenAt)}{formatTimestamp(r.lastSeenAt)}</Space>},
      {title:"最近 IP",dataIndex:"lastIp"},
      {title:"操作",render:(_,r)=><Button type="link" onClick={()=>{setSelected(r);setTarget("split");setReason("");}}>核实归属</Button>},
    ]} pagination={{current:Math.floor(offset/limit)+1,pageSize:limit,total:page?.total??0,onChange:(p,size)=>{setOffset(size===limit?(p-1)*size:0);setLimit(size)},showSizeChanger:true,pageSizeOptions:[10,20,50,100]}}/>
    :<Table<Operation> loading={opLoading} bordered scroll={{x:650}} size="small" rowKey="id" dataSource={operations?.list??[]} columns={[
      {title:"时间",dataIndex:"createdAt",render:(v:number)=>formatTimestamp(v)},
      {title:"实例",dataIndex:"instanceId",render:(v:string)=><Typography.Text copyable={{text:v}}>{v.slice(0,8)}</Typography.Text>},
      {title:"归属变化",render:(_,r)=>groupLabel(r.fromGroup)+" → "+groupLabel(r.toGroup)},
      {title:"管理员",dataIndex:"actor"},{title:"核实原因",dataIndex:"reason"}
    ]} pagination={{current:Math.floor(operationOffset/opLimit)+1,pageSize:opLimit,total:operations?.total??0,onChange:(p,size)=>{setOperationOffset(size===opLimit?(p-1)*size:0);setOpLimit(size)},showSizeChanger:true,pageSizeOptions:[10,20,50,100]}}/>}

    <Modal title="核实安装实例的设备归属" open={!!selected} onCancel={()=>{if(!saving)setSelected(null)}} onOk={()=>void apply()} okText="确认变更" cancelText="取消" confirmLoading={saving} okButtonProps={{disabled:!reason.trim()}}>
      <Space direction="vertical" style={{width:"100%"}}>
        <Alert type="warning" showIcon message="只有确认不同物理设备时才选择拆分；重新安装同一设备应合并到原配额组。操作后需重新领证。"/>
        <Select style={{width:"100%"}} value={target} onChange={setTarget} options={[{value:"split",label:"拆分为独立配额组"},{value:"shared",label:"核实并保留 / 合并至原共享组"},...groups.filter(g=>g.value!=="legacy"&&g.value!==selected?.groupId)]}/>
        <Input.TextArea value={reason} onChange={e=>setReason(e.target.value)} placeholder="填写核实依据（必填）" maxLength={512} showCount rows={3}/>
      </Space>
    </Modal>
  </Space>;
}
