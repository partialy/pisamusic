import { useState } from "react";
import { Alert, Button, Modal, Select, Space, Table, Tag, Typography, message } from "antd";
import { MODAL_WIDTH, MODAL_BODY_SCROLL_CLASS } from "../../constants/theme";
import { previewPoolRewards, grantHistoricalPoolRewards, type RewardBatch, type RewardBatchMode, type RewardBatchRow } from "../../api/musicCredentials";

const labels: Record<string,string> = { granted:"可发放", zero:"无需发放", failed:"发放失败", skipped:"已跳过" };
const sources: Record<string,string> = {"kg-lite":"KL",kg:"酷狗音乐",wy:"网易云音乐",qq:"QQ 音乐"};
export default function PoolRewardActions({onGranted}:{onGranted:()=>void}) {
  const [mode,setMode] = useState<RewardBatchMode>();
  const [result,setResult] = useState<RewardBatch>();
  const [busy,setBusy] = useState(false);
  const [completed,setCompleted] = useState(false);
  const [error,setError] = useState("");
  const open = (value:RewardBatchMode) => {setMode(value);setResult(undefined);setCompleted(false);setError("");};
  const preview = async () => {
    if (!mode) return;
    setBusy(true);setError("");setResult(undefined);setCompleted(false);
    try {setResult(await previewPoolRewards(mode));}
    catch(e){setError(e instanceof Error?e.message:"结算测试失败");}
    finally{setBusy(false);}
  };
  const grant = async () => {
    if (!result) return;
    setBusy(true);setError("");
    try {const r=await grantHistoricalPoolRewards(result.token);setResult(r);setCompleted(true);onGranted();message.success("历史奖励处理完成");}
    catch(e){setError(e instanceof Error?e.message:"历史发放失败");setResult(undefined);}
    finally{setBusy(false);}
  };
  const history = mode==="history";
  return <>
    <Button onClick={()=>open("yesterday")}>测试发放</Button>
    <Button onClick={()=>open("history")}>发放历史未发放奖励</Button>
    <Modal open={!!mode} width={MODAL_WIDTH.xl} title={history?"发放历史未发放奖励":"测试发放"}
      onCancel={()=>{if(!busy)setMode(undefined);}} closable={!busy} maskClosable={!busy}
      footer={<Space>
        <Button disabled={busy} onClick={()=>setMode(undefined)}>关闭</Button>
        <Button loading={busy} onClick={()=>void preview()}>{history?"预览待发放奖励":"开始测试"}</Button>
        {history && <Button type="primary" danger loading={busy} disabled={!result?.list.length || !result.rewardsEnabled || completed} onClick={()=>void grant()}>确认真实发放</Button>}
      </Space>}>
      <div className={MODAL_BODY_SCROLL_CLASS}>
        <Alert type={history?"warning":"info"} showIcon message={history?"确认后真实增加用户额外下载次数；已结算记录不会重复发放。":"执行真实结算链路后回滚事务，不会增加余额、累计奖励或正式发放记录。"} description={history?"每批最多 100 条；仅补发有历史调用统计或失败记录的已结束日期，历史缺少统计的零调用保底无法自动重建。":"北京时间；今天仅测试截至当前的调用数据，不提前结算。"} />
        {!history && <Space>结算日期<Select value={mode} disabled={busy} options={[{value:"yesterday",label:"昨天"},{value:"today",label:"今天"}]} onChange={(v:RewardBatchMode)=>{setMode(v);setResult(undefined);setError("");}} /></Space>}
        {error && <Alert type="error" showIcon message={error}/>}
        {result && <>
          {!result.rewardsEnabled && <Alert type="warning" message="贡献奖励已关闭，测试结果仅供参考，不能真实补发。"/>}
          <Typography.Text strong>{completed?"实际处理结果":"预览结果"}：{result.date || "全部历史日期"}，本批 {result.list.length} 条，{completed?"新增":"预计新增"} {result.totalAmount} 次</Typography.Text>
          {result.hasMore && <Alert type="info" message="本批最多展示 100 条；历史补发完成后可再次预览下一批。"/>}
          <Table<RewardBatchRow> size="small" bordered rowKey={r=>r.credential_id+"-"+r.day_key} dataSource={result.list} pagination={{pageSize:10,showSizeChanger:false}} scroll={{x:850}} columns={[
            {title:"用户编号",dataIndex:"user_id"},{title:"凭据编号",dataIndex:"credential_id"},{title:"音源",dataIndex:"source",render:v=>sources[v]||v},{title:"日期",dataIndex:"day_key"},
            {title:"有效调用",dataIndex:"eligible_count"},{title:"比例",dataIndex:"ratio_bps",render:v=>Number(v)/100+"%"},{title:"奖励次数",dataIndex:"amount"},
            {title:"结果",render:(_,r)=><Tag color={r.status==="failed"?"red":r.status==="granted"?"green":"default"}>{r.alreadySettled?"已结算":completed&&r.status==="granted"?"已发放":labels[r.status||""]||"未知"}</Tag>},
            {title:"错误标识",dataIndex:"error_code",render:v=>v||"—"}
          ]}/>
        </>}
      </div>
    </Modal>
  </>;
}
