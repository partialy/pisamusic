import { useCallback,useEffect,useState } from "react";
import { Alert,Button,DatePicker,Descriptions,Drawer,Input,Select,Space,Tag,Typography } from "antd";
import { EyeOutlined,ReloadOutlined } from "@ant-design/icons";
import dayjs from "dayjs";
import RawRecordTable from "../table/RawRecordTable";
import { useAdminWorkspaceStore } from "../../hooks/useAdminWorkspaceStore";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { fetchAdminLoginLogs,type AdminLoginLog,type LoginLogFilter } from "../../api/adminSystemLogs";
import { formatTimestampFull } from "../../utils/date";

const initial={filter:{} as LoginLogFilter,page:1,pageSize:20};
const outcomes={success:{label:"成功",color:"success"},failure:{label:"失败",color:"error"},error:{label:"系统异常",color:"warning"}};
const reasons:Record<string,string>={authenticated:"认证成功",invalid_input:"参数缺失或无效",invalid_credentials:"账号或密码错误",internal_error:"服务内部异常"};
function resultTag(row:AdminLoginLog){const o=outcomes[row.outcome];return <Tag color={o?.color}>{o?.label??"未知"}</Tag>;}
export default function AdminLoginLogsTab(){
  const {snapshot,update}=useAdminWorkspaceStore("systemLogs",initial);
  const {filter,page,pageSize}=snapshot;
  const {registerPageActions}=useAdminLayout();
  const [rows,setRows]=useState<AdminLoginLog[]>([]),[total,setTotal]=useState(0),[loading,setLoading]=useState(false),[error,setError]=useState("");
  const [selected,setSelected]=useState<AdminLoginLog|null>(null),[revision,setRevision]=useState(0);
  const refresh=useCallback(()=>setRevision(v=>v+1),[]);
  useEffect(()=>{registerPageActions({refresh});return()=>registerPageActions(null);},[registerPageActions,refresh]);
  useEffect(()=>{
    const controller=new AbortController();setLoading(true);setError("");setRows([]);setSelected(null);
    void fetchAdminLoginLogs({...filter,offset:(page-1)*pageSize,limit:pageSize},controller.signal).then(r=>{
      if(controller.signal.aborted)return;setRows(r.list);setTotal(r.total);
      if(page>1&&r.total<=(page-1)*pageSize)update({page:Math.max(1,Math.ceil(r.total/pageSize))});
    }).catch(e=>{if(!controller.signal.aborted){setTotal(0);setError(e instanceof Error?e.message:"读取失败");}})
      .finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    return()=>controller.abort();
  },[filter,page,pageSize,revision,update]);
  const patch=(values:LoginLogFilter)=>update({filter:{...filter,...values},page:1});
  return <section className="pisa-panel">
    <div className="pisa-panel-head"><div><h2 className="pisa-panel-title">后台登录日志</h2><p className="pisa-page-desc">记录管理员主动登录请求，保留最近 90 天；不含密码、令牌和 Cookie。</p></div><Button icon={<ReloadOutlined/>} onClick={refresh}>刷新</Button></div>
    <div className="pisa-panel-body space-y-3">
      <Space wrap>
        <Input.Search key={filter.username??""} defaultValue={filter.username} placeholder="管理员账号（精确）" allowClear onSearch={username=>patch({username})}/>
        <Input.Search key={filter.ip??""} defaultValue={filter.ip} placeholder="客户端 IP（精确）" allowClear onSearch={ip=>patch({ip})}/>
        <Select value={filter.outcome} allowClear placeholder="登录结果" style={{width:132}} onChange={outcome=>patch({outcome})} options={Object.entries(outcomes).map(([value,item])=>({value,label:item.label}))}/>
        <DatePicker.RangePicker value={filter.from&&filter.to?[dayjs(filter.from),dayjs(filter.to)]:null}
          onChange={v=>patch({from:v?.[0]?.startOf("day").valueOf(),to:v?.[1]?.endOf("day").valueOf()})}/>
        <Button onClick={()=>update(initial)}>重置</Button>
      </Space>
      {error&&<Alert type="error" message={error} action={<Button size="small" onClick={refresh}>重试</Button>}/>}
      <RawRecordTable<AdminLoginLog> rawEntity="admin-login-audit"
        rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setSelected(r)}]}
        rowKey="id" bordered size="middle" loading={loading} dataSource={rows} scroll={{x:1150}}
        pagination={{current:page,pageSize,total,showSizeChanger:true,pageSizeOptions:[10,20,50,100],showTotal:n=>"共 "+n+" 条",onChange:(next,size)=>update({page:size===pageSize?next:1,pageSize:size})}}
        columns={[
          {title:"登录时间",width:180,render:(_,r)=>formatTimestampFull(r.createdAt)},
          {title:"登录账号",dataIndex:"username",width:160,ellipsis:true,render:v=>v||"未填写"},
          {title:"结果",width:100,render:(_,r)=>resultTag(r)},
          {title:"原因",width:155,render:(_,r)=>reasons[r.reason]??"未知"},
          {title:"客户端 IP",dataIndex:"clientIp",width:170,render:v=><Typography.Text copyable>{v}</Typography.Text>},
          {title:"浏览器 / UA",dataIndex:"userAgent",ellipsis:true,render:v=>v||"未提供"},
          {title:"耗时",width:90,render:(_,r)=>r.durationMs+" ms"},
          {title:"操作",width:80,render:(_,r)=><Button type="link" icon={<EyeOutlined/>} onClick={()=>setSelected(r)} title="查看详情"/>},
        ]}/>
    </div>
    <Drawer title="登录日志详情" width={580} open={!!selected} onClose={()=>setSelected(null)}>
      {selected&&<Descriptions bordered size="small" column={1} items={[
        {key:"id",label:"记录 ID",children:<Typography.Text copyable>{selected.id}</Typography.Text>},
        {key:"time",label:"登录时间",children:formatTimestampFull(selected.createdAt)},
        {key:"username",label:"登录账号",children:selected.username||"未填写"},
        {key:"outcome",label:"结果",children:resultTag(selected)},
        {key:"reason",label:"原因",children:reasons[selected.reason]??"未知"},
        {key:"ip",label:"客户端 IP",children:<Typography.Text copyable>{selected.clientIp}</Typography.Text>},
        {key:"peer",label:"连接对端 IP",children:<Typography.Text copyable>{selected.peerIp}</Typography.Text>},
        {key:"ua",label:"User-Agent",children:<Typography.Paragraph copyable style={{wordBreak:"break-all",margin:0}}>{selected.userAgent||"未提供"}</Typography.Paragraph>},
        {key:"host",label:"请求主机",children:selected.host||"未提供"},
        {key:"protocol",label:"协议",children:selected.protocol},
        {key:"status",label:"HTTP 状态",children:selected.httpStatus},
        {key:"duration",label:"请求耗时",children:selected.durationMs+" ms"},
      ]}/>}
    </Drawer>
  </section>;
}
