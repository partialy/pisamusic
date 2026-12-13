import { useCallback,useEffect,useRef,useState } from "react";
import { Alert,Button,Descriptions,Drawer,Space,Table,Tag,Typography,message } from "antd";
import { DownloadOutlined,ReloadOutlined,SafetyCertificateOutlined } from "@ant-design/icons";
import { fetchSchemaHistory,fetchSchemaHistoryDetail,fetchSchemaReport,fetchSchemaStatus,fetchSchemaVerification,fetchLatestSchemaVerification,startSchemaVerification,type SchemaHistoryRow,type SchemaStatus,type VerificationTask } from "../../api/databaseSchema";
const date=(n:number|null|undefined)=>n?new Date(n).toLocaleString("zh-CN"):"—";
const labels:Record<string,string>={applied:"已完成",applying:"升级中",failed:"失败",running:"校验中",completed:"校验完成",ready:"已完成",incomplete:"未完成"};
const label=(s:string|null|undefined)=>s?labels[s]??"未知状态":"—";
const color=(s:string)=>s==="applied"?"success":s==="failed"?"error":"processing";
export default function DatabaseSchemaPanel(){
  const [messageApi,context]=message.useMessage();
  const [status,setStatus]=useState<SchemaStatus>();
  const [rows,setRows]=useState<SchemaHistoryRow[]>([]);
  const [total,setTotal]=useState(0);
  const [page,setPage]=useState(1),[size,setSize]=useState(20);
  const [loading,setLoading]=useState(false),[error,setError]=useState<string>();
  const [task,setTask]=useState<VerificationTask>(),[starting,setStarting]=useState(false),[pollError,setPollError]=useState<string>();
  const [detail,setDetail]=useState<SchemaHistoryRow>(),[reportOpen,setReportOpen]=useState(false);
  const generation=useRef(0),detailGeneration=useRef(0);
  const refresh=useCallback(async()=>{
    const g=++generation.current;setLoading(true);setError(undefined);
    try{const [s,h]=await Promise.all([fetchSchemaStatus(),fetchSchemaHistory((page-1)*size,size)]);
      if(g===generation.current){setStatus(s);setRows(h.list);setTotal(h.total);}
    }catch(e){if(g===generation.current)setError(e instanceof Error?e.message:"加载数据库状态失败");}
    finally{if(g===generation.current)setLoading(false);}
  },[page,size]);
  useEffect(()=>{void refresh();return()=>{generation.current++;detailGeneration.current++;};},[refresh]);
  useEffect(()=>{let disposed=false;void fetchLatestSchemaVerification().then(({task:latest})=>{if(!disposed&&latest)setTask(current=>current??latest);}).catch(()=>{});return()=>{disposed=true;};},[]);
  useEffect(()=>{
    if(!task||task.status!=="running"||pollError)return;
    let closed=false;let pending=false;
    const timer=window.setInterval(()=>{
      if(pending)return;pending=true;
      void fetchSchemaVerification(task.id).then(next=>{if(!closed)setTask(next);}).catch(e=>{if(!closed)setPollError(e instanceof Error?e.message:"校验进度查询失败");}).finally(()=>{pending=false;});
    },1000);
    return()=>{closed=true;window.clearInterval(timer);};
  },[task?.id,task?.status,pollError]);
  const verify=async()=>{
    setStarting(true);setPollError(undefined);
    try{setTask(await startSchemaVerification());setReportOpen(true);}
    catch(e){messageApi.error(e instanceof Error?e.message:"无法发起校验");}
    finally{setStarting(false);}
  };
  const openDetail=async(version:number)=>{
    const g=++detailGeneration.current;
    try{const next=await fetchSchemaHistoryDetail(version);if(g===detailGeneration.current)setDetail(next);}
    catch(e){if(g===detailGeneration.current)messageApi.error(e instanceof Error?e.message:"加载迁移详情失败");}
  };
  const exportReport=async()=>{
    if(!task?.report)return;
    try{
      const report=await fetchSchemaReport(task.id);
      const url=URL.createObjectURL(new Blob([JSON.stringify(report,null,2)],{type:"application/json"}));
      const a=document.createElement("a");a.href=url;a.download="schema-report-"+task.id+".json";a.click();window.setTimeout(()=>URL.revokeObjectURL(url),1000);
    }catch(e){messageApi.error(e instanceof Error?e.message:"导出失败");}
  };
  const report=task?.report;
  return <div className="space-y-4">{context}
    {error&&<Alert type="error" showIcon message={error} action={<Button onClick={()=>void refresh()}>重试</Button>}/>}
    <section className="pisa-panel">
      <div className="pisa-panel-head"><h2 className="pisa-panel-title">数据库版本与启动准入</h2><Space wrap>
        <Button icon={<ReloadOutlined/>} loading={loading} onClick={()=>void refresh()}>刷新</Button>
        <Button type="primary" icon={<SafetyCertificateOutlined/>} loading={starting||task?.status==="running"} onClick={()=>void verify()}>完整结构校验</Button>
        {task&&<Button onClick={()=>setReportOpen(true)}>查看校验报告</Button>}
      </Space></div>
      <div className="pisa-panel-body space-y-3">
        {status&&<Descriptions size="small" column={{xs:1,sm:2,lg:3}}>
          <Descriptions.Item label="当前数据库">{status.dialect.toUpperCase()}</Descriptions.Item>
          <Descriptions.Item label="代码版本">V{status.codeVersion}</Descriptions.Item>
          <Descriptions.Item label="数据库版本">{status.databaseVersion===null?"未初始化":"V"+status.databaseVersion}</Descriptions.Item>
          <Descriptions.Item label="迁移引擎">V{status.engineVersion}</Descriptions.Item>
          <Descriptions.Item label="账本状态">{label(status.ledgerStatus)}</Descriptions.Item>
          <Descriptions.Item label="可信基线"><Tag color={status.trusted?"success":"warning"}>{status.trusted?"有效":"未建立或失效"}</Tag></Descriptions.Item>
          <Descriptions.Item label="配置模式">{status.configuredMode}</Descriptions.Item>
          <Descriptions.Item label="实际启动模式">{status.lastAdmission?.mode??"—"}</Descriptions.Item>
          <Descriptions.Item label="启动准入耗时">{status.lastAdmission?status.lastAdmission.durationMs+" ms":"—"}</Descriptions.Item>
          <Descriptions.Item label="复制状态">{label(status.transferStatus)}</Descriptions.Item>
          <Descriptions.Item label="待升级版本">{status.pendingVersions.length} 项</Descriptions.Item>
          <Descriptions.Item label="最近可信校验">{date(status.verifiedAt)}</Descriptions.Item>
        </Descriptions>}
        {task?.report&&!task.report.passed&&<Alert type="error" showIcon message="最近结构检查发现异常" description="启动可信基线仅表示此前验证通过，不代表当前结构正常。请先处理差异，再使用 FULL 模式启动。" action={<Button onClick={()=>setReportOpen(true)}>查看差异</Button>}/>}
        {status?.pendingVersions.length?<Alert type="warning" showIcon message={status.pendingVersions.map(v=>"V"+v.version+" "+v.name).join("、")}/>:null}
        <Typography.Text type="secondary">完整结构校验只读取数据库元数据，不修改业务数据或迁移账本。迁移期间禁止并发校验。</Typography.Text>
      </div>
    </section>
    <section className="pisa-panel">
      <div className="pisa-panel-head"><h2 className="pisa-panel-title">版本迁移记录</h2></div>
      <div className="pisa-panel-body">
        <Table size="small" bordered rowKey="version" dataSource={rows} loading={loading} scroll={{x:700}} pagination={{current:page,pageSize:size,total,showSizeChanger:true,onChange:(p,s)=>{setPage(s===size?p:1);setSize(s);}}}
          columns={[
            {title:"版本",dataIndex:"version",render:v=>"V"+v},{title:"升级内容",dataIndex:"name"},
            {title:"状态",dataIndex:"status",render:s=><Tag color={color(s)}>{label(s)}</Tag>},
            {title:"完成时间",dataIndex:"completedAt",render:date},
            {title:"耗时",dataIndex:"durationMs",render:v=>v==null?"—":v+" ms"},
            {title:"操作",render:(_,row)=><Button type="link" onClick={()=>void openDetail(row.version)}>详情</Button>}
          ]}/>
      </div>
    </section>
    <Drawer title={detail?"V"+detail.version+" 迁移详情":"迁移详情"} open={!!detail} onClose={()=>{detailGeneration.current++;setDetail(undefined);}} width={520}>
      {detail&&<Descriptions size="small" column={1}>
        <Descriptions.Item label="升级内容">{detail.name}</Descriptions.Item>
        <Descriptions.Item label="状态">{label(detail.status)}</Descriptions.Item>
        <Descriptions.Item label="开始时间">{date(detail.startedAt)}</Descriptions.Item>
        <Descriptions.Item label="完成时间">{date(detail.completedAt)}</Descriptions.Item>
        <Descriptions.Item label="耗时">{detail.durationMs==null?"—":detail.durationMs+" ms"}</Descriptions.Item>
        <Descriptions.Item label="可信校验时间">{date(detail.verifiedAt)}</Descriptions.Item>
        <Descriptions.Item label="结构指纹"><Typography.Text copyable className="break-all">{detail.fingerprint}</Typography.Text></Descriptions.Item>
        <Descriptions.Item label="错误编码">{detail.errorCode??"—"}</Descriptions.Item>
      </Descriptions>}
    </Drawer>
    <Drawer title="完整结构校验报告" open={reportOpen} onClose={()=>setReportOpen(false)} width={720} extra={<Button disabled={!report} icon={<DownloadOutlined/>} onClick={()=>void exportReport()}>导出报告</Button>}>
      {pollError&&<Alert type="error" message={pollError} action={<Button onClick={()=>setPollError(undefined)}>重试</Button>}/>}
      {task?.status==="running"&&<Alert type="info" showIcon message="正在检查数据库结构"/>}
      {task?.status==="failed"&&<Alert type="error" showIcon message={task.error??"校验失败"}/>}
      {report&&<Space direction="vertical" className="w-full">
        <Alert type={report.passed?"success":"error"} showIcon message={report.passed?"结构检查通过":"发现结构差异"} description={"检查 "+report.checkedTables+" 张表，耗时 "+report.durationMs+" ms"}/>
        <Table size="small" bordered rowKey={(_,i)=>String(i)} dataSource={report.issues} pagination={{pageSize:10}} scroll={{x:480}} columns={[
          {title:"级别",dataIndex:"severity",render:s=><Tag color={s==="error"?"error":"warning"}>{s==="error"?"错误":"警告"}</Tag>},
          {title:"数据表",dataIndex:"table"},{title:"对象",dataIndex:"object"},{title:"差异",dataIndex:"detail"}
        ]}/>
      </Space>}
    </Drawer>
  </div>;
}
