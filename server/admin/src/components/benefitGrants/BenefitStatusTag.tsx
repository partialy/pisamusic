import {Tag} from "antd";
export const grantStatus:Record<string,{label:string;color:string}>={pending:{label:"等待执行",color:"default"},running:{label:"执行中",color:"processing"},succeeded:{label:"成功",color:"success"},partial_failed:{label:"部分失败",color:"warning"},failed:{label:"失败",color:"error"}};
export const isActiveGrant=(status:string)=>status==="pending"||status==="running";
export default function BenefitStatusTag({status}:{status:string}){const s=grantStatus[status];return <Tag color={s?.color??"default"}>{s?.label??"未知状态"}</Tag>;}
