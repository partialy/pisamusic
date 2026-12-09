import {Button,DatePicker,InputNumber,Radio,Select,Space,Typography} from "antd";
import type {Dayjs} from "dayjs";
import type {VipTierConfig} from "../../../types/songDownloads";
type Props={tiers:VipTierConfig[];level:number;onLevel:(v:number)=>void;mode:"duration_days"|"expires_at";onMode:(v:"duration_days"|"expires_at")=>void;days:number|null;onDays:(v:number|null)=>void;expires:Dayjs|null;onExpires:(v:Dayjs|null)=>void};
export default function VipBenefitEditor(p:Props){return <div className="pisa-panel p-3 space-y-2">
 <Space wrap><Typography.Text>VIP 档位</Typography.Text><Select value={p.level} onChange={p.onLevel} style={{width:180}} options={p.tiers.map(t=>({value:t.level,label:t.level+"档（"+t.name+"）"}))}/></Space>
 <Radio.Group value={p.mode} onChange={e=>p.onMode(e.target.value)} options={[{value:"duration_days",label:"赠送时长"},{value:"expires_at",label:"指定到期时间"}]}/>
 <div>{p.mode==="duration_days"?<Space wrap><InputNumber min={1} max={36500} precision={0} value={p.days} onChange={p.onDays} addonAfter="天"/>{[7,30,90,365].map(d=><Button key={d} onClick={()=>p.onDays(d)}>{d}天</Button>)}</Space>:<DatePicker showTime value={p.expires} onChange={p.onExpires}/>}</div>
 <Typography.Text type="secondary">有效会员时长叠加、档位只升不降。</Typography.Text>
 </div>;}
