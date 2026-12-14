import { createCipheriv, createDecipheriv, createHash, publicEncrypt, constants, randomInt } from "node:crypto";
import { freemem, platform, arch } from "node:os";
import type { ConceptVipAccount } from "../account/store";
import { successfulData } from "../api/response";
import { accountDeviceStore, type KgAccountSource, type KgAccountDevice } from "../../music/native/accountDeviceStore";
import { kgMid, KG_PROFILE, KL_PROFILE } from "../../music/native/protocol";

// Public protocol key from the MIT KG upstream (KG-LITE). Not a server secret.
const publicKey = "-----BEGIN PUBLIC KEY-----\nMIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB\n-----END PUBLIC KEY-----";
const kgPublicKey = "-----BEGIN PUBLIC KEY-----\nMIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB\n-----END PUBLIC KEY-----";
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
export function registrationRequest(account:ConceptVipAccount,facts:RegistrationFacts,now:number,key:string,source:KgAccountSource="kg-lite") {
  const profile=source==="kg"?KG_PROFILE:KL_PROFILE;
  if(account.dfid)throw new Error("设备已绑定");
  const guid=account.extraCookieFields?.KUGOU_API_GUID,mid=account.extraCookieFields?.KUGOU_API_MID||account.mid;
  if(!guid||!mid||facts.uuid!==guid)throw new Error("本地设备信息不完整");
  if(!/^[a-z0-9]{6}$/.test(key))throw new Error("无效的协议会话");
  const body=encryptRegistration(JSON.stringify(facts),key);
  const p=publicEncrypt({key:source==="kg"?kgPublicKey:publicKey,padding:constants.RSA_PKCS1_PADDING},Buffer.from(JSON.stringify({aes:key,uid:account.userid,token:account.token}))).toString("hex");
  const params:Record<string,string>={dfid:"-",mid,uuid:"-",appid:String(profile.appid),clientver:String(profile.clientver),clienttime:String(Math.floor(now/1000)),userid:account.userid,token:account.token,part:"1",platid:"1",p};
  const salt=profile.salt;
  const canonical=Object.keys(params).sort().map(k=>k+"="+params[k]).join("");
  const url=new URL("https://userservice.kugou.com/risk/v3/r_register_dev");
  for(const [k,v] of Object.entries({...params,signature:md5(salt+canonical+body+salt)}))url.searchParams.set(k,v);
  return {url,body,headers:{"content-type":"application/octet-stream",dfid:"-",mid,clienttime:params.clienttime,"cache-control":"no-store"}};
}
async function registerUnbound(account:ConceptVipAccount,fetcher:typeof fetch=fetch,signal?:AbortSignal,source:KgAccountSource="kg-lite"):Promise<string> {
  if(account.dfid)return account.dfid;
  const guid=account.extraCookieFields?.KUGOU_API_GUID;
  if(!guid)throw new Error("设备信息缺失，请重新登录");
  const alphabet="abcdefghijklmnopqrstuvwxyz0123456789";
  const key=Array.from({length:6},()=>alphabet[randomInt(alphabet.length)]).join("");
  try{
    const request=registrationRequest(account,desktopFacts(guid),Date.now(),key,source);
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

export async function registerKgAccountBinding(source:KgAccountSource,uid:string,token:string,device:KgAccountDevice,fetcher:typeof fetch=fetch,signal?:AbortSignal):Promise<KgAccountDevice> {
  const register=(d:KgAccountDevice)=>registerUnbound({userid:uid,token,nickname:"",autoCheckinEnabled:false,credentialRevision:"registration",mid:d.mid,extraCookieFields:{KUGOU_API_GUID:d.guid,KUGOU_API_MID:d.mid}},fetcher,signal,source);
  const store=accountDeviceStore();
  if(store){
    if(source==="kg"&&!store.find(source,uid)){
      const {getUserCookie}=await import("../../cookie/cookieService");
      const {parseCookieHeader}=await import("../../cookie/cookieStore");
      const old=parseCookieHeader(getUserCookie("kg"));
      const guid=old.get("KUGOU_API_GUID")||old.get("uuid"),mid=old.get("KUGOU_API_MID")||old.get("mid")||old.get("kg_mid"),dfid=old.get("dfid")||old.get("kg_dfid");
      if(old.get("userid")===uid&&old.get("KUGOU_API_PLATFORM")!=="lite"&&guid&&mid&&validDfid(dfid))store.adopt(source,uid,{guid,mid,dfid});
    }
    if(source==="kg-lite"&&!store.find(source,uid)){
      const {readAccounts}=await import("../account/store");
      readAccounts("auto"); readAccounts("personal");
    }
    return store.resolve(source,uid,device,register);
  }
  if(validDfid(device.dfid))return device;
  return {...device,dfid:await register(device)};
}
export async function requestDeviceRegistration(account:ConceptVipAccount,fetcher:typeof fetch=fetch,signal?:AbortSignal):Promise<string> {
  const guid=account.extraCookieFields?.KUGOU_API_GUID;
  if(!guid)throw Error("Missing local device identity");
  const mid=account.extraCookieFields?.KUGOU_API_MID??account.mid??kgMid(guid);
  const result=await registerKgAccountBinding("kg-lite",account.userid,account.token,{guid,mid,dfid:account.dfid},fetcher,signal);
  return result.dfid!;
}
