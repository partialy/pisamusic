import {useState} from "react";
import {Alert,Button,Descriptions,Drawer,Segmented,Space,Spin,Tag} from "antd";
import {CopyOutlined,ReloadOutlined} from "@ant-design/icons";
import type {RawEntity,RawTarget} from "../../types/rawRecord";
import {useRawRecord} from "../../hooks/useRawRecord";
import {formatTimestampFull} from "../../utils/date";
import {copyRowValue} from "../../hooks/useRowContextMenu";
import RawRecordFieldTable from "./RawRecordFieldTable";
import RawRecordJsonView,{safeRawJson} from "./RawRecordJsonView";
import "./rawRecord.css";
const names:Record<RawEntity,string>={user:"用户","android-device":"Android 设备","desktop-device":"PC 设备","verification-code":"验证码","feedback":"反馈记录","fault-report":"故障报告","announcement":"公告","file":"文件","update-history":"版本发布历史","cloud-track":"网盘音乐","share":"歌曲或歌单分享","checkin-log":"签到记录","song-download":"下载流水","extra-quota-log":"永久次数流水","redemption-code":"兑换码","redemption-log":"兑换记录","benefit-batch":"权益发放批次","benefit-record":"权益发放执行记录","direct-message":"私信记录","app-share":"App 推广分享","music-link-log":"取链日志","scheduled-task":"定时任务","scheduled-task-run":"定时任务执行记录","faq":"常见问题","qa-question":"用户提问","website-visit":"官网访问记录","website-download":"官网下载触发","announcement-read":"公告已读记录","app-share-visit":"推广访问明细","app-share-download":"推广下载明细","device-audit":"用户及设备审计","client-log-event":"客户端诊断日志","client-log-batch":"客户端上报批次","client-log-audit":"日志配置审计","music-credential":"音源凭据","admin-login-audit":"后台登录日志"};
export default function RawRecordDrawer({target,onClose}:{target:RawTarget;onClose:()=>void}){
 const q=useRawRecord(target);
 const [view,setView]=useState<"fields"|"json">("fields");
 const data=q.value;
 return <Drawer open onClose={onClose} width="min(860px, 100vw)" zIndex={1250} title={<Space>原始数据<Tag>{names[target.entity]}</Tag></Space>} extra={<Space>
 <Button size="small" icon={<ReloadOutlined/>} loading={q.loading} onClick={q.refresh}>刷新</Button>
 <Button size="small" icon={<CopyOutlined/>} disabled={!data} onClick={()=>data&&copyRowValue(safeRawJson(data))}>复制 JSON</Button></Space>}>
 {q.error&&<Alert type="error" showIcon message={q.error} description={data?"当前显示上次成功查询的快照":undefined} style={{marginBottom:12}}/>}
 {!data&&q.loading&&<Spin/>}
 {data&&<><Descriptions size="small" bordered column={1} items={[
 {key:"table",label:"数据表",children:data.table},{key:"id",label:"主键 "+data.primaryKey,children:data.id},{key:"dialect",label:"数据库",children:data.dialect},
 {key:"time",label:"查询时间",children:formatTimestampFull(data.queriedAt)+"（本地时间）"}
 ]}/><Alert type="info" showIcon message="只读原始记录快照：仅隐藏用户密码字段，其余字段完整展示；不是数据库备份。" style={{marginBlock:12}}/>
 <Segmented value={view} onChange={setView} options={[{label:"字段视图",value:"fields"},{label:"原始 JSON",value:"json"}]} style={{marginBottom:12}}/>
 <Spin spinning={q.loading}>{view==="fields"?<RawRecordFieldTable fields={data.fields}/>:<RawRecordJsonView data={data}/>}</Spin></>}
 </Drawer>;
}
