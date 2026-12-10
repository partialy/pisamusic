import {useState} from "react";
import {Button,Input,Table,Tag,Typography} from "antd";
import {CopyOutlined} from "@ant-design/icons";
import type {RawField} from "../../types/rawRecord";
import {formatTimestampFull} from "../../utils/date";
import {copyRowValue} from "../../hooks/useRowContextMenu";
function rawText(f:RawField){return f.value===null?"NULL":f.value===""?'""':String(f.value??"");}
function Value({field:f}:{field:RawField}){
 if(f.visibility==="hidden")return <><Tag>安全隐藏</Tag><Typography.Text type="secondary">{f.reason}</Typography.Text></>;
 const text=rawText(f);
 const time=typeof f.value==="number"&&f.value>0&&(/_at$|^lock_end_time$/.test(f.name))?formatTimestampFull(f.value)+"（本地时间）":undefined;
 let preview:string|undefined;
 if(f.name==="extra_info"&&typeof f.value==="string"){try{preview=JSON.stringify(JSON.parse(f.value),null,2);}catch{}}
 return <div className="pisa-raw-value">
 {f.visibility==="masked"&&<Tag color="orange">已脱敏</Tag>}
 {f.valueEncoding&&<Tag>精确数字字符串</Tag>}
 {text.length>180?<details><summary>{text.slice(0,120)}…（展开）</summary><pre>{text}</pre></details>:<span className="pisa-mono">{text}</span>}
 {(f.displayValue||time)&&<div className="pisa-text-tertiary">{f.displayValue||time}</div>}
 {preview&&<details><summary>格式化 JSON</summary><pre>{preview}</pre></details>}
 {f.reason&&<div className="pisa-text-tertiary">{f.reason}</div>}
 </div>;
}
export default function RawRecordFieldTable({fields}:{fields:RawField[]}){
 const [search,setSearch]=useState("");
 const key=search.trim().toLowerCase();
 const rows=fields.filter(f=>[f.name,f.label,f.visibility!=="hidden"?rawText(f):"",f.displayValue??""].some(s=>s.toLowerCase().includes(key)));
 return <><Input.Search allowClear value={search} onChange={e=>setSearch(e.target.value)} placeholder="搜索字段名、中文含义或字段值"/><div className="pisa-text-tertiary" style={{marginBlock:8}}>共 {rows.length} / {fields.length} 个字段</div>
 <Table<RawField> rowKey="name" size="small" bordered pagination={false} dataSource={rows} scroll={{x:560}} columns={[
 {title:"字段",width:210,render:(_,f)=><><div>{f.label}</div><div className="pisa-mono pisa-text-secondary">{f.name}</div><Typography.Text type="secondary">{f.type}</Typography.Text></>},
 {title:"原始值",render:(_,f)=><Value field={f}/>},
 {title:"操作",width:64,align:"center",render:(_,f)=>f.visibility==="hidden"?null:<Button type="link" size="small" aria-label={"复制 "+f.label} icon={<CopyOutlined/>} onClick={()=>copyRowValue(f.value===null?"null":String(f.value??""))}/>}
 ]}/></>;
}
