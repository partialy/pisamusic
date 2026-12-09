import {useEffect,useState} from "react";
import {Alert,Button,Modal,Space,message} from "antd";
import {CrownOutlined} from "@ant-design/icons";
import AdminUserPicker from "../users/AdminUserPicker";
import {ModalTitle} from "../ui/ModalTitle";
import {MODAL_WIDTH,MODAL_BODY_SCROLL_CLASS} from "../../constants/theme";
import {batchAssignAdminUserVip} from "../../api/client";
import type {AdminUserListItem} from "../../types/config";
type Props={open:boolean;initialSelected:AdminUserListItem[];onClose:()=>void;onSuccess:()=>void};
export default function BatchVipModal({open,initialSelected,onClose,onSuccess}:Props){
 const [selected,setSelected]=useState<AdminUserListItem[]>([]),[loading,setLoading]=useState(false);
 const [confirm,context]=Modal.useModal();
 useEffect(()=>{if(open)setSelected(initialSelected);},[open,initialSelected]);
 function revoke(){confirm.confirm({title:"确认取消 "+selected.length+" 位用户的 VIP？",content:"将清除所选用户当前的 VIP 状态及有效期，不影响永久下载次数。",okText:"确认取消 VIP",okButtonProps:{danger:true},cancelText:"返回",onOk:async()=>{
 setLoading(true);try{const res=await batchAssignAdminUserVip({userIds:selected.map(u=>u.id),action:"revoke"});message.success("已取消 "+res.updatedCount+" 位用户的 VIP"+(res.skippedIds.length?"，跳过 "+res.skippedIds.length+" 位":""));onSuccess();onClose();}catch(e){message.error(e instanceof Error?e.message:"取消 VIP 失败");}finally{setLoading(false);}
 }});}
 return <>{context}<Modal open={open} centered width={MODAL_WIDTH.lg} title={<ModalTitle icon={<CrownOutlined/>} title="批量取消 VIP"/>} destroyOnClose maskClosable={!loading} onCancel={()=>{if(!loading)onClose();}} footer={<Space><Button disabled={loading} onClick={onClose}>返回</Button><Button danger type="primary" loading={loading} disabled={!selected.length||selected.length>500} onClick={revoke}>取消 VIP（{selected.length}人）</Button></Space>}>
 <div className={MODAL_BODY_SCROLL_CLASS}><Alert type="warning" showIcon message="账号管理操作，与正向权益发放分离。"/><AdminUserPicker selected={selected} maxSelection={500} onChange={setSelected}/></div>
 </Modal></>;
}
