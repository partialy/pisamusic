import {Alert,Descriptions} from "antd";
import type {Benefit,GrantInput,GrantPreview} from "../../types/benefitGrants";
import {formatTimestamp} from "../../utils/date";
export function benefitLabel(b:Benefit){return b.type==="extra_downloads"?"每人 +"+b.amount+" 次": "VIP "+b.vipLevel+"档 · "+(b.mode==="duration_days"?"+"+b.durationDays+"天":formatTimestamp(b.expiresAt));}
export default function BenefitGrantPreview({input,preview}:{input:GrantInput;preview:GrantPreview}){
 return <div className="space-y-2"><Descriptions bordered size="small" column={1} items={[
 {key:"users",label:"目标人数",children:preview.totalCount},{key:"eligible",label:"当前有效用户",children:preview.eligibleCount},
 {key:"benefits",label:"发放内容",children:input.benefits.map(benefitLabel).join("；")},
 {key:"amount",label:"预计永久次数",children:preview.summary.extraDownloadTotal},
 {key:"remark",label:"原因",children:input.remark}
 ]}/>{preview.missingCount>0&&<Alert type="warning" showIcon message={preview.missingCount+" 位用户已不存在，将记录失败"} description={preview.missingIds.join("、")}/>}<Alert type="info" message="预览不发放权益；实际结果以任务执行时账号状态为准。"/></div>;
}
