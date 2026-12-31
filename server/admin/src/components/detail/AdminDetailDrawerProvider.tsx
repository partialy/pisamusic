import "./detailDrawer.css";
import type {DeviceInfo,DesktopDeviceInfo} from "../../types/config";
import {useEffect,useState,type ReactNode} from "react";
import {Button,Drawer,Space,Tabs,Alert,Spin} from "antd";
import {ArrowLeftOutlined, DownloadOutlined} from "@ant-design/icons";
import DeviceExportModal from "../modals/DeviceExportModal";
import {fetchAdminUserDetail,fetchDeviceDetail,fetchDesktopDeviceDetail} from "../../api/client";
import {DetailContext,type Target} from "./detailContext";
import {useDetailQuery} from "./useDetailQuery";
import UserOverview from "./UserOverview";
import UserPermissionsPanel from "./UserPermissionsPanel";
import DeviceOverview from "./DeviceOverview";
import UserAssetsPanel from "./UserAssetsPanel";
import UserDownloadsPanel from "./UserDownloadsPanel";
import UserDeviceRelationsPanel from "../user/UserDeviceRelationsPanel";
import UserDeviceAuditPanel from "../user/UserDeviceAuditPanel";
import DeviceInstancePanel from "../user/DeviceInstancePanel";
import DeviceLegacyBatchPanel from "../user/DeviceLegacyBatchPanel";
import DetailMessagesPanel from "./DetailMessagesPanel";
const identity=(t:Target)=>t.type+":"+(t.type==="device"?t.kind+":":"")+t.id;
function UserContent({target}:{target:Extract<Target,{type:"user"}>}){
 const q=useDetailQuery(target.id,()=>fetchAdminUserDetail(target.id));
 const [tab,setTab]=useState(target.tab??"overview");
 useEffect(()=>{if(target.tab)setTab(target.tab);},[target.tab]);
 const path="/api/admin/users/"+encodeURIComponent(target.id);
 if(q.error)return <Alert type="error" message={q.error} action={<Button onClick={q.refresh}>重试</Button>}/>;
 if(!q.value)return <Spin/>;
 return <Tabs className="pisa-detail-tabs" activeKey={tab} onChange={setTab} items={[
 {key:"overview",label:"基本信息",children:<><Button loading={q.loading} onClick={q.refresh}>刷新</Button><UserOverview user={q.value}/></>},
 {key:"permissions",label:"权限配置",children:<UserPermissionsPanel user={q.value} onUserUpdated={q.refresh}/>},
 {key:"assets",label:"资产与同步",children:<UserAssetsPanel user={q.value}/>},
 {key:"downloads",label:"下载记录",children:<UserDownloadsPanel userId={target.id}/>},
 {key:"devices",label:"关联设备",children:<UserDeviceRelationsPanel path={path+"/devices"} mode="devices"/>},
 {key:"related",label:"关联用户",children:<UserDeviceRelationsPanel path={path+"/related-users"} mode="related"/>},
 {key:"auth",label:"登录日志",children:<UserDeviceAuditPanel path={path+"/auth-logs"} userOnly/>},
 {key:"messages",label:"私信记录",children:<DetailMessagesPanel id={target.id} kind="user"/>},
 ]}/>;
}
function DeviceContent({target}:{target:Extract<Target,{type:"device"}>}){
 const q=useDetailQuery<DeviceInfo|DesktopDeviceInfo>(identity(target),()=>target.kind==="desktop"?fetchDesktopDeviceDetail(target.id):fetchDeviceDetail(target.id));
 const [tab,setTab]=useState(target.tab??"overview");
 const [reviewRevision,setReviewRevision]=useState(0);
 const [exportOpen,setExportOpen]=useState(false);
 const path="/api/admin/"+(target.kind==="desktop"?"desktop-device":"device")+"/"+encodeURIComponent(target.id);
 if(q.error)return <Alert type="error" message={q.error} action={<Button onClick={q.refresh}>重试</Button>}/>;
 if(!q.value)return <Spin/>;
 const deviceLabel="hostname" in q.value?q.value.deviceName||q.value.hostname:`${q.value.brand} ${q.value.model}`.trim()||q.value.deviceName;
 return <>
 <Tabs className="pisa-detail-tabs" activeKey={tab} onChange={setTab} tabBarExtraContent={<Button size="small" icon={<DownloadOutlined/>} onClick={()=>setExportOpen(true)}>导出信息</Button>} items={[
 {key:"overview",label:"基本信息",children:<><Button loading={q.loading} onClick={q.refresh}>刷新</Button><DeviceOverview device={q.value}/></>},
 {key:"accounts",label:"关联账号",children:<UserDeviceRelationsPanel path={path+"/users"} mode="accounts"/>},
 {key:"instances",label:"安装实例",children:<DeviceInstancePanel path={path+"/instances"} active={tab==="instances"} externalRevision={reviewRevision} onReviewed={()=>setReviewRevision(v=>v+1)}/>},
 {key:"legacy",label:"历史批次",children:<DeviceLegacyBatchPanel path={path+"/instances/legacy-batches"} active={tab==="legacy"} revision={reviewRevision} onReviewed={()=>setReviewRevision(v=>v+1)}/>},
 {key:"audit",label:"审计日志",children:<UserDeviceAuditPanel path={path+"/audit-logs"}/>},
 {key:"messages",label:"私信记录",children:<DetailMessagesPanel id={target.id} kind={target.kind==="desktop"?"desktop_device":"android_device"}/>},
 ]}/>
 <DeviceExportModal open={exportOpen} kind={target.kind} deviceId={target.id} deviceLabel={deviceLabel} onClose={()=>setExportOpen(false)}/>
 </>;
}
export default function AdminDetailDrawerProvider({children}:{children:ReactNode}){
 const [stack,setStack]=useState<Target[]>([]);
 const open=(target:Target)=>setStack(s=>{const i=s.findIndex(t=>identity(t)===identity(target));return i<0?[...s,target]:[...s.slice(0,i),target]});
 const current=stack[stack.length-1];
 return <DetailContext.Provider value={open}>{children}<Drawer open={!!current} onClose={()=>setStack([])} width="min(1100px, 100vw)" zIndex={1200} styles={{body:{overflow:"hidden",padding:16}}} title={<Space>{stack.length>1&&<Button type="text" aria-label="返回上一级详情" icon={<ArrowLeftOutlined/>} onClick={()=>setStack(s=>s.slice(0,-1))}/>}<span>{current?.type==="user"?"用户详情":"设备详情"}</span><span className="pisa-text-secondary pisa-mono">{current?.id}</span></Space>}>
 {stack.map((target,i)=><div className="pisa-detail-frame" key={identity(target)} style={{display:i===stack.length-1?"block":"none"}}>{target.type==="user"?<UserContent target={target}/>:<DeviceContent target={target}/>}</div>)}
 </Drawer></DetailContext.Provider>;
}