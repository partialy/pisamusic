import {InputNumber,Space,Typography} from "antd";
export default function ExtraDownloadsBenefitEditor({amount,onChange,count}:{amount:number|null;onChange:(v:number|null)=>void;count:number}){
 return <div className="pisa-panel p-3"><Space><Typography.Text>每人永久次数</Typography.Text><InputNumber min={1} max={100000000} precision={0} value={amount} onChange={onChange}/></Space><div>预计总量：{(count*(amount??0)).toLocaleString()} 次 · 自动写入流水</div></div>;
}
