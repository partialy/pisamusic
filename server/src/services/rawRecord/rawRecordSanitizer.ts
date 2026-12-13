import type {RawField,RawValue} from "../../types/rawRecord";

export function sanitizeField(_name:string,value:unknown):Pick<RawField,"value"|"visibility"|"reason"|"valueEncoding">{
 if(value===null)return {value:null,visibility:"visible"};
 if(typeof value==="bigint")return {value:value.toString(),visibility:"visible",valueEncoding:"decimal-string"};
 if(typeof value==="number"&&!Number.isFinite(value))return {visibility:"hidden",reason:"无法安全序列化"};
 if(typeof value==="string"||typeof value==="number"||typeof value==="boolean")return {value:value as RawValue,visibility:"visible"};
 return {value:JSON.stringify(value),visibility:"visible"};
}
