import { useEffect, useState } from "react";
import { Alert, Button, InputNumber, Modal, Radio, Space, Typography, message } from "antd";
import { executeLinkLogCleanup, previewLinkLogCleanup, type CleanupInput, type CleanupPreview } from "../../api/musicLinkLogs";
import { linkLogTime } from "./MusicLinkLogDetail";

export default function MusicLinkLogCleanup({open,onClose,onDone}:{open:boolean;onClose:()=>void;onDone:()=>void}) {
  const [mode,setMode]=useState<"days"|"today">("days");
  const [days,setDays]=useState<number|null>(7);
  const [preview,setPreview]=useState<CleanupPreview>();
  const [loading,setLoading]=useState(false);
  const [error,setError]=useState("");
  const [messageApi,holder]=message.useMessage();
  useEffect(()=>{if(open){setMode("days");setDays(7);setPreview(undefined);setError("");}},[open]);
  const valid=mode==="today"||(typeof days==="number"&&Number.isInteger(days)&&days>=1&&days<=90);
  const input:CleanupInput=mode==="today"?{mode}:{mode,days:days??7};
  const run=async()=>{
    if(!valid||loading)return;
    setLoading(true);setError("");
    try {
      if(!preview) {setPreview(await previewLinkLogCleanup(input));return;}
      const result=await executeLinkLogCleanup(input,preview.cutoff);
      onDone();
      if(result.hasMore){setPreview(undefined);void messageApi.info("已删除 "+result.deleted+" 条，尚有 "+result.remaining+" 条，请继续清理");}
      else {void messageApi.success("已删除 "+result.deleted+" 条日志");onClose();}
    } catch(e){setError(e instanceof Error?e.message:"清理日志失败");setPreview(undefined);}
    finally{setLoading(false);}
  };
  return <>{holder}<Modal open={open} title="清理取链日志" onCancel={()=>{if(!loading)onClose();}} maskClosable={!loading}
    footer={<Space><Button disabled={loading} onClick={onClose}>取消</Button>{preview&&<Button disabled={loading} onClick={()=>setPreview(undefined)}>重新预览</Button>}<Button danger={!!preview} type="primary" loading={loading} disabled={!valid} onClick={()=>void run()}>{preview?"确认清理":"预览清理"}</Button></Space>}>
    <Space direction="vertical" className="w-full">
      <Radio.Group disabled={loading} value={mode} onChange={e=>{setMode(e.target.value);setPreview(undefined);}}>
        <Space direction="vertical"><Radio value="days">清理 N 天前的日志</Radio><Radio value="today">仅保留今天</Radio></Space>
      </Radio.Group>
      {mode==="days"&&<Space><InputNumber min={1} max={90} precision={0} disabled={loading} value={days} onChange={value=>{setDays(value);setPreview(undefined);}}/>天前</Space>}
      <Typography.Text type="secondary">{mode==="today"?"删除北京时间今天 00:00 之前的记录。":"删除距当前时间超过指定天数的记录（每一天按 24 小时计算）。"}</Typography.Text>
      <Alert type="warning" showIcon message="清理不可恢复，仅影响取链日志，不影响缓存、统计及配额。处理中记录会保留。"/>
      {preview&&<Alert type="info" showIcon message={"预计删除 "+preview.count+" 条日志"} description={"截止时间（北京时间）："+linkLogTime(preview.cutoff)+"。实际数量可能随并发请求变化。"}/>}
      {error&&<Alert type="error" showIcon message={error}/>}
    </Space>
  </Modal></>;
}
