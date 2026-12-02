import { useEffect, useState } from "react";
import { Alert, Button, Descriptions, Drawer, Space, Spin, Tag, Timeline, Typography, message } from "antd";
import { DownloadOutlined } from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { fetchLinkLogDetail, fetchLinkLogRawResponse, type MusicLinkLogDetail as Detail } from "../../api/musicLinkLogs";

export const linkLogTime = (value?: number | null) => value == null ? "—" : new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai", dateStyle: "short", timeStyle: "medium", hour12: false,
}).format(Number(value));
export const linkLogStatus: Record<string,string> = { processing:"处理中", success:"成功", failed:"失败", rejected:"拒绝", interrupted:"疑似中断" };
export const linkLogStatusColor: Record<string,string> = { processing:"processing", success:"success", failed:"error", rejected:"warning", interrupted:"default" };
export const linkLogPurpose: Record<string,string> = { play:"播放", download:"下载", web:"官网试听", unknown:"未知" };
export const linkLogDevice: Record<string,string> = { android:"Android", desktop:"PC", web:"Web" };
export const linkLogCache: Record<string,string> = { memory:"内存", redis:"Redis", db:"数据库", origin:"回源", coalesced:"合并等待", hot:"热缓存" };
const eventNames: Record<string,string> = { request:"收到请求", identity:"身份校验", account:"账号状态", quality:"音质归一化", quota:"配额校验", cache_lookup:"缓存查询", operation:"共享任务", refresh_lock:"刷新锁等待", upstream:"上游回源", credential:"凭据尝试", media_probe:"媒体探测", media_url:"媒体链接", probe_policy:"探测配置", download_attempt:"下载尝试", fallback:"降级尝试", cache_write:"缓存写入", error:"异常", finish:"请求结束" };
export const linkLogStage: Record<string,string> = { request:"请求参数", identity:"身份校验", quality:"音质校验", quota:"配额校验", cache_lookup:"缓存查询", upstream:"上游回源", media_probe:"媒体探测", issuance:"链接发放", download_plan:"下载计划", download_attempt:"下载尝试" };
export const logLabel = (map: Record<string,string>, value?: string | null) => value ? (map[value] || value) : "—";
function pretty(raw: string | null) {
  try { return raw ? JSON.stringify(JSON.parse(raw),null,2) : "—"; } catch { return raw || "—"; }
}
function parseTrace(raw: string | null) {
  try {
    const parsed=JSON.parse(raw||"{}");
    return { events: (Array.isArray(parsed.events)?parsed.events:[]) as {type:string;at:number;data:Record<string,unknown>}[], truncated:Boolean(parsed.truncated) };
  } catch { return {events:[],truncated:false}; }
}
export default function MusicLinkLogDetail({id,onClose,onFilterDevice}:{id:string|null;onClose:()=>void;onFilterDevice:(id:string)=>void}) {
  const navigate=useNavigate();
  const [data,setData]=useState<Detail>();
  const [error,setError]=useState("");
  const [loading,setLoading]=useState(false);
  const [downloadingRaw,setDownloadingRaw]=useState(false);
  const [revision,setRevision]=useState(0);
  useEffect(()=>{
    setData(undefined);setError("");
    if(!id)return;
    const controller=new AbortController();
    setLoading(true);
    fetchLinkLogDetail(id,controller.signal).then(value=>{if(!controller.signal.aborted)setData(value);})
      .catch(e=>{if(!controller.signal.aborted)setError(e instanceof Error?e.message:"读取日志详情失败");})
      .finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    return()=>controller.abort();
  },[id,revision]);
  const trace=parseTrace(data?.trace_json??null);
  const canDownloadRaw = Boolean(data && (data.has_raw_response ?? Boolean(data.response_json)));

  async function handleDownloadRawResponse() {
    if (!data) return;
    setDownloadingRaw(true);
    try {
      const payload = await fetchLinkLogRawResponse(data.id);
      let content = payload.rawJson;
      try {
        content = JSON.stringify(JSON.parse(payload.rawJson), null, 2);
      } catch {
        // 非 JSON 文本保留原样下载
      }
      const blob = new Blob([content], { type: "application/json;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download = payload.filename || `music-link-response-${data.id}.json`;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (err) {
      message.error(err instanceof Error ? err.message : "下载原始响应失败");
    } finally {
      setDownloadingRaw(false);
    }
  }

  return <Drawer title="取链详情" open={!!id} width="min(850px, 100vw)" onClose={onClose}
    extra={<Button size="small" loading={loading} onClick={()=>setRevision(n=>n+1)}>刷新</Button>}>
    {error&&<Alert showIcon type="error" message={error}/>}
    {loading&&!data&&<Spin/>}
    {data&&<Space direction="vertical" size="large" className="w-full">
      <Descriptions title="基本信息" size="small" bordered column={2}>
        <Descriptions.Item label="日志 ID" span={2}><Typography.Text copyable>{data.id}</Typography.Text></Descriptions.Item>
        <Descriptions.Item label="结果"><Tag color={linkLogStatusColor[data.status]}>{logLabel(linkLogStatus,data.status)}</Tag></Descriptions.Item>
        <Descriptions.Item label="HTTP 状态">{data.http_status??"—"}</Descriptions.Item>
        <Descriptions.Item label="开始时间">{linkLogTime(data.created_at)}</Descriptions.Item>
        <Descriptions.Item label="总耗时">{data.duration_ms==null?"—":data.duration_ms+"ms"}</Descriptions.Item>
        <Descriptions.Item label="音源">{data.source?.toUpperCase()||"—"}</Descriptions.Item>
        <Descriptions.Item label="用途">{logLabel(linkLogPurpose,data.purpose)}</Descriptions.Item>
        <Descriptions.Item label="歌曲 ID" span={2}><Typography.Text copyable={!!data.song_id}>{data.song_id||"—"}</Typography.Text></Descriptions.Item>
        <Descriptions.Item label="请求音质">{data.requested_quality||"—"}</Descriptions.Item>
        <Descriptions.Item label="生效音质">{data.effective_quality||"—"}</Descriptions.Item>
        <Descriptions.Item label="缓存">{logLabel(linkLogCache,data.cache_status)}</Descriptions.Item>
        <Descriptions.Item label="失败阶段">{logLabel(linkLogStage,data.error_stage)}</Descriptions.Item>
        <Descriptions.Item label="异常码">{data.error_code||"—"}</Descriptions.Item>
        <Descriptions.Item label="异常说明">{data.error_message||"—"}</Descriptions.Item>
        <Descriptions.Item label="缓存键" span={2}><Typography.Text copyable={!!data.cache_key}>{data.cache_key||"—"}</Typography.Text></Descriptions.Item>
        <Descriptions.Item label="共享任务 ID" span={2}><Typography.Text copyable={!!data.operation_id}>{data.operation_id||"—"}</Typography.Text></Descriptions.Item>
      </Descriptions>
      <Descriptions title="用户与设备" size="small" bordered column={1}>
        <Descriptions.Item label="用户">{data.user_id?<Space wrap><Button type="link" className="!p-0" onClick={()=>navigate("/user-assets?userId="+encodeURIComponent(data.user_id!))}>{data.user_name||"账号"}</Button><Typography.Text copyable>{data.user_id}</Typography.Text></Space>:"未登录或未验证"}</Descriptions.Item>
        <Descriptions.Item label="设备">{data.device_id?<Space wrap><Button type="link" className="!p-0" onClick={()=>onFilterDevice(data.device_id!)}>查看该设备日志</Button><Typography.Text copyable>{data.device_id}</Typography.Text></Space>:"—"}</Descriptions.Item>
        <Descriptions.Item label="平台">{logLabel(linkLogDevice,data.device_kind)}</Descriptions.Item>
        <Descriptions.Item label="IP">{data.client_ip||"—"}</Descriptions.Item>
      </Descriptions>
      <div><Typography.Title level={5}>取链时间线</Typography.Title>
        {trace.truncated&&<Alert type="warning" showIcon message="部分事件已截断"/>}
        {trace.events.length?<Timeline items={trace.events.map(event=>({color:event.type==="error"?"red":undefined,children:<div>
          <Typography.Text strong>{logLabel(eventNames,event.type)}</Typography.Text>
          <Typography.Text type="secondary" className="ml-2 text-xs">{linkLogTime(event.at)}</Typography.Text>
          <pre className="mt-1 whitespace-pre-wrap break-all text-xs">{JSON.stringify(event.data,null,2)}</pre>
        </div>}))}/>:<Typography.Text type="secondary">暂无完整事件，可能仍在处理中或已中断。</Typography.Text>}
      </div>
      <div><Typography.Title level={5}>媒体链接</Typography.Title>
        <Typography.Paragraph copyable={!!data.media_url} className="break-all">{data.media_url||"—"}</Typography.Paragraph>
        {data.media_url&&<Typography.Text type="secondary">链接可能包含短期访问签名或已经过期，请勿对外分享。</Typography.Text>}
      </div>
      <div>
        <div className="mb-2 flex items-center justify-between gap-2">
          <Typography.Title level={5} className="!mb-0">上游响应（脱敏）</Typography.Title>
          {canDownloadRaw && (
            <Button size="small" icon={<DownloadOutlined />} loading={downloadingRaw} onClick={() => void handleDownloadRawResponse()}>
              下载原始 JSON
            </Button>
          )}
        </div>
        <Typography.Paragraph copyable={!!data.response_json} className="whitespace-pre-wrap break-all font-mono text-xs">{pretty(data.response_json)}</Typography.Paragraph>
      </div>
    </Space>}
  </Drawer>;
}
