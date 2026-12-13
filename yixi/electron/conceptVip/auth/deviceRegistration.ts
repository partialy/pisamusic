import { createCipheriv, createDecipheriv, createHash, publicEncrypt, constants, randomInt } from "node:crypto";
import { freemem, platform, arch } from "node:os";
import type { ConceptVipAccount } from "../account/store";
import { successfulData } from "../api/response";

// Public protocol key from the MIT KG upstream (KG-LITE). Not a server secret.
const publicKey = "-----BEGIN PUBLIC KEY-----\nMIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB\n-----END PUBLIC KEY-----";
const md5 = (text:string)=>createHash("md5").update(text,"utf8").digest("hex");
const validDfid=(value:unknown):value is string=>typeof value==="string" && /^[a-zA-Z0-9_-]{8,64}$/.test(value) && !["undefined","null"].includes(value);
export type RegistrationFacts={uuid:string;availableRamSize:number;device:string};
export function desktopFacts(guid:string):RegistrationFacts {
  // Do not read IMEI, serial, MAC, or fabricate Android sensor/phone properties.
  return {uuid:guid,availableRamSize:freemem(),device:platform()+"-"+arch()};
}
export function encryptRegistration(plain:string,key:string):string {
  const hash=md5(key);
  const cipher=createCipheriv("aes-128-cbc",Buffer.from(hash.slice(0,16)),Buffer.from(hash.slice(16)));
  return Buffer.concat([cipher.update(plain,"utf8"),cipher.final()]).toString("base64");
}
export function decryptRegistration(payload:Uint8Array,key:string):unknown {
  const hash=md5(key);
  const decipher=createDecipheriv("aes-128-cbc",Buffer.from(hash.slice(0,16)),Buffer.from(hash.slice(16)));
  return JSON.parse(Buffer.concat([decipher.update(payload),decipher.final()]).toString("utf8"));
}
export function registrationRequest(account:ConceptVipAccount,facts:RegistrationFacts,now:number,key:string) {
  if(account.dfid)throw new Error("设备已绑定");
  const guid=account.extraCookieFields?.KUGOU_API_GUID,mid=account.extraCookieFields?.KUGOU_API_MID||account.mid;
  if(!guid||!mid||facts.uuid!==guid)throw new Error("本地设备信息不完整");
  if(!/^[a-z0-9]{6}$/.test(key))throw new Error("无效的协议会话");
  const body=encryptRegistration(JSON.stringify(facts),key);
  const p=publicEncrypt({key:publicKey,padding:constants.RSA_PKCS1_PADDING},Buffer.from(JSON.stringify({aes:key,uid:account.userid,token:account.token}))).toString("hex");
  const params:Record<string,string>={dfid:"-",mid,uuid:"-",appid:"3116",clientver:"11440",clienttime:String(Math.floor(now/1000)),userid:account.userid,token:account.token,part:"1",platid:"1",p};
  const salt="LnT6xpN3khm36zse0QzvmgTZ3waWdRSA";
  const canonical=Object.keys(params).sort().map(k=>k+"="+params[k]).join("");
  const url=new URL("https://userservice.kugou.com/risk/v3/r_register_dev");
  for(const [k,v] of Object.entries({...params,signature:md5(salt+canonical+body+salt)}))url.searchParams.set(k,v);
  return {url,body,headers:{"content-type":"application/octet-stream",dfid:"-",mid,clienttime:params.clienttime,"cache-control":"no-store"}};
}
export async function requestDeviceRegistration(account:ConceptVipAccount,fetcher:typeof fetch=fetch,signal?:AbortSignal):Promise<string> {
  if(account.dfid)return account.dfid;
  const guid=account.extraCookieFields?.KUGOU_API_GUID;
  if(!guid)throw new Error("设备信息缺失，请重新登录");
  const alphabet="abcdefghijklmnopqrstuvwxyz0123456789";
  const key=Array.from({length:6},()=>alphabet[randomInt(alphabet.length)]).join("");
  try{
    const request=registrationRequest(account,desktopFacts(guid),Date.now(),key);
    const timeout=AbortSignal.timeout(15000);
    const response=await fetcher(request.url,{method:"POST",body:request.body,headers:request.headers,redirect:"error",cache:"no-store",signal:signal?AbortSignal.any([signal,timeout]):timeout});
    if(!response.ok||!response.body)throw new Error("registration failed");
    const reader=response.body.getReader(); const chunks:Uint8Array[]=[];let size=0;
    try{
      for(;;){const {done,value}=await reader.read();if(done)break;size+=value.byteLength;if(size>512*1024)throw new Error("response too large");chunks.push(value);}
    }finally{await reader.cancel().catch(()=>{});reader.releaseLock();}
    const dfid=successfulData(decryptRegistration(Buffer.concat(chunks),key))?.dfid;
    if(!validDfid(dfid))throw new Error("missing dfid");
    return dfid;
  }catch{signal?.throwIfAborted();throw new Error("设备注册未确认，请稍后手动重试");}
}
