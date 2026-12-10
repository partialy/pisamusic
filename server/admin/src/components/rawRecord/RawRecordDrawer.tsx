import {useState} from "react";
import {Alert,Button,Descriptions,Drawer,Segmented,Space,Spin,Tag} from "antd";
import {CopyOutlined,ReloadOutlined} from "@ant-design/icons";
import type {RawTarget} from "../../types/rawRecord";
import {useRawRecord} from "../../hooks/useRawRecord";
import {formatTimestampFull} from "../../utils/date";
import {copyRowValue} from "../../hooks/useRowContextMenu";
import RawRecordFieldTable from "./RawRecordFieldTable";
import RawRecordJsonView,{safeRawJson} from "./RawRecordJsonView";
import "./rawRecord.css";
const names={user:"用户","android-device":"Android 设备","desktop-device":"PC 设备","verification-code":"验证码"};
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
 {key:"table",label:"数据表",children:data.table},{key:"id",label:"主键 ID",children:data.id},{key:"dialect",label:"数据库",children:data.dialect},
 {key:"time",label:"查询时间",children:formatTimestampFull(data.queriedAt)+"（本地时间）"}
 ]}/><Alert type="info" showIcon message="只读安全快照：敏感字段仅展示名称，部分内容已脱敏；不是数据库备份。" style={{marginBlock:12}}/>
 <Segmented value={view} onChange={setView} options={[{label:"字段视图",value:"fields"},{label:"原始 JSON",value:"json"}]} style={{marginBottom:12}}/>
 <Spin spinning={q.loading}>{view==="fields"?<RawRecordFieldTable fields={data.fields}/>:<RawRecordJsonView data={data}/>}</Spin></>}
 </Drawer>;
}
