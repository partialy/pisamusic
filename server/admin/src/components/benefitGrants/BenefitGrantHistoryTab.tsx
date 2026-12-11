import RawRecordTable from "../table/RawRecordTable";
import {useCallback,useEffect,useState} from "react";
import {Alert,Button,DatePicker,Input,Select,Space,Statistic} from "antd";
import {EyeOutlined,ReloadOutlined} from "@ant-design/icons";
import {useSearchParams} from "react-router-dom";
import {useAdminLayout} from "../../layouts/AdminLayoutContext";
import {useAdminWorkspaceStore} from "../../hooks/useAdminWorkspaceStore";
import {fetchGrantBatches,fetchGrantSummary} from "../../api/benefitGrants";
import type {GrantBatch,GrantFilter,GrantSummary} from "../../types/benefitGrants";
import BenefitStatusTag,{grantStatus,isActiveGrant} from "./BenefitStatusTag";
import {benefitLabel} from "./BenefitGrantPreview";
import BenefitGrantDetailDrawer from "./BenefitGrantDetailDrawer";
import {formatTimestamp} from "../../utils/date";
import dayjs from "dayjs";
const initial={filter:{} as GrantFilter,page:1};
export default function BenefitGrantHistoryTab(){
 const [params,setParams]=useSearchParams(),{registerPageActions}=useAdminLayout(),{snapshot,update}=useAdminWorkspaceStore("benefitGrants",initial),{filter,page}=snapshot;
 const [rows,setRows]=useState<GrantBatch[]>([]),[total,setTotal]=useState(0),[summary,setSummary]=useState<GrantSummary>(),[error,setError]=useState(""),[loading,setLoading]=useState(false),[revision,setRevision]=useState(0),[id,setId]=useState("");
 const refresh=useCallback(()=>setRevision(v=>v+1),[]);
 useEffect(()=>{registerPageActions({refresh});return()=>registerPageActions(null);},[registerPageActions,refresh]);
 useEffect(()=>{const batchId=params.get("batchId"),userId=params.get("userId");if(!batchId&&!userId)return;update({filter:userId?{userId}:{},page:1});if(batchId)setId(batchId);const next=new URLSearchParams(params);next.delete("batchId");next.delete("userId");setParams(next,{replace:true});},[params,setParams,update]);
 useEffect(()=>{let alive=true,timer:ReturnType<typeof setTimeout>;setLoading(true);const load=async()=>{if(document.hidden){timer=setTimeout(load,2000);return;}try{const [r,s]=await Promise.all([fetchGrantBatches({...filter,offset:(page-1)*20,limit:20}),fetchGrantSummary(filter)]);if(!alive)return;setRows(r.list);setTotal(r.total);setSummary(s);setError("");if(r.list.some(b=>isActiveGrant(b.status)))timer=setTimeout(load,2000);}catch(e){if(alive)setError(e instanceof Error?e.message:"加载失败");}finally{if(alive)setLoading(false);}};void load();return()=>{alive=false;clearTimeout(timer);};},[filter,page,revision]);
 const patch=(f:GrantFilter)=>update({filter:{...filter,...f},page:1});
 return <section className="pisa-panel"><div className="pisa-panel-head"><div><h2 className="pisa-panel-title">权益发放记录</h2><p className="pisa-page-desc">批次、进度及用户权益审计</p></div><Button icon={<ReloadOutlined/>} onClick={refresh}>刷新</Button></div><div className="pisa-panel-body space-y-3">
 <div className="grid grid-cols-2 lg:grid-cols-4 gap-4"><Statistic title="批次" value={summary?.batchCount??"—"}/><Statistic title="成功人数次" value={summary?.successCount??"—"}/><Statistic title="失败人数次" value={summary?.failedCount??"—"}/><Statistic title="累计永久次数" value={summary?.extraDownloadTotal??"—"}/></div>
 <Space wrap><Input.Search key={filter.batchId??""} defaultValue={filter.batchId} placeholder="批次 ID" allowClear onSearch={batchId=>patch({batchId})}/><Input.Search key={filter.userId??""} defaultValue={filter.userId} placeholder="用户 ID" allowClear onSearch={userId=>patch({userId})}/><Input.Search key={filter.remark??""} defaultValue={filter.remark} placeholder="发放原因" allowClear onSearch={remark=>patch({remark})}/><Input.Search key={filter.operator??""} defaultValue={filter.operator} placeholder="操作人" allowClear onSearch={operator=>patch({operator})}/><Select value={filter.status} allowClear placeholder="状态" style={{width:140}} onChange={status=>patch({status})} options={Object.entries(grantStatus).map(([value,s])=>({value,label:s.label}))}/><Select value={filter.type} allowClear placeholder="权益类型" style={{width:140}} onChange={type=>patch({type})} options={[{value:"vip",label:"VIP"},{value:"extra_downloads",label:"永久次数"}]}/><DatePicker.RangePicker value={filter.startAt&&filter.endAt?[dayjs(filter.startAt),dayjs(filter.endAt)]:null} onChange={v=>patch({startAt:v?.[0]?.startOf("day").valueOf(),endAt:v?.[1]?.endOf("day").valueOf()})}/><Button onClick={()=>update(initial)}>重置</Button></Space>
 {error&&<Alert type="error" message={error}/>}
 <RawRecordTable<GrantBatch> rawEntity="benefit-batch" rawActions={r=>[{key:"detail",label:"查看详情",run:()=>setId(r.id)}]} rowKey="id" size="middle" bordered loading={loading} dataSource={rows} scroll={{x:1000}} pagination={{current:page,pageSize:20,total,showSizeChanger:false,onChange:p=>update({page:p})}} columns={[{title:"批次 / 原因",render:(_,b)=><>{b.remark}<div className="pisa-text-tertiary">{b.id}</div></>},{title:"权益",render:(_,b)=>b.benefits.map(benefitLabel).join("；")},{title:"操作人",dataIndex:"operator"},{title:"状态",render:(_,b)=><BenefitStatusTag status={b.status}/>},{title:"进度",render:(_,b)=>b.successCount+" 成功 / "+b.failedCount+" 失败 / "+b.totalCount+" 人"},{title:"创建时间",render:(_,b)=>formatTimestamp(b.createdAt)},{title:"操作",render:(_,b)=><Button type="link" size="small" title="详情" icon={<EyeOutlined/>} onClick={()=>setId(b.id)}/>}]}/>
 </div><BenefitGrantDetailDrawer id={id} onClose={()=>setId("")} onChanged={refresh}/></section>;
}
