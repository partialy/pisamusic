import RawRecordTable from "../table/RawRecordTable";
import { useEffect, useState, useRef } from "react";
import { Alert, Button, DatePicker, Descriptions, Drawer, Input, Select, Space, Statistic, Table, Tag, Tooltip, message } from "antd";
import { EyeOutlined, DownloadOutlined, ReloadOutlined } from "@ant-design/icons";
import type { ColumnsType } from "antd/es/table";
import dayjs from "dayjs";
import { useNavigate, useSearchParams } from "react-router-dom";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../../hooks/useAdminWorkspaceStore";
import { fetchExtraLedger, fetchExtraLedgerSummary, fetchExtraLedgerDetail, fetchExtraLedgerReconcile, exportExtraLedger, type LedgerFilter, type LedgerItem, type LedgerDetail, type ReconcileItem } from "../../api/extraQuotaLedger";
const labels:Record<string,string>={register_gift:"注册赠送",redeem_code:"兑换码",daily_checkin:"每日签到",credential_contribution:"萤火计划奖励",admin_adjust:"管理员调整",download_charge:"下载扣减",subject_closed:"主体注销",correction:"冲正",benefit_grant:"权益发放"};
const date=(v:number)=>new Date(v).toLocaleString("zh-CN",{timeZone:"Asia/Shanghai"});
const PAGE=20;
const initial={filter:{} as LedgerFilter,page:1,reconcilePage:1};
export default function ExtraQuotaLedgerTab(){
  const [params,setParams]=useSearchParams();
  const navigate=useNavigate();
  const {registerPageActions}=useAdminLayout();
  const {snapshot,update}=useAdminWorkspaceStore("extraQuotaLedger",initial);
  const {filter,page,reconcilePage}=snapshot;
  const [revision,setRevision]=useState(0);
  const [loading,setLoading]=useState(false);
  const [error,setError]=useState("");
  const [data,setData]=useState<Awaited<ReturnType<typeof fetchExtraLedger>>>();
  const [summary,setSummary]=useState<Awaited<ReturnType<typeof fetchExtraLedgerSummary>>>();
  const [reconcile,setReconcile]=useState<Awaited<ReturnType<typeof fetchExtraLedgerReconcile>>>();
  const [showReconcile,setShowReconcile]=useState(false);
  const [reconcileError,setReconcileError]=useState("");
  const [reconcileLoading,setReconcileLoading]=useState(false);
  const [detail,setDetail]=useState<LedgerDetail>();
  const [detailId,setDetailId]=useState("");
  const [detailError,setDetailError]=useState("");
  const [exporting,setExporting]=useState(false);
  const linkedLedgerId=params.get("ledgerId")||"";
  useEffect(()=>{if(linkedLedgerId){setDetailId(linkedLedgerId);const next=new URLSearchParams(params);next.delete("ledgerId");setParams(next,{replace:true});}},[linkedLedgerId,params,setParams]);
  const linkedKey=params.get("subjectKey")||"";
  const linkedType=params.get("subjectType")||"user";
  const lastLink=useRef("");
  useEffect(()=>{
    if(linkedKey && lastLink.current!==linkedType+":"+linkedKey){
      lastLink.current=linkedType+":"+linkedKey;
      update({filter:{subjectType:linkedType,subjectKey:linkedKey},page:1,reconcilePage:1});
      const next=new URLSearchParams(params);next.delete("subjectKey");next.delete("subjectType");setParams(next,{replace:true});
    }
    if(!linkedKey)lastLink.current="";
  },[linkedKey,linkedType,params,setParams,update]);
  useEffect(()=>{registerPageActions({refresh:()=>setRevision(v=>v+1)});return ()=>registerPageActions(null);},[registerPageActions]);
  const patch=(p:LedgerFilter)=>update({filter:{...filter,...p},page:1,reconcilePage:1});
  useEffect(()=>{
    let active=true;setLoading(true);setError("");setData(undefined);setSummary(undefined);
    Promise.all([fetchExtraLedger({...filter,offset:(page-1)*PAGE,limit:PAGE}),fetchExtraLedgerSummary(filter)])
      .then(([d,s])=>{if(active){setData(d);setSummary(s);}})
      .catch(e=>{if(active)setError(e instanceof Error?e.message:"加载失败");})
      .finally(()=>{if(active)setLoading(false);});
    return ()=>{active=false;};
  },[filter,page,revision]);
  useEffect(()=>{
    if(!showReconcile)return;
    let active=true;setReconcileLoading(true);setReconcileError("");setReconcile(undefined);
    fetchExtraLedgerReconcile({subjectKey:filter.subjectKey,subjectType:filter.subjectType,offset:(reconcilePage-1)*PAGE,limit:PAGE})
      .then(d=>{if(active)setReconcile(d);}).catch(e=>{if(active)setReconcileError(e instanceof Error?e.message:"对账失败");})
      .finally(()=>{if(active)setReconcileLoading(false);});
    return ()=>{active=false;};
  },[showReconcile,filter.subjectKey,filter.subjectType,reconcilePage,revision]);
  useEffect(()=>{
    if(!detailId)return;
    let active=true;setDetail(undefined);setDetailError("");
    fetchExtraLedgerDetail(detailId).then(d=>{if(active)setDetail(d);}).catch(e=>{if(active)setDetailError(e instanceof Error?e.message:"读取详情失败");});
    return ()=>{active=false;};
  },[detailId,revision]);
  const doExport=async()=>{
    setExporting(true);
    try{
      const r=await exportExtraLedger(filter);
      const url=URL.createObjectURL(new Blob([r.csv],{type:"text/csv;charset=utf-8"}));
      const a=document.createElement("a");a.href=url;a.download=r.filename;a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);
      message.success("已导出 "+r.total+" 条流水");
    }catch(e){message.error(e instanceof Error?e.message:"导出失败");}finally{setExporting(false);}
  };
  const cols:ColumnsType<LedgerItem>=[
    {title:"时间（北京时间）",width:180,render:(_,r)=>date(r.createdAt)},
    {title:"主体",width:225,render:(_,r)=><div><Tag>{r.subjectType==="user"?"账号":"设备"}</Tag><span>{r.displayName}</span><div className="text-xs break-all pisa-text-secondary">{r.subjectKey}</div></div>},
    {title:"来源",width:150,render:(_,r)=><Space wrap><Tag>{labels[r.sourceType]??"其他来源"}</Tag>{r.legacy&&<Tag>历史</Tag>}</Space>},
    {title:"变动",align:"right",width:100,render:(_,r)=><Tag color={r.delta>0?"green":"red"}>{r.delta>0?"+":""}{r.delta}</Tag>},
    {title:"变动前",dataIndex:"balanceBefore",align:"right",width:100},
    {title:"变动后",dataIndex:"balanceAfter",align:"right",width:100},
    {title:"序号",width:85,render:(_,r)=>r.sequence??"—"},
    {title:"操作",width:70,fixed:"right",render:(_,r)=><Tooltip title="查看流水详情"><Button type="link" size="small" icon={<EyeOutlined/>} onClick={()=>setDetailId(r.id)} aria-label="查看流水详情"/></Tooltip>},
  ];
  const rc:ColumnsType<ReconcileItem>=[
    {title:"主体",dataIndex:"subjectKey",render:(_,r)=><span>{r.subjectType==="user"?"账号":"设备"} · {r.subjectKey}</span>},
    {title:"账本净额",dataIndex:"ledgerNet"},{title:"当前余额",dataIndex:"balance"},
    {title:"差额",dataIndex:"difference",render:v=><Tag color="orange">{v}</Tag>},
    {title:"流水条数",dataIndex:"logCount"},
  ];
  return <div className="space-y-4">
    <section className="pisa-panel"><div className="pisa-panel-head"><div><h2 className="pisa-panel-title">永久次数流水</h2><p className="pisa-page-desc">永久额度的获得与支出，历史流水只读，不可编辑或删除。</p></div>
      <Space wrap><Button icon={<ReloadOutlined/>} onClick={()=>setRevision(v=>v+1)}>刷新</Button><Button icon={<DownloadOutlined/>} loading={exporting} onClick={()=>void doExport()}>导出 CSV</Button><Button onClick={()=>setShowReconcile(true)}>余额对账</Button></Space></div>
      <div className="pisa-panel-body space-y-3">
        <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
          <Statistic title="筛选收入" value={summary?.income??"—"}/><Statistic title="筛选支出" value={summary?.expense??"—"}/>
          <Statistic title="主体当前余额合计" value={summary?.currentBalance??"—"}/><Statistic title="流水条数" value={summary?.count??"—"}/>
        </div>
        <Space wrap>
          <Input.Search allowClear placeholder="用户昵称 / ID / 批次" defaultValue={filter.keyword} key={filter.subjectKey||"all"} onSearch={keyword=>patch({keyword})}/>
          <Input allowClear placeholder="精确主体 ID" value={filter.subjectKey??""} onChange={e=>patch({subjectKey:e.target.value||undefined})}/>
          <Select allowClear placeholder="全部主体" value={filter.subjectType} onChange={subjectType=>patch({subjectType})} style={{width:120}} options={[{value:"user",label:"账号"},{value:"device",label:"设备"}]}/>
          <Select allowClear placeholder="全部来源" value={filter.sourceType} onChange={sourceType=>patch({sourceType})} style={{width:155}} options={Object.entries(labels).map(([value,label])=>({value,label}))}/>
          <Select allowClear placeholder="收入 / 支出" value={filter.direction} onChange={direction=>patch({direction})} style={{width:135}} options={[{value:"income",label:"收入"},{value:"expense",label:"支出"}]}/>
          <DatePicker.RangePicker value={filter.startDay&&filter.endDay?[dayjs(filter.startDay),dayjs(filter.endDay)]:null} onChange={(_,v)=>patch({startDay:v[0]||undefined,endDay:v[1]||undefined})}/>
          <Button onClick={()=>update({filter:{},page:1,reconcilePage:1})}>重置</Button>
        </Space>
        {summary?.bySource.length ? <Space wrap>{summary.bySource.map(r=><Tag key={r.sourceType}>{labels[r.sourceType]??"其他来源"}：+{r.income} / -{r.expense}</Tag>)}</Space>:null}
        {error&&<Alert type="error" showIcon message={error}/>}
        <RawRecordTable<LedgerItem> rawEntity="extra-quota-log" rawActions={r=>[{key:"detail",label:"查看流水详情",run:()=>setDetailId(r.id)}]} size="middle" bordered rowKey="id" columns={cols} dataSource={data?.list??[]} loading={loading} scroll={{x:1010}} pagination={{current:page,pageSize:PAGE,total:data?.total??0,showSizeChanger:false,onChange:p=>update({page:p})}}/>
      </div></section>
    <Drawer title="永久次数流水详情" open={!!detailId} onClose={()=>setDetailId("")} width="min(100vw, 640px)">
      {detailError?<Alert type="error" message={detailError}/>:!detail?<p>加载中…</p>:<Descriptions bordered column={1} size="small" items={[
        {key:"id",label:"流水 ID",children:detail.id},{key:"subject",label:"主体",children:detail.displayName+" / "+detail.subjectKey},
        {key:"delta",label:"变动",children:detail.delta},{key:"before",label:"变动前",children:detail.balanceBefore},{key:"after",label:"变动后",children:detail.balanceAfter},
        {key:"source",label:"来源",children:labels[detail.sourceType]??"其他来源"},{key:"ref",label:"关联业务 ID",children:detail.refId||"—"},
        {key:"batch",label:"批次",children:detail.sourceType==="benefit_grant"&&detail.batchId?<Button type="link" onClick={()=>navigate("/users?tab=benefitGrants&batchId="+encodeURIComponent(detail.batchId!))}>{detail.batchId}</Button>:detail.batchId||"—"},{key:"actor",label:"操作者",children:detail.actor||(detail.legacy?"历史未记录":"系统")},
        {key:"seq",label:"主体内序号",children:detail.sequence??"历史未记录"},{key:"date",label:"发生时间",children:date(detail.createdAt)},
        {key:"remark",label:"备注",children:detail.remark||"—"},{key:"download",label:"下载批次",children:detail.download?"歌曲 "+detail.download.item_count+" 首，常规扣减 "+detail.download.regular_charged_count+"，永久扣减 "+detail.download.extra_charged_count:"—"},
      ]}/>}
    </Drawer>
    <Drawer title="永久次数余额对账" open={showReconcile} onClose={()=>setShowReconcile(false)} width="min(100vw, 920px)">
      <Alert type="info" showIcon message="仅显示当前余额与历史流水净额不一致的主体" description="对账使用完整历史，仅按精确主体类型与 ID 筛选，不自动补发、不修改余额。历史缺口需人工核验。" className="mb-3"/>
      {reconcileError&&<Alert type="error" message={reconcileError}/>}
      <Table<ReconcileItem> size="small" bordered rowKey={r=>r.subjectType+":"+r.subjectKey} columns={rc} dataSource={reconcile?.list??[]} loading={reconcileLoading} pagination={{current:reconcilePage,pageSize:PAGE,total:reconcile?.total??0,showSizeChanger:false,onChange:p=>update({reconcilePage:p})}}/>
    </Drawer>
  </div>;
}
