import {useOpenDetail} from "../detail/detailContext";
import { useEffect, useState } from "react";
import { Alert, Button, Table, Tag, Space, Typography } from "antd";
import { fetchWithAuth } from "../../api/client";
import type { PaginatedListData } from "../../types/config";
import { formatTimestamp } from "../../utils/date";

type Device = {deviceKind:string;deviceId:string;deviceName:string;registeredHere:number;registrationCount?:number;accountCount?:number;historicalAccountCount?:number;lastIp?:string;firstSeenAt?:number;lastSeenAt?:number;lastLoginAt?:number};
type Row = Device & {userId?:string;username?:string;email?:string;phone?:string;sharedCount?:number;devices?:Device[]};
type Page = PaginatedListData<Row> & {registrationCount?:number;historicalAccountCount?:number;policy?:{enabled:boolean;maxAccounts:number}};
const platform=(kind:string)=>kind==="android"?"Android":"电脑端";
const origin=(registered:number)=><Tag color={registered?"green":"default"}>{registered?"本机注册":"历史登录"}</Tag>;
const time=(ts?:number)=>ts?formatTimestamp(ts):"-";
export default function UserDeviceRelationsPanel({path,mode}:{path:string;mode:"devices"|"related"|"accounts"}) {
  const [offset,setOffset]=useState(0),[page,setPage]=useState<Page|null>(null),[error,setError]=useState(""),[loading,setLoading]=useState(false);
  const openDetail=useOpenDetail();
  const [limit,setLimit]=useState(20),[revision,setRevision]=useState(0);
  useEffect(()=>{setOffset(0);setPage(null);},[path]);
  useEffect(()=>{
    let active=true;
    setError("");setLoading(true);
    fetchWithAuth(path+"?offset="+offset+"&limit="+limit).then(async res=>{
      const body=await res.json();
      if(!res.ok||!body.success||!body.data) throw new Error(body.msg||"关联信息获取失败");
      if(active)setPage(body.data as Page);
    }).catch(e=>{if(active)setError(e instanceof Error?e.message:"关联信息获取失败");}).finally(()=>{if(active)setLoading(false);});
    return ()=>{active=false;};
  },[path,offset,limit,revision]);
  const columns=mode==="devices"?[
    {title:"设备",key:"device",render:(_:unknown,r:Row)=><Space direction="vertical" size={0}><Button type="link" size="small" onClick={()=>openDetail({type:"device",id:r.deviceId,kind:r.deviceKind==="android"?"android":"desktop"})}>{r.deviceName}</Button><Typography.Text type="secondary" copyable={{text:r.deviceId}}>{platform(r.deviceKind)} · {r.deviceId.slice(0,8)}</Typography.Text></Space>},
    {title:"关联账号数",dataIndex:"accountCount"},
    {title:"历史关联账号",dataIndex:"historicalAccountCount"},
    {title:"历史注册数",key:"registration",render:(_:unknown,r:Row)=>page?.policy?.enabled?<Tag color={(r.registrationCount??0)>=page.policy.maxAccounts?"red":"green"}>{r.registrationCount} / {page.policy.maxAccounts}</Tag>:String(r.registrationCount??0)},
    {title:"来源",key:"origin",render:(_:unknown,r:Row)=>origin(r.registeredHere)},
    {title:"最近 IP",dataIndex:"lastIp"},
    {title:"首次关联",key:"firstSeenAt",render:(_:unknown,r:Row)=>time(r.firstSeenAt)},
    {title:"最近登录",key:"lastLoginAt",render:(_:unknown,r:Row)=>time(r.lastLoginAt)},
  ]:[
    {title:"用户",key:"user",render:(_:unknown,r:Row)=><Space direction="vertical" size={0}><Button type="link" size="small" disabled={!r.userId} onClick={()=>r.userId&&openDetail({type:"user",id:r.userId})}>{r.username}</Button><Typography.Text type="secondary">{r.email?.endsWith("@phone.invalid")?r.phone:r.email||r.phone||"-"}</Typography.Text><Typography.Text copyable={{text:r.userId}} type="secondary">{r.userId}</Typography.Text></Space>},
    ...(mode==="related"?[{title:"共享设备",key:"devices",render:(_:unknown,r:Row)=><Space direction="vertical" size={2}>{r.devices?.map(d=><div key={d.deviceKind+":"+d.deviceId}>{d.deviceName} · {platform(d.deviceKind)} {origin(d.registeredHere)}</div>)}{(r.sharedCount??0)>20&&<Typography.Text type="secondary">共 {r.sharedCount} 台设备</Typography.Text>}</Space>}]:[{title:"来源",key:"origin",render:(_:unknown,r:Row)=>origin(r.registeredHere)}]),
  ];
  return <Space direction="vertical" style={{width:"100%"}}>
    <Button onClick={()=>setRevision(v=>v+1)}>刷新</Button>
    {error&&<Alert type="error" showIcon message={error}/>}
    {mode==="accounts"&&page&&<Alert type="info" message={"历史关联 "+(page.historicalAccountCount??0)+" 个账号；设备与账号分别累计下载配额"}/>}
    {mode==="accounts"&&page&&<Alert type="info" message={"历史注册 "+page.registrationCount+" 个；当前关联 "+page.total+" 个账户"+(page.policy?.enabled?"；注册上限 "+page.policy.maxAccounts+" 个":"；注册限制未启用")}/>}
    <Table<Row> bordered size="small" loading={loading} rowKey={r=>r.userId||r.deviceKind+":"+r.deviceId} dataSource={page?.list??[]} columns={[...columns,{title:"最近关联时间",key:"lastSeenAt",render:(_:unknown,r:Row)=>time(r.lastSeenAt)}]} pagination={{current:Math.floor(offset/limit)+1,pageSize:limit,total:page?.total??0,showSizeChanger:true,pageSizeOptions:[10,20,50,100],onChange:(p,size)=>{setOffset(size===limit?(p-1)*size:0);setLimit(size)},showTotal:t=>"共 "+t+" 项"}}/>
  </Space>;
}
