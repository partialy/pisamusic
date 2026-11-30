import { useCallback, useEffect, useState } from "react";
import { Button, Card, Descriptions, Form, Input, InputNumber, Modal, Select, Space, Switch, Table, Tag, Typography, message } from "antd";
import { createTask, controlTask, getTaskDetail, getTaskRuns, getTasks, type TaskRow, type TaskRun, type ProbeSession } from "../api/scheduledTasks";
import { getCredentials, type CredentialRow } from "../api/musicCredentials";

const sources = ["kg","wy","kw","qq","soda","migu","qianqian","fivesing","bilibili","apple","jamendo","joox","cloud"];
const labels: Record<string,string> = { waiting:"等待中", running:"执行中", paused:"已暂停", completed:"已结束", failed:"异常结束", stopped:"已停止", success:"成功", failure:"失败", interrupted:"中断", unavailable:"链接不可用", probe_error:"连续探测异常", manual_stop:"手动停止" };
const date = (value: number | null) => value == null ? "—" : new Date(Number(value)).toLocaleString();
const duration = (ms: number) => Math.floor(ms / 1000) + " 秒";
const typeName = (v: string) => v === "COOKIE_REFRESH" ? "Cookie 刷新" : "链接健康检测";

export default function ScheduledTasksPage() {
  const [rows,setRows] = useState<TaskRow[]>([]), [total,setTotal] = useState(0), [page,setPage] = useState(1), [loading,setLoading] = useState(false);
  const [open,setOpen] = useState(false), [saving,setSaving] = useState(false), [form] = Form.useForm();
  const type = Form.useWatch("type", form), mode = Form.useWatch("mode",form), schedule = Form.useWatch("scheduleType",form), source = Form.useWatch("source",form);
  const [accounts,setAccounts] = useState<CredentialRow[]>([]);
  const [detail,setDetail] = useState<{task:TaskRow;session:ProbeSession|null} | null>(null), [runs,setRuns] = useState<TaskRun[]>([]), [runTotal,setRunTotal] = useState(0), [runPage,setRunPage] = useState(1);
  const load = useCallback(async () => { setLoading(true); try { const data = await getTasks(page,20); setRows(data.list); setTotal(data.total); } catch(e) { message.error((e as Error).message); } finally { setLoading(false); } },[page]);
  useEffect(() => { void load(); },[load]);
  useEffect(() => {
    if (!open) return;
    Promise.all([getCredentials("kg",0,100),getCredentials("wy",0,100),getCredentials("qq",0,100)]).then(data=>setAccounts(data.flatMap(d=>d.list))).catch(()=>message.error("账号加载失败"));
  },[open]);
  const show = async (id: string, p = 1) => { try { const [d,r]=await Promise.all([getTaskDetail(id),getTaskRuns(id,p,20)]); setDetail(d);setRuns(r.list);setRunTotal(r.total);setRunPage(p); } catch(e){message.error((e as Error).message);} };
  const submit = async () => {
    const values = await form.validateFields(); setSaving(true);
    try {
      await createTask({ ...values, intervalMs: Number(values.interval) * (values.type === "COOKIE_REFRESH" ? 3600000 : 1000), minIntervalMs: Number(values.minInterval)*3600000, maxIntervalMs: Number(values.maxInterval)*3600000, url: values.mode === "url" ? values.url : undefined, credentialId: values.type === "COOKIE_REFRESH" || values.mode === "song" ? values.credentialId : undefined });
      message.success("任务已创建");setOpen(false);form.resetFields();void load();
    } catch(e){message.error((e as Error).message);} finally{setSaving(false);}
  };
  const action=async(row:TaskRow,command:string)=>{try{await controlTask(row,command);message.success("操作成功");void load();}catch(e){message.error((e as Error).message);}};
  const session=detail?.session, start=session?.fetched_at ?? session?.first_checked_at;
  return <Space direction="vertical" size="middle" style={{width:"100%"}}>
    <Card title="服务端定时任务" extra={<Space><Button onClick={()=>void load()}>刷新</Button><Button type="primary" onClick={()=>{form.resetFields();setOpen(true);}}>创建任务</Button></Space>}>
      <Typography.Paragraph type="secondary">任务由 Server 执行，重启后恢复。健康检测持续探测首次获取的同一链接。</Typography.Paragraph>
      <Table rowKey="id" dataSource={rows} loading={loading} pagination={{current:page,pageSize:20,total,onChange:setPage}} scroll={{x:850}} columns={[
        {title:"名称",dataIndex:"name"},{title:"类型",dataIndex:"type",render:typeName},{title:"状态",dataIndex:"status",render:(v:string)=><Tag>{labels[v]??v}</Tag>},
        {title:"下次执行",dataIndex:"next_run_at",render:date},{title:"上次执行",dataIndex:"last_run_at",render:date},
        {title:"操作",render:(_:unknown,r:TaskRow)=><Space wrap><Button size="small" onClick={()=>void show(r.id)}>详情</Button>{!["completed","failed","stopped"].includes(r.status)&&<><Button size="small" disabled={r.status==="running"||r.status==="paused"} onClick={()=>void action(r,"run")}>立即执行</Button><Button size="small" onClick={()=>void action(r,r.status==="paused"?"resume":"pause")}>{r.status==="paused"?"恢复":"暂停"}</Button><Button danger size="small" onClick={()=>Modal.confirm({title:"停止任务？",content:"停止后无法恢复该任务。",onOk:()=>action(r,"stop")})}>停止</Button></>}</Space>}
      ]}/>
    </Card>
    <Modal title="创建定时任务" open={open} onCancel={()=>setOpen(false)} onOk={()=>void submit().catch(()=>{})} confirmLoading={saving} destroyOnClose>
      <Form form={form} layout="vertical" initialValues={{type:"COOKIE_REFRESH",scheduleType:"fixed",interval:24,minInterval:12,maxInterval:24,enabled:true,mode:"url",source:"kg",variant:"quality"}} preserve={false}>
        <Form.Item name="name" label="任务名称" rules={[{required:true}]}><Input maxLength={128}/></Form.Item>
        <Form.Item name="type" label="任务类型"><Select options={[{value:"COOKIE_REFRESH",label:"Cookie 刷新"},{value:"LINK_HEALTH_CHECK",label:"链接健康检测"}]} onChange={v=>{form.setFieldsValue({interval:v==="COOKIE_REFRESH"?24:60,credentialId:undefined});}}/></Form.Item>
        {type==="COOKIE_REFRESH"?<>
          <Form.Item name="credentialId" label="账号" rules={[{required:true}]}><Select showSearch optionFilterProp="label" options={accounts.map(a=>({value:a.id,label:a.source.toUpperCase()+" · "+a.name}))}/></Form.Item>
          <Form.Item name="scheduleType" label="周期类型"><Select options={[{value:"fixed",label:"固定周期"},{value:"random",label:"随机周期"}]}/></Form.Item>
          {schedule==="random"?<><Form.Item name="minInterval" label="最小间隔（小时）" rules={[{required:true}]}><InputNumber min={1} max={720}/></Form.Item><Form.Item name="maxInterval" label="最大间隔（小时）" rules={[{required:true}]}><InputNumber min={1} max={720}/></Form.Item></>:<Form.Item name="interval" label="执行间隔（小时）" rules={[{required:true}]}><InputNumber min={1} max={720}/></Form.Item>}
        </>:<>
          <Form.Item name="source" label="音源"><Select options={sources.map(v=>({value:v,label:v.toUpperCase()}))} onChange={v=>form.setFieldsValue({credentialId:undefined,variant:v==="wy"?"level":"quality"})}/></Form.Item>
          <Form.Item name="mode" label="链接来源"><Select options={[{value:"url",label:"手动输入媒体 URL"},{value:"song",label:"歌曲回源取链（仅一次）"}]}/></Form.Item>
          {mode==="url"?<Form.Item name="url" label="媒体链接" rules={[{required:true}]}><Input.TextArea rows={3}/></Form.Item>:<>
            <Form.Item name="songId" label="歌曲 ID / Hash" rules={[{required:true}]}><Input/></Form.Item>
            <Form.Item name="variant" label="音质参数"><Select options={(source==="wy"?["level","br"]:["quality"]).map(v=>({value:v,label:v}))}/></Form.Item>
            <Form.Item name="quality" label="音质值"><Input placeholder="例如 flac、lossless 或 320000"/></Form.Item>
            {["kg","wy","qq"].includes(source)&&<Form.Item name="credentialId" label="指定账号（可选）"><Select allowClear options={accounts.filter(a=>a.source===source&&a.enabled).map(a=>({value:a.id,label:a.name}))}/></Form.Item>}
          </>}
          <Form.Item name="interval" label="检测间隔（秒）" rules={[{required:true}]}><InputNumber min={5} max={86400}/></Form.Item>
        </>}
        <Form.Item name="enabled" label="启用" valuePropName="checked"><Switch/></Form.Item>
      </Form>
    </Modal>
    <Modal width={900} title={detail?.task.name ?? "任务详情"} open={!!detail} onCancel={()=>setDetail(null)} footer={<Button onClick={()=>detail&&void show(detail.task.id,runPage)}>刷新详情</Button>}>
      {session&&<Descriptions bordered size="small" column={2} items={[
        {key:"start",label:session.fetched_at?"首次取链":"首次检测",children:date(start??null)},
        {key:"ok",label:"最后成功",children:date(session.last_success_at)},
        {key:"bad",label:"当前失败区间起点",children:date(session.first_failed_at)},
        {key:"end",label:"结束时间",children:date(session.completed_at)},
        {key:"duration",label:"已观测有效时长下限",children:start!=null&&session.last_success_at!=null?duration(Math.max(0,Number(session.last_success_at)-Number(start))):"尚无成功记录"},
        {key:"reason",label:"结束原因",children:session.end_reason?labels[session.end_reason]??session.end_reason:"—"},
        {key:"counts",label:"成功 / 失败",children:session.success_count+" / "+session.failure_count},
        {key:"gaps",label:"探测中断次数",children:JSON.parse(session.gaps_json).length},
      ]}/>}
      <Table rowKey="id" size="small" dataSource={runs} pagination={{current:runPage,pageSize:20,total:runTotal,onChange:p=>detail&&void show(detail.task.id,p)}} columns={[{title:"执行时间",dataIndex:"started_at",render:date},{title:"结果",dataIndex:"outcome",render:(v:string)=>labels[v]??v},{title:"结束时间",dataIndex:"finished_at",render:date},{title:"详情",dataIndex:"detail_json",render:(v:string|null)=>v??"—"}]}/>
    </Modal>
  </Space>;
}
