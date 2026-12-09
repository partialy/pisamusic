import {useEffect,useRef,useState} from "react";
import {Alert,Button,Input,Modal,Space,Typography,message} from "antd";
import {GiftOutlined} from "@ant-design/icons";
import dayjs from "dayjs";
import AdminUserPicker from "../users/AdminUserPicker";
import {ModalTitle} from "../ui/ModalTitle";
import {MODAL_WIDTH,MODAL_BODY_SCROLL_CLASS} from "../../constants/theme";
import {fetchTierPolicies} from "../../api/songDownloads";
import {fetchGrantTypes,previewGrant,submitGrant,BenefitApiError} from "../../api/benefitGrants";
import type {AdminUserListItem} from "../../types/config";
import type {VipTierConfig} from "../../types/songDownloads";
import type {Benefit,GrantInput,GrantPreview,GrantType} from "../../types/benefitGrants";
import BenefitGrantPreview from "./BenefitGrantPreview";
import BenefitTypeSelector from "./BenefitTypeSelector";
import VipBenefitEditor from "./editors/VipBenefitEditor";
import ExtraDownloadsBenefitEditor from "./editors/ExtraDownloadsBenefitEditor";
type Props={open:boolean;initialSelected:AdminUserListItem[];onClose:()=>void;onCreated:(id:string)=>void};
export default function BatchBenefitModal({open,initialSelected,onClose,onCreated}:Props){
 const [selected,setSelected]=useState<AdminUserListItem[]>([]);
 const [types,setTypes]=useState<GrantType[]>([]),[tiers,setTiers]=useState<VipTierConfig[]>([]);
 const [chosen,setChosen]=useState<string[]>(["vip"]),[level,setLevel]=useState(1),[mode,setMode]=useState<"duration_days"|"expires_at">("duration_days"),[days,setDays]=useState<number|null>(30),[expires,setExpires]=useState<dayjs.Dayjs|null>(null),[amount,setAmount]=useState<number|null>(100),[remark,setRemark]=useState("");
 const [preview,setPreview]=useState<{input:GrantInput;value:GrantPreview;requestId:string}|null>(null),[loading,setLoading]=useState(false),[error,setError]=useState("");
 const busy=useRef(false),uncertain=useRef(false);
 useEffect(()=>{if(!open)return;let alive=true;setSelected(initialSelected);setChosen(["vip"]);setLevel(1);setMode("duration_days");setDays(30);setExpires(null);setAmount(100);setRemark("");setPreview(null);setError("");uncertain.current=false;
 Promise.all([fetchGrantTypes(),fetchTierPolicies()]).then(([t,p])=>{if(alive){setTypes(t);setTiers(p.vipTiers);if(p.vipTiers.length)setLevel(p.vipTiers[0].level);}}).catch(e=>{if(alive)setError(e.message);});return()=>{alive=false;};},[open,initialSelected]);
 function edit(){if(!busy.current&&!uncertain.current){setPreview(null);setError("");}}
 function input():GrantInput{
 const benefits:Benefit[]=[];
 if(chosen.includes("vip")){if(!tiers.some(t=>t.level===level))throw Error("请选择有效 VIP 档位");if(mode==="duration_days"){if(!days||!Number.isInteger(days)||days>36500||days<1)throw Error("请输入有效赠送天数");benefits.push({type:"vip",vipLevel:level,mode,durationDays:days});}else{if(!expires||expires.valueOf()<=Date.now())throw Error("请选择未来到期时间");benefits.push({type:"vip",vipLevel:level,mode,expiresAt:expires.valueOf()});}}
 if(chosen.includes("extra_downloads")){if(!amount||!Number.isInteger(amount)||amount<1||amount>100000000)throw Error("请输入有效发放次数");benefits.push({type:"extra_downloads",amount});}
 if(!selected.length||selected.length>500||!benefits.length||!remark.trim()||remark.trim().length>200)throw Error("请选择 1～500 位用户、至少一种权益并填写发放原因");
 return {userIds:selected.map(x=>x.id),benefits,remark:remark.trim()};
 }
 async function submit(){if(busy.current)return;busy.current=true;setLoading(true);setError("");
 try{if(preview){uncertain.current=true;const row=await submitGrant({...preview.input,requestId:preview.requestId,previewToken:preview.value.previewToken});uncertain.current=false;message.success("权益发放任务已创建");onCreated(row.id);}else{const data=input();const value=await previewGrant(data);setPreview({input:data,value,requestId:value.requestId});}}
 catch(e){if(e instanceof BenefitApiError&&(e.status===400||e.status===409))uncertain.current=false;setError(e instanceof Error?e.message:"操作失败");}finally{busy.current=false;setLoading(false);}}
 const disabled=loading||!!preview;
 return <Modal open={open} centered width={MODAL_WIDTH.lg} title={<ModalTitle icon={<GiftOutlined/>} title="批量权益"/>} destroyOnClose maskClosable={!loading&&!uncertain.current} closable={!loading&&!uncertain.current} onCancel={()=>{if(!busy.current&&!uncertain.current)onClose();}} footer={<Space><Button disabled={loading||uncertain.current} onClick={()=>preview?edit():onClose()}>{preview?"返回修改":"取消"}</Button><Button type="primary" loading={loading} disabled={!types.length} onClick={()=>void submit()}>{preview?uncertain.current?"重试同一提交":"确认发放":"预览发放"}</Button></Space>}>
 <div className={MODAL_BODY_SCROLL_CLASS}>{error&&<Alert type="error" showIcon message={error} description={uncertain.current?"提交结果可能未知，请重试同一操作；服务端会返回已创建的批次，不重复发放。":undefined}/>}
 {preview?<BenefitGrantPreview input={preview.input} preview={preview.value}/>:<>
 <Typography.Text strong>1. 选择目标用户（{selected.length}/500）</Typography.Text>
 <AdminUserPicker selected={selected} maxSelection={500} onChange={setSelected}/>
 <Typography.Text strong>2. 配置权益</Typography.Text>
 <BenefitTypeSelector types={types} chosen={chosen} onChange={setChosen} disabled={disabled}/>
 {chosen.includes("vip")&&<VipBenefitEditor tiers={tiers} level={level} onLevel={setLevel} mode={mode} onMode={setMode} days={days} onDays={setDays} expires={expires} onExpires={setExpires}/>}
 {chosen.includes("extra_downloads")&&<ExtraDownloadsBenefitEditor amount={amount} onChange={setAmount} count={selected.length}/>}
 <Typography.Text strong>3. 发放原因（必填）</Typography.Text><Input.TextArea maxLength={200} showCount value={remark} onChange={e=>setRemark(e.target.value)} placeholder="活动奖励、补偿等"/>
 </>}</div></Modal>;
}
