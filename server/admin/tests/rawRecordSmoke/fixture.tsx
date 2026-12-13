// 独立浏览器验收：只使用模拟记录和加密响应，所有 /api 请求均由 fixture 拦截。
import React,{useState} from "react";
import {createRoot} from "react-dom/client";
import {Button,ConfigProvider,theme} from "antd";
import {MemoryRouter,useNavigate} from "react-router-dom";
import UserManagementTab from "../../src/components/tabs/UserManagementTab";
import DevicesTab from "../../src/components/tabs/DevicesTab";
import VerificationCodesTab from "../../src/components/tabs/VerificationCodesTab";
import RawRecordTable from "../../src/components/table/RawRecordTable";
import RawRecordProvider from "../../src/components/rawRecord/RawRecordProvider";
import {DetailContext} from "../../src/components/detail/detailContext";
import {encrypt,randomFullKey} from "../../src/api/crypto";
import type {AdminUserListItem,DeviceInfo,DesktopDeviceInfo,VerificationCodeRecord} from "../../src/types/config";
import type {RawEntity,RawRecord} from "../../src/types/rawRecord";
import "../../src/index.css";
const events:string[]=[];const requests:string[]=[];
Object.assign(window,{smoke:{events,requests}});
const user=(id:string,nickname:string):AdminUserListItem=>({id,nickname,username:id,email:id+"@example.test",avatar:"",avatarKey:"default",avatarUrl:"",vipEnabled:false,vip:false,vipExpiresAt:null,syncVersion:0,createdAt:1,updatedAt:1,lastLoginAt:null,accountStatus:"active",banExpiresAt:null,stats:{favoriteSongs:0,favoritePlaylists:0,userPlaylists:0}});
const users=[user("user-a","测试用户甲"),user("user-b","测试用户乙")];
const common={id:"same-device",fingerprint:"demo-fingerprint",deviceName:"测试设备",osVersion:"16",appVersion:"3.1.0",locked:false,lockEndTime:null,firstSeenAt:1,lastActiveAt:1,firstSeenIp:null,lastSeenIp:null,extraInfo:{}};
const android:DeviceInfo[]=[{...common,brand:"Test",model:"Android",sdkVersion:36,appVersionCode:100,lastCountryCode:null,lastTimezone:null,lastLocale:null}];
const desktop:DesktopDeviceInfo[]=[{...common,hostname:"Demo-PC",osName:"Windows",platform:"win32",arch:"x64",locked:true}];
const codes:VerificationCodeRecord[]=[{id:"verification-a",channel:"email",target:"demo@example.test",purpose:"login",code:"",userId:"user-a",user:null,deviceId:"same-device",clientIp:"198.51.100.1",userAgent:"Demo",status:"expired",errorMessage:"",createdAt:1,expiresAt:2,verifiedAt:null}];
const tables:Partial<Record<RawEntity,string>>={user:"users","android-device":"device_info","desktop-device":"desktop_device_info","verification-code":"verification_code_records","cloud-track":"cloud_music_tracks"};
const nativeFetch=window.fetch.bind(window);
window.fetch=async(input,init)=>{
 const url=new URL(typeof input==="string"?input:input instanceof URL?input.href:input.url,location.href);
 if(!url.pathname.startsWith("/api/"))return nativeFetch(input,init);
 requests.push(url.pathname);let data:unknown,status=200;
 if(url.pathname.includes("/raw-records/")){
  const [entity,id]=url.pathname.split("/").slice(-2) as [RawEntity,string];
  if(id==="user-a")await new Promise(resolve=>setTimeout(resolve,180));
  const snapshot:RawRecord={entity,table:tables[entity]??"unknown",id,primaryKey:entity==="cloud-track"?"uuid":"id",dialect:"sqlite",queriedAt:Date.now(),fields:[
   {name:entity==="cloud-track"?"uuid":"id",label:"记录 ID",type:"TEXT",visibility:"visible",value:id},
   {name:"empty",label:"空字符串",type:"TEXT",visibility:"visible",value:""},
   {name:"nullable",label:"空值",type:"TEXT",visibility:"visible",value:null},
   {name:entity==="verification-code"?"code":"password_hash",label:"敏感字段",type:"TEXT",visibility:"hidden",reason:"敏感字段，禁止返回"},
   {name:"sync_version",label:"同步版本",type:"INTEGER",visibility:"visible",value:0}
  ]};data=snapshot;
 }else if(url.pathname==="/api/admin/verification-codes"){data={list:codes,total:1,offset:0,limit:20,hasMore:false};}
 else if(url.pathname==="/api/admin/users/default-avatar"){data={avatarUrl:""};}
 else {status=404;data=null;}
 const key=randomFullKey();
 return new Response(JSON.stringify({isEnc:true,encData:await encrypt(key,JSON.stringify({code:status===200?0:status,msg:status===200?"查询成功":"不存在",success:status===200,data}))}),{status,headers:{"Content-Type":"application/json","x-pm-random":key}});
};
function Fixture(){
 const [dark,setDark]=useState(false),[page,setPage]=useState("users"),[selected,setSelected]=useState<AdminUserListItem[]>([]),[offset,setOffset]=useState(0);
 const [mode,setMode]=useState<"android"|"desktop">("android");
 const navigate=useNavigate();
 const go=(next:string)=>{setPage(next);navigate("/"+next);};
 return <ConfigProvider theme={{algorithm:dark?theme.darkAlgorithm:theme.defaultAlgorithm,token:{colorPrimary:"#2196f3"}}}>
 <DetailContext.Provider value={target=>events.push("detail:"+target.type+":"+target.id)}>
 <RawRecordProvider><div className={dark?"dark":""} style={{padding:16,background:dark?"#141414":"#fff",minHeight:"100vh"}}>
 <div style={{marginBottom:16,display:"flex",gap:8}}>
 <Button onClick={()=>go("users")}>测试用户页</Button><Button onClick={()=>go("devices")}>测试设备页</Button><Button onClick={()=>go("codes")}>测试验证码页</Button><Button onClick={()=>go("cloud")}>测试通用表格</Button><Button onClick={()=>setDark(v=>!v)}>切换测试主题</Button>
 </div>
 {page==="users"&&<UserManagementTab users={users} total={40} offset={offset} limit={20} filter={{}} loading={false} deletingId={null} selectedUsers={selected} themeColor="#2196f3" onSelectionChange={setSelected} onFilterChange={()=>{}} onPageChange={setOffset} onRefresh={()=>{}} onView={r=>events.push("view:"+r.id)} onEdit={r=>events.push("edit:"+r.id)} onChangeRestriction={r=>events.push("restriction:"+r.id)} onDelete={async r=>{events.push("delete:"+r.id);}} onMessage={r=>events.push("message:"+r.id)} onBatchVip={()=>{}} onBatchBenefit={()=>{}} onBenefit={r=>events.push("benefit:"+r.id)}/>}
 {page==="devices"&&<DevicesTab deviceMode={mode} devices={mode==="android"?android:desktop} totalDevices={1} deviceOffset={0} deviceLimit={20} deviceFilter={{}} deviceLoading={false} themeColor="#2196f3" onModeChange={setMode} onFilterChange={()=>{}} onPageChange={()=>{}} onRefreshDevices={()=>{}} onSelectDevice={r=>events.push("device:"+r?.id)} onLockDevice={async(id,locked)=>{events.push("lock:"+mode+":"+id+":"+locked);}} onDeleteDevice={async id=>{events.push("delete:"+mode+":"+id);}} onMessage={r=>events.push("message:"+r.id)}/>}
 {page==="cloud"&&<RawRecordTable rawEntity="cloud-track" rowKey="uuid" dataSource={[{uuid:"cloud-1",title:"测试曲目"}]} columns={[{title:"歌名",dataIndex:"title"}]} rawActions={r=>[{key:"detail",label:"查看详情",run:()=>events.push("cloud:"+r.uuid)}]}/> }
 {page==="codes"&&<VerificationCodesTab themeColor="#2196f3"/>}
 </div></RawRecordProvider></DetailContext.Provider></ConfigProvider>;
}
createRoot(document.getElementById("root")!).render(<MemoryRouter><Fixture/></MemoryRouter>);
