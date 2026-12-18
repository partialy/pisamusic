import RawRecordTable from "../table/RawRecordTable";
import {useOpenDetail} from "../detail/detailContext";

import { useEffect, useState } from "react";
import { Alert, Button, DatePicker, Select, Space, Tag, Typography } from "antd";
import { fetchWithAuth } from "../../api/client";
import type { PaginatedListData } from "../../types/config";
import { formatTimestamp } from "../../utils/date";
type Row={id:string;userId:string|null;deviceKind:string;deviceId:string;installationId:string|null;eventType:string;authMethod:string|null;clientIp:string;errorCode:string|null;createdAt:number;snapshot:Record<string,string|number|null>};
const events:Record<string,string>={register:"注册成功",login:"登录成功",login_failed:"登录失败",registration_denied:"注册被拒绝",device_first_report:"设备首次审计",installation_observed:"观察到其他安装实例",device_report_changed:"设备上报变化"};
const methods:Record<string,string>={password:"密码",email:"邮箱验证码",phone:"手机验证码",code:"验证码",register:"注册验证码预检",login:"快捷登录预检"};
const labels:Record<string,string>={
  androidId:"Android ID",clientId:"客户端 ID",
  deviceName:"设备名称",brand:"品牌",model:"型号",osVersion:"系统版本",sdkVersion:"SDK",
  appVersion:"客户端版本",appVersionCode:"版本编号",firstInstallTime:"客户端报告首次安装",
  lastUpdateTime:"客户端报告更新时间",countryCode:"地区",timezone:"时区",locale:"语言",
  hostname:"主机名称",osName:"系统",platform:"平台",arch:"架构",
  manufacturer:"制造商",device:"设备代号",product:"产品名",certModel:"认证型号",
  display:"构建标识",release:"发行版本",packageName:"包名",cpuAbi:"CPU 架构",
  totalMemoryMB:"内存(MB)",totalStorageMB:"存储空间(MB)",totalMemory:"总内存(字节)",cpus:"CPU 核心数",
  screenWidthPx:"屏幕宽",screenHeightPx:"屏幕高",densityDpi:"DPI",
  installSource:"安装来源",homedir:"用户目录",verifiedInstanceId:"验签实例",
  changedSummary:"变更明细",changedFields:"变更字段",
};
export default function UserDeviceAuditPanel({path,userOnly=false}:{path:string;userOnly?:boolean}){
  const [offset,setOffset]=useState(0),[page,setPage]=useState<PaginatedListData<Row>|null>(null),[loading,setLoading]=useState(false),[error,setError]=useState("");
  const [limit,setLimit]=useState(20),[revision,setRevision]=useState(0);
  const [filter,setFilter]=useState<Record<string,string>>({});
  const openDetail=useOpenDetail();
  const apply=(key:string,value?:string)=>{setOffset(0);setFilter(f=>({...f,[key]:value??""}))};
  const query=new URLSearchParams({offset:String(offset),limit:String(limit),...(userOnly?{authOnly:"true"}:{}),...Object.fromEntries(Object.entries(filter).filter(([,v])=>v))}).toString();
  useEffect(()=>{setOffset(0);setPage(null);},[path]);
  useEffect(()=>{
    let active=true;
    setLoading(true);setError("");
    fetchWithAuth(path+"?"+query).then(async r=>{
      const b=await r.json();if(!r.ok||!b.success)throw Error(b.msg||"审计日志获取失败");
      if(active)setPage(b.data);
    }).catch(e=>{if(active)setError(e instanceof Error?e.message:"审计日志获取失败");}).finally(()=>{if(active)setLoading(false);});
    return ()=>{active=false;};
  },[path,query,revision]);
  return <Space direction="vertical" style={{width:"100%"}}>
    <Typography.Text type="secondary">仅显示近 90 天实际记录的事件；同一设备、账号、方式及原因的失败事件 30 秒内仅保留首次事件，日志条数不代表实际失败次数。</Typography.Text>
    <Space wrap>
      <Select placeholder="全部事件" allowClear style={{width:150}} value={filter.eventType||undefined} onChange={v=>apply("eventType",v)} options={Object.entries(events).filter(([v])=>!userOnly||["login","login_failed","register","registration_denied"].includes(v)).map(([value,label])=>({value,label}))}/>
      {userOnly&&<Select placeholder="全部平台" allowClear style={{width:130}} value={filter.deviceKind||undefined} onChange={v=>apply("deviceKind",v)} options={[{value:"android",label:"Android"},{value:"desktop",label:"电脑端"}]}/>}
      <Select placeholder="全部认证方式" allowClear style={{width:150}} value={filter.authMethod||undefined} onChange={v=>apply("authMethod",v)} options={Object.entries(methods).map(([value,label])=>({value,label}))}/>
      <DatePicker.RangePicker showTime onChange={v=>{setOffset(0);setFilter(f=>({...f,startAt:v?.[0]?String(v[0].valueOf()):"",endAt:v?.[1]?String(v[1].valueOf()):""}))}}/>
      <Button onClick={()=>setRevision(v=>v+1)}>刷新</Button>
    </Space>
    {error&&<Alert type="error" message={error} showIcon/>}
    <RawRecordTable<Row> rawEntity="device-audit"  bordered size="small" rowKey="id" loading={loading} dataSource={page?.list??[]} scroll={{x:760}} columns={[
      {title:"时间",dataIndex:"createdAt",render:(v:number)=>formatTimestamp(v)},
      {title:"事件",dataIndex:"eventType",render:(v:string,r:Row)=><Space direction="vertical" size={0}><Tag color={(v==="registration_denied"||v==="login_failed")?"red":r.errorCode==="DEVICE_HARDWARE_MISMATCH"?"volcano":v==="installation_observed"?"orange":v==="device_report_changed"?"gold":"default"}>{r.errorCode==="DEVICE_HARDWARE_MISMATCH"?"硬件参数变化":events[v]??"其他事件"}</Tag>{r.errorCode&&<Typography.Text type="secondary" copyable>{r.errorCode}</Typography.Text>}</Space>},
      {title:"变更明细",key:"changedSummary",width:240,render:(_:unknown,r:Row)=>r.snapshot?.changedSummary?<Typography.Text type="warning">{String(r.snapshot.changedSummary)}</Typography.Text>:"-"},
      {title:"认证方式",dataIndex:"authMethod",render:(v:string|null)=>v?methods[v]??"其他":"-"},
      {title:"账号",dataIndex:"userId",render:(v:string|null)=>v?<Space><Button type="link" size="small" onClick={()=>openDetail({type:"user",id:v})}>{v.slice(0,8)}</Button><Typography.Text copyable={{text:v}}/></Space>:"-"},
      {title:"设备 / 安装实例",key:"device",render:(_,r)=><Space direction="vertical" size={0}><Space><Button type="link" size="small" onClick={()=>openDetail({type:"device",id:r.deviceId,kind:r.deviceKind==="android"?"android":"desktop"})}>{r.deviceKind==="android"?"Android":"电脑端"} · {r.deviceId.slice(0,8)}</Button><Typography.Text copyable={{text:r.deviceId}}/></Space>{r.installationId?<Typography.Text type="secondary" copyable={{text:r.installationId}}>实例 {r.installationId.slice(0,8)}</Typography.Text>:<Typography.Text type="secondary">旧版未提供</Typography.Text>}</Space>},
      {title:"IP",dataIndex:"clientIp",render:(v:string)=><Typography.Text copyable>{v}</Typography.Text>},
    ]} expandable={{rowExpandable:r=>Object.keys(r.snapshot??{}).length>0,expandedRowRender:r=><Space wrap>{Object.entries(r.snapshot).map(([k,v])=><Typography.Text key={k}>{labels[k]??k}：{v==null?"-":k.endsWith("Time")&&typeof v==="number"?formatTimestamp(v):String(v)}</Typography.Text>)}</Space>}} pagination={{current:Math.floor(offset/limit)+1,pageSize:limit,total:page?.total??0,showSizeChanger:true,pageSizeOptions:[10,20,50,100],onChange:(p,size)=>{setOffset(size===limit?(p-1)*size:0);setLimit(size)},showTotal:t=>"共 "+t+" 项"}}/>
  </Space>;
}
