import type {RawRecord} from "../../types/rawRecord";
export function safeRawJson(data:RawRecord){
 return JSON.stringify(Object.fromEntries(data.fields.map(f=>[f.name,f.visibility==="hidden"?"[安全隐藏]":f.value])),null,2);
}
export default function RawRecordJsonView({data}:{data:RawRecord}){
 return <pre className="pisa-raw-json">{safeRawJson(data)}</pre>;
}
