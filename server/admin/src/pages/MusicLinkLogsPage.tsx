import { useEffect,useState } from "react";
import { Alert, Button, Card, Col, DatePicker, Input, InputNumber, Modal, Row, Select, Space, Statistic, Table, Tag, Typography, message } from "antd";
import { DeleteOutlined, ReloadOutlined, SettingOutlined } from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { fetchLinkLogs,fetchLinkLogOverview,fetchLinkLogPolicy,saveLinkLogPolicy,type MusicLinkLog,type LinkLogFilter,type LogPage,type LogOverview } from "../api/musicLinkLogs";
import { adminCardClasses } from "../constants/theme";
import { musicSourceIds,musicSourceNames } from "../types/musicSources";
import MusicLinkLogDetail,{linkLogCache,linkLogDevice,logLabel,linkLogTime,linkLogPurpose,linkLogStage,linkLogStatus,linkLogStatusColor} from "../components/musicCache/MusicLinkLogDetail";
import MusicLinkLogCleanup from "../components/musicCache/MusicLinkLogCleanup";
const options=(labels:Record<string,string>)=>Object.entries(labels).map(([value,label])=>({value,label}));
const percent=(n:number|null|undefined)=>n==null?"—":(n*100).toFixed(2)+"%";
export default function MusicLinkLogsPage() {
  const navigate=useNavigate();
  const [filter,setFilter]=useState<LinkLogFilter>({});
  const [keyword,setKeyword]=useState("");
  const [offset,setOffset]=useState(0);
  const [limit,setLimit]=useState(20);
  const [revision,setRevision]=useState(0);
  const [data,setData]=useState<LogPage>();
  const [summary,setSummary]=useState<LogOverview>();
  const [loading,setLoading]=useState(false);
  const [error,setError]=useState("");
  const [detail,setDetail]=useState<string|null>(null);
  const [cleanup,setCleanup]=useState(false);
  const [settings,setSettings]=useState(false);
  const [retention,setRetention]=useState<number|null>(7);
  const [policyReady,setPolicyReady]=useState(false);
  const [saving,setSaving]=useState(false);
  const [messageApi,holder]=message.useMessage();
  const patch=(values:Partial<LinkLogFilter>)=>{setFilter(v=>({...v,...values}));setOffset(0);};
  const refresh=()=>setRevision(n=>n+1);
  useEffect(()=>{
    const controller=new AbortController();
    setLoading(true);setError("");
    Promise.all([fetchLinkLogs(filter,offset,limit,controller.signal),fetchLinkLogOverview(filter,controller.signal)])
      .then(([page,overview])=>{if(!controller.signal.aborted){setData(page);setSummary(overview);}})
      .catch(e=>{if(!controller.signal.aborted)setError(e instanceof Error?e.message:"加载取链日志失败");})
      .finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    return()=>controller.abort();
  },[filter,offset,limit,revision]);
  useEffect(()=>{
    if(!settings)return;
    let cancelled=false;
    setPolicyReady(false);
    fetchLinkLogPolicy().then(policy=>{if(!cancelled){setRetention(policy.retentionDays);setPolicyReady(true);}})
      .catch(e=>{if(!cancelled)void messageApi.error(e instanceof Error?e.message:"读取日志策略失败");});
    return()=>{cancelled=true;};
  },[settings,messageApi]);
  const save=async()=>{
    if(!policyReady||retention==null||!Number.isInteger(retention)||retention<1||retention>90)return;
    setSaving(true);
    try{await saveLinkLogPolicy(retention);void messageApi.success("日志保留策略已保存");setSettings(false);refresh();}
    catch(e){void messageApi.error(e instanceof Error?e.message:"保存失败");}
    finally{setSaving(false);}
  };
  return <Space direction="vertical" size="middle" className="w-full">
    {holder}
    <Card size="small" className={adminCardClasses}>
      <Space wrap className="w-full justify-between">
        <Space direction="vertical" size={0}><Typography.Text strong>取链日志</Typography.Text><Typography.Text type="secondary">查看播放、下载、官网取链及媒体探测详情。</Typography.Text></Space>
        <Space wrap>
          <Button onClick={()=>navigate("/music-cache")}>缓存管理</Button>
          <Button icon={<SettingOutlined/>} onClick={()=>setSettings(true)}>保留策略</Button>
          <Button danger icon={<DeleteOutlined/>} onClick={()=>setCleanup(true)}>清理日志</Button>
          <Button icon={<ReloadOutlined/>} loading={loading} onClick={refresh}>刷新</Button>
        </Space>
      </Space>
    </Card>
    {!!summary?.writeFailures&&<Alert type="warning" showIcon message={"当前服务进程有 "+summary.writeFailures+" 次日志写入失败，部分历史记录可能缺失。"} />}
    {error&&<Alert type="error" showIcon message={error}/>}
    <Row gutter={[12,12]}>{[{title:"查询请求",value:summary?.total},{title:"成功率",value:percent(summary?.successRate)},{title:"取链缓存命中率",value:percent(summary?.cacheHitRate)},{title:"失败请求",value:summary?.failed}].map(item=><Col key={item.title} xs={12} xl={6}><Card size="small" className={adminCardClasses}><Statistic title={item.title} value={item.value??"—"}/></Card></Col>)}</Row>
    <Card className={adminCardClasses}>
      <Space wrap>
        <Input.Search allowClear value={keyword} onChange={e=>{setKeyword(e.target.value);if(!e.target.value)patch({keyword:undefined});}} onSearch={value=>patch({keyword:value.trim()||undefined})} placeholder="用户 / 设备 / 歌曲 / 日志 ID" style={{width:280}}/>
        <Select allowClear placeholder="全部音源" value={filter.source} style={{width:130}} onChange={source=>patch({source})} options={[...musicSourceIds.map(id=>({value:id,label:musicSourceNames[id]})),{value:"cloud",label:"网盘"}]}/>
        <Select allowClear placeholder="全部用途" value={filter.purpose} style={{width:120}} onChange={purpose=>patch({purpose})} options={options(linkLogPurpose)}/>
        <Select allowClear placeholder="全部结果" value={filter.status} style={{width:120}} onChange={status=>patch({status})} options={options(linkLogStatus)}/>
        <Select allowClear placeholder="全部平台" value={filter.deviceKind} style={{width:120}} onChange={deviceKind=>patch({deviceKind})} options={options(linkLogDevice)}/>
        <Select allowClear placeholder="全部缓存" value={filter.cacheStatus} style={{width:130}} onChange={cacheStatus=>patch({cacheStatus})} options={options(linkLogCache).filter(item=>item.value!=="hot")}/>
        <DatePicker.RangePicker showTime placeholder={["开始时间","结束时间"]} onChange={range=>patch({from:range?.[0]?.valueOf(),to:range?.[1]?.valueOf()})}/>
      </Space>
      <Typography.Paragraph type="secondary" className="!mt-2 !mb-0">未选择日期时查询北京时间今天；时间范围输入按浏览器本地时区，记录展示为北京时间。ID 搜索为精确匹配。</Typography.Paragraph>
    </Card>
    <Card className={adminCardClasses} title="取链记录">
      <Table<MusicLinkLog> rowKey="id" size="middle" bordered loading={loading} dataSource={data?.list??[]} scroll={{x:1550}}
        pagination={{current:Math.floor(offset/limit)+1,pageSize:limit,total:data?.total??0,showSizeChanger:true,pageSizeOptions:[20,50,100],showTotal:n=>"共 "+n+" 条",onChange:(page,size)=>{setOffset(size===limit?(page-1)*size:0);setLimit(size);}}}
        columns={[
          {title:"时间",width:170,render:(_,r)=>linkLogTime(r.created_at)},
          {title:"音源",width:85,render:(_,r)=><Tag color="blue">{r.source?.toUpperCase()||"—"}</Tag>},
          {title:"用途",width:100,render:(_,r)=>logLabel(linkLogPurpose,r.purpose)},
          {title:"用户",width:180,render:(_,r)=><div>{r.user_id?<Button type="link" className="!p-0" onClick={()=>navigate("/user-assets?userId="+encodeURIComponent(r.user_id!))}>{r.user_name||"账号"}</Button>:"未登录或未验证"}{r.user_id&&<Typography.Text type="secondary" className="block text-xs" ellipsis={{tooltip:r.user_id}}>{r.user_id}</Typography.Text>}</div>},
          {title:"设备",width:180,render:(_,r)=><div>{logLabel(linkLogDevice,r.device_kind)}<Typography.Text type="secondary" className="block text-xs" ellipsis={{tooltip:r.device_id??undefined}}>{r.device_id||"—"}</Typography.Text></div>},
          {title:"歌曲 ID",dataIndex:"song_id",width:170,ellipsis:true},
          {title:"音质",width:135,render:(_,r)=><div>{r.requested_quality||"—"}{r.effective_quality&&r.effective_quality!==r.requested_quality&&<Typography.Text type="secondary" className="block text-xs">→ {r.effective_quality}</Typography.Text>}</div>},
          {title:"缓存",width:105,render:(_,r)=>logLabel(linkLogCache,r.cache_status)},
          {title:"结果",width:150,render:(_,r)=><div><Tag color={linkLogStatusColor[r.status]}>{logLabel(linkLogStatus,r.status)}</Tag>{r.error_stage&&<Typography.Text type="secondary" className="block text-xs">{logLabel(linkLogStage,r.error_stage)}</Typography.Text>}</div>},
          {title:"HTTP",dataIndex:"http_status",width:80},
          {title:"耗时",width:90,render:(_,r)=>r.duration_ms==null?"—":r.duration_ms+"ms"},
          {title:"操作",width:90,fixed:"right",render:(_,r)=><Button type="link" onClick={()=>setDetail(r.id)}>详情</Button>}
        ]}/>
    </Card>
    <MusicLinkLogDetail id={detail} onClose={()=>setDetail(null)} onFilterDevice={id=>{setKeyword(id);patch({keyword:id});setDetail(null);}}/>
    <MusicLinkLogCleanup open={cleanup} onClose={()=>setCleanup(false)} onDone={()=>{setOffset(0);refresh();}}/>
    <Modal title="取链日志保留策略" open={settings} onCancel={()=>{if(!saving)setSettings(false);}} onOk={()=>void save()} confirmLoading={saving} okButtonProps={{disabled:!policyReady||retention==null}} okText="保存" cancelText="取消">
      <Space direction="vertical"><Space>自动保留<InputNumber min={1} max={90} precision={0} disabled={!policyReady||saving} value={retention} onChange={setRetention}/>天</Space><Typography.Text type="secondary">默认 7 天，服务端每小时分批清理过期日志，不影响取链缓存和配额。</Typography.Text></Space>
    </Modal>
  </Space>;
}
