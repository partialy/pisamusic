import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Card, Col, Input, InputNumber, Modal, Row, Space, Statistic, Table, Tag, Typography, message } from "antd";
import { getGrowthSettings, saveGrowthSettings, getGrowthOverview, getGrowthAudit, type GrowthLevel, type GrowthSettings, type GrowthOverview, type GrowthAudit } from "../../api/musicCredentials";
import PoolGrowthLogs from "./PoolGrowthLogs";

const defaults=():GrowthLevel[]=>[0,100,500,1500,5000,10000,25000,50000,100000,200000].map((requiredGrowth,i)=>({level:i+1,name:"萤火",requiredGrowth}));
const number=(v:number)=>Number(v).toLocaleString("zh-CN",{maximumFractionDigits:4});

export default function PoolGrowthSettingsPanel({version}:{version:number}) {
  const [settings,setSettings]=useState<GrowthSettings>();
  const [overview,setOverview]=useState<GrowthOverview>();
  const [levels,setLevels]=useState<GrowthLevel[]>([]);
  const [ratio,setRatio]=useState<number|null>(1);
  const [loading,setLoading]=useState(false);
  const [saving,setSaving]=useState(false);
  const [dirty,setDirty]=useState(false);
  const [error,setError]=useState<string>();
  const [audit,setAudit]=useState<GrowthAudit[]>([]);
  const [auditPage,setAuditPage]=useState(1);
  const [auditTotal,setAuditTotal]=useState(0);
  const [auditLoading,setAuditLoading]=useState(false);
  const [detail,setDetail]=useState<GrowthAudit>();

  const apply=(s:GrowthSettings)=>{
    setSettings(s);setLevels(s.levels);setRatio((s.pendingRatioBps??s.currentRatioBps)/10000);setDirty(false);
  };
  const reload=useCallback(async()=>{
    setLoading(true);setError(undefined);
    try{const [s,o]=await Promise.all([getGrowthSettings(),getGrowthOverview()]);apply(s);setOverview(o);}
    catch(e){setError(e instanceof Error?e.message:"加载成长值失败");}
    finally{setLoading(false);}
  },[]);
  useEffect(()=>{if(!dirty)void reload();},[version,reload]); // external refresh does not discard unsaved edits
  useEffect(()=>{
    let active=true;setAuditLoading(true);
    getGrowthAudit(auditPage).then(r=>{if(active){setAudit(r.list);setAuditTotal(r.total);}}).catch(e=>{if(active)message.error(e.message);}).finally(()=>{if(active)setAuditLoading(false);});
    return()=>{active=false;};
  },[auditPage,version,saving]);

  const edit=(index:number,patch:Partial<GrowthLevel>)=>{setLevels(old=>old.map((v,i)=>i===index?{...v,...patch}:v));setDirty(true);};
  async function save(){
    if(ratio===null||!Number.isFinite(ratio)||ratio<0){message.error("请输入有效成长值比例");return;}
    if(levels.some((v,i)=>!v.name.trim()||!Number.isSafeInteger(v.requiredGrowth)||v.requiredGrowth<0||(i===0&&v.requiredGrowth!==0)||(i>0&&v.requiredGrowth<=levels[i-1].requiredGrowth))){message.error("等级名称非空，一级为零，门槛严格递增");return;}
    setSaving(true);
    try{apply(await saveGrowthSettings({ratioBps:Math.round(ratio*10000),levels}));setOverview(await getGrowthOverview());message.success("成长值配置已保存");}
    catch(e){message.error(e instanceof Error?e.message:"保存失败");}
    finally{setSaving(false);}
  }
  const confirmSave=()=>Modal.confirm({title:"保存成长值配置？",content:"等级门槛立即生效，可能导致已有用户降级；兑换比例从北京时间次日 00:00 起生效，已记录请求不重算。",okText:"保存",cancelText:"取消",onOk:save});
  return <Space direction="vertical" size={16} style={{width:"100%"}}>
    {error&&<Alert type="error" showIcon message={error} action={<Button onClick={()=>void reload()}>重试</Button>}/>}
    <Row gutter={[12,12]}>
      {([["历史投稿人数",overview?.contributors],["累计有效请求",overview?.totalRequestCount],["已结算成长值",overview?.growthValue],["待结算成长值",overview?.pendingGrowthValue]] as const).map(([title,value])=><Col key={title} xs={12} md={6}><Card size="small" loading={loading}><Statistic title={title} value={value??"—"} formatter={v=>typeof v==="number"?number(v):v}/></Card></Col>)}
    </Row>
    <Card size="small" title="兑换比例与等级" extra={<Space>{dirty&&<Tag color="warning">有未保存改动</Tag>}<Button onClick={()=>{if(dirty)Modal.confirm({title:"放弃未保存改动？",onOk:reload});else void reload();}} loading={loading}>刷新</Button><Button type="primary" loading={saving} disabled={!settings||!dirty} onClick={confirmSave}>保存配置</Button></Space>}>
      <Alert type="info" showIcon message={"成长值独立于下载奖励与每日巡检，每天北京时间 "+String(settings?.recheckHour??4).padStart(2,"0")+":00 结算；关闭奖励不影响成长统计。"} style={{marginBottom:12}}/>
      <Space wrap style={{marginBottom:16}}>
        <span>当前比例：<b>{settings?number(settings.currentRatioBps/10000):"—"}</b> / 请求</span>
        <span>待生效：{settings?.pendingRatioBps!=null?number(settings.pendingRatioBps/10000)+" · "+settings.pendingEffectiveDay:"无"}</span>
        <span>新比例</span><InputNumber min={0} max={10000} precision={4} value={ratio} disabled={!settings} onChange={v=>{setRatio(v);setDirty(true);}}/>
        <Typography.Text type="secondary">1000 次请求 ≈ {ratio===null?"—":number(ratio*1000)} 成长值 · {settings?.nextEffectiveDay??"—"} 生效</Typography.Text>
      </Space>
      <Table<GrowthLevel> size="small" pagination={false} rowKey="level" dataSource={levels} columns={[
        {title:"等级",dataIndex:"level",width:90,render:v=>"Lv."+v},
        {title:"名称",render:(_,r,i)=><Input maxLength={32} value={r.name} onChange={e=>edit(i,{name:e.target.value})}/>},
        {title:"累计成长值门槛",render:(_,r,i)=><InputNumber min={0} max={900719925474} precision={0} disabled={i===0} value={r.requiredGrowth} onChange={v=>edit(i,{requiredGrowth:v??-1})} style={{width:"100%"}}/>},
        {title:"操作",width:100,render:(_,_r,i)=>i===levels.length-1&&i>0?<Button type="link" danger onClick={()=>{setLevels(v=>v.slice(0,-1));setDirty(true);}}>删除</Button>:null},
      ]}/>
      <Space style={{marginTop:12}}>
        <Button disabled={!settings||levels.length>=100} onClick={()=>{setLevels(v=>[...v,{level:v.length+1,name:"萤火",requiredGrowth:Math.min(900719925474,Math.max(0,(v.at(-1)?.requiredGrowth??0)+1000))}]);setDirty(true);}}>新增最高级</Button>
        <Button disabled={!settings} onClick={()=>{setLevels(defaults());setRatio(1);setDirty(true);}}>恢复默认</Button>
        <Typography.Text type="secondary">改门槛可能降级，不扣减成长值。</Typography.Text>
      </Space>
    </Card>
    <PoolGrowthLogs version={version}/>
    <Card size="small" title="配置审计">
      <Table<GrowthAudit> rowKey="id" size="small" loading={auditLoading} dataSource={audit} columns={[
        {title:"操作人",dataIndex:"actor"},{title:"时间（北京时间）",dataIndex:"created_at",render:v=>new Date(Number(v)).toLocaleString("zh-CN",{timeZone:"Asia/Shanghai",hour12:false})},
        {title:"变更",render:(_,r)=><Button type="link" onClick={()=>setDetail(r)}>查看前后配置</Button>},
      ]} pagination={{current:auditPage,pageSize:20,total:auditTotal,onChange:setAuditPage,showSizeChanger:false}}/>
      <Modal open={!!detail} title="成长值配置变更" onCancel={()=>setDetail(undefined)} footer={null} width={760}>
        {detail&&<Row gutter={12}><Col span={12}><b>变更前</b><pre style={{maxHeight:420,overflow:"auto",whiteSpace:"pre-wrap"}}>{JSON.stringify(JSON.parse(detail.before_json),null,2)}</pre></Col><Col span={12}><b>变更后</b><pre style={{maxHeight:420,overflow:"auto",whiteSpace:"pre-wrap"}}>{JSON.stringify(JSON.parse(detail.after_json),null,2)}</pre></Col></Row>}
      </Modal>
    </Card>
  </Space>;
}
