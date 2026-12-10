import type {RawField,RawValue} from "../../types/rawRecord";
// 自由文本可能包含凭据；无法确认安全时隐藏整个值。
const secretPattern=/(?:authorization|bearer\s|password|passwd|cookie|(?:access|refresh|device|auth|session)[_-]?token|\btoken\b|credential|secret|api[_-]?key|验证码|verification[_ -]?code|密码)/i;
const safeExtra=new Set(["certModel","display","release","packageName","screenWidthPx","screenHeightPx","densityDpi","cpuAbi","totalMemoryMB","cpus","installSource","installerPackageName","initiatingPackageName","originatingPackageName","cpu","cpuModel","cpuCores","cpuArch","memory","memoryTotal","totalMemory","ram","ramTotal","storage","storageTotal","totalStorage","screenWidth","screenHeight","screenDensity","screenResolution","manufacturer","brand","model","device","hardware","product","board","abi","abis","supportedAbis","isEmulator","isRooted","isDebug","locale","timezone","country","gpu","os","osVersion","appVersion","arch","platform","hostname","electronVersion","nodeVersion","chromeVersion","system","batteryLevel","networkType"]);
function safeJson(value:unknown,depth=0):unknown{
 if(depth>5) return undefined;
 if(value===null||typeof value==="number"||typeof value==="boolean")return value;
 if(typeof value==="string")return value.length<=4096&&!secretPattern.test(value)?value:undefined;
 if(Array.isArray(value)){if(value.length>100)return undefined;return value.map(v=>safeJson(v,depth+1)).filter(v=>v!==undefined);}
 if(typeof value==="object"&&value){const entries=Object.entries(value).filter(([k])=>safeExtra.has(k)).flatMap(([k,v])=>{const safe=safeJson(v,depth+1);return safe===undefined?[]:[[k,safe]]});return Object.fromEntries(entries);}
 return undefined;
}
export function sanitizeField(name:string,value:unknown):Pick<RawField,"value"|"visibility"|"reason"|"valueEncoding">{
 if(value===null)return {value:null,visibility:"visible"};
 if(name==="extra_info"){
  try{
   if(typeof value!=="string"||value.length>262144)throw Error();
   const parsed=JSON.parse(value);const safe=safeJson(parsed);
   if(safe===undefined||!parsed||typeof parsed!=="object"||Array.isArray(parsed))throw Error();
   if(JSON.stringify(parsed)===JSON.stringify(safe))return {value,visibility:"visible"};
   return {value:JSON.stringify(safe),visibility:"masked",reason:"扩展信息包含未分类或敏感子字段"};
  }catch{return {visibility:"hidden",reason:"扩展信息无法安全解析"};}
 }
 if(typeof value==="string"&&!(name==="purpose"&&value==="reset_password")&&(secretPattern.test(value)||/\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b/.test(value)||(name==="error_message"&&/\b\d{4,8}\b/.test(value))))return {visibility:"hidden",reason:"文本可能包含敏感凭据"};
 if(typeof value==="string"&&value.length>262144)return {visibility:"hidden",reason:"字段超出安全展示上限"};
 if(typeof value==="bigint")return {value:value.toString(),visibility:"visible",valueEncoding:"decimal-string"};
 if(typeof value==="number"&&!Number.isFinite(value))return {visibility:"hidden",reason:"无法安全序列化"};
 if(typeof value==="string"||typeof value==="number"||typeof value==="boolean")return {value:value as RawValue,visibility:"visible"};
 return {visibility:"hidden",reason:"不支持的字段值类型"};
}
