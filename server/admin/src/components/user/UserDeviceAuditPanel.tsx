
import { useEffect, useState } from "react";
import { Alert, Table, Space, Tag, Typography } from "antd";
import { fetchWithAuth } from "../../api/client";
import type { PaginatedListData } from "../../types/config";
import { formatTimestamp } from "../../utils/date";
type Row={id:string;userId:string|null;deviceKind:string;deviceId:string;installationId:string|null;eventType:string;authMethod:string|null;clientIp:string;errorCode:string|null;createdAt:number;snapshot:Record<string,string|number|null>};
const events:Record<string,string>={register:"注册成功",login:"登录成功",registration_denied:"注册被拒绝",device_first_report:"设备首次审计",installation_observed:"观察到其他安装实例",device_report_changed:"设备上报变化"};
const methods:Record<string,string>={password:"密码",email:"邮箱验证码",phone:"手机验证码",code:"验证码",register:"注册验证码预检",login:"快捷登录预检"};
const labels:Record<string,string>={deviceName:"设备名称",brand:"品牌",model:"型号",osVersion:"系统版本",sdkVersion:"SDK",appVersion:"客户端版本",appVersionCode:"版本编号",firstInstallTime:"客户端报告首次安装",lastUpdateTime:"客户端报告更新时间",countryCode:"地区",timezone:"时区",locale:"语言",hostname:"主机名称",osName:"系统",platform:"平台",arch:"架构"};
export default function UserDeviceAuditPanel({path}:{path:string}){
  const [offset,setOffset]=useState(0),[page,setPage]=useState<PaginatedListData<Row>|null>(null),[loading,setLoading]=useState(false),[error,setError]=useState("");
  const limit=10;
  useEffect(()=>{setOffset(0);setPage(null);},[path]);
  useEffect(()=>{
    let active=true;
    setLoading(true);setError("");
    fetchWithAuth(path+"?offset="+offset+"&limit="+limit).then(async r=>{
      const b=await r.json();if(!r.ok||!b.success)throw Error(b.msg||"审计日志获取失败");
      if(active)setPage(b.data);
    }).catch(e=>{if(active)setError(e instanceof Error?e.message:"审计日志获取失败");}).finally(()=>{if(active)setLoading(false);});
    return ()=>{active=false;};
  },[path,offset]);
  return <Space direction="vertical" style={{width:"100%"}}>
    <Typography.Text type="secondary">仅显示上线后实际记录的事件，安装实例和 IP 变化不等同不同物理设备。</Typography.Text>
    {error&&<Alert type="error" message={error} showIcon/>}
    <Table<Row> bordered size="small" rowKey="id" loading={loading} dataSource={page?.list??[]} scroll={{x:760}} columns={[
      {title:"时间",dataIndex:"createdAt",render:(v:number)=>formatTimestamp(v)},
      {title:"事件",dataIndex:"eventType",render:(v:string,r:Row)=><Space direction="vertical" size={0}><Tag color={v==="registration_denied"?"red":v==="installation_observed"?"orange":"default"}>{events[v]??"其他事件"}</Tag>{r.errorCode&&<Typography.Text type="secondary" copyable>{r.errorCode}</Typography.Text>}</Space>},
      {title:"认证方式",dataIndex:"authMethod",render:(v:string|null)=>v?methods[v]??"其他":"-"},
      {title:"账号",dataIndex:"userId",render:(v:string|null)=>v?<Typography.Text copyable={{text:v}}>{v.slice(0,8)}</Typography.Text>:"-"},
      {title:"设备 / 安装实例",key:"device",render:(_,r)=><Space direction="vertical" size={0}><Typography.Text copyable={{text:r.deviceId}}>{r.deviceKind==="android"?"Android":"电脑端"} · {r.deviceId.slice(0,8)}</Typography.Text>{r.installationId?<Typography.Text type="secondary" copyable={{text:r.installationId}}>实例 {r.installationId.slice(0,8)}</Typography.Text>:<Typography.Text type="secondary">旧版未提供</Typography.Text>}</Space>},
      {title:"IP",dataIndex:"clientIp",render:(v:string)=><Typography.Text copyable>{v}</Typography.Text>},
    ]} expandable={{rowExpandable:r=>Object.keys(r.snapshot??{}).length>0,expandedRowRender:r=><Space wrap>{Object.entries(r.snapshot).map(([k,v])=><Typography.Text key={k}>{labels[k]??k}：{v==null?"-":k.endsWith("Time")&&typeof v==="number"?formatTimestamp(v):String(v)}</Typography.Text>)}</Space>}} pagination={{current:Math.floor(offset/limit)+1,pageSize:limit,total:page?.total??0,showSizeChanger:false,onChange:p=>setOffset((p-1)*limit),showTotal:t=>"共 "+t+" 项"}}/>
  </Space>;
}
