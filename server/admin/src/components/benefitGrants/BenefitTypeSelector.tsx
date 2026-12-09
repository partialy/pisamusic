import {Checkbox} from "antd";
import type {GrantType} from "../../types/benefitGrants";
export default function BenefitTypeSelector({types,chosen,onChange,disabled}:{types:GrantType[];chosen:string[];onChange:(values:string[])=>void;disabled:boolean}){
 return <Checkbox.Group value={chosen} disabled={disabled} onChange={v=>onChange(v.map(String))} options={types.map(t=>({label:t.label+(t.enabled?"":"（预留）"),value:t.type,disabled:!t.enabled}))}/>;
}
