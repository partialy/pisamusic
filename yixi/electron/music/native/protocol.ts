import { createHash, createCipheriv, createDecipheriv, publicEncrypt, constants, randomBytes, randomInt } from "node:crypto";
import { inflateSync } from "node:zlib";
import { LITE_ANDROID_SALT, LITE_APPID, LITE_CLIENT_VERSION } from "../../conceptVip/api/liteCrypto";

// Protocol constants from the MIT-licensed KG/WY upstream reference; never include account credentials.
const KG_SALT="OIlwieks28dk2k092lksi2UIkp";
export const KG_APP_ID=1005, KG_VERSION=20489;
export type KgProtocolProfile = { source: "kg" | "kg-lite"; appid: number | string; clientver: number | string; salt: string; isLite: boolean };
export const KG_PROFILE: KgProtocolProfile = { source: "kg", appid: KG_APP_ID, clientver: KG_VERSION, salt: KG_SALT, isLite: false };
export const KL_PROFILE: KgProtocolProfile = { source: "kg-lite", appid: Number(LITE_APPID), clientver: Number(LITE_CLIENT_VERSION), salt: LITE_ANDROID_SALT, isLite: true };
const KG_RSA="-----BEGIN PUBLIC KEY-----\nMIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB\n-----END PUBLIC KEY-----";
const WY_RSA="-----BEGIN PUBLIC KEY-----\nMIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB\n-----END PUBLIC KEY-----";
export const md5=(value:string|Buffer)=>createHash("md5").update(value).digest("hex");
export const kgMid=(guid:string)=>BigInt("0x"+md5(guid)).toString();
export const kgSign=(params:Record<string,unknown>,body:string|Buffer="",salt=KG_SALT)=>{
 const s=Object.keys(params).filter(k=>k!=="signature").sort().map(k=>k+"="+(typeof params[k]==="object"?JSON.stringify(params[k]):String(params[k]))).join("");
 return createHash("md5").update(salt+s).update(body).update(salt).digest("hex");
};
export const kgParamsKey=(data:string|number)=>md5(KG_APP_ID+KG_SALT+KG_VERSION+data);
export const kgCloudKey=(hash:string)=>md5("musicclound"+hash.toLowerCase()+"20026ebd1ac3134c880bda6a2194537843caa0162e2e7");
const randomText=(n:number,alphabet="abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")=>Array.from({length:n},()=>alphabet[randomInt(alphabet.length)]).join("");
function aes(value:string|Buffer,key:string,iv:string|null):Buffer{
 const cipher=createCipheriv(iv===null?"aes-128-ecb":"aes-128-cbc",Buffer.from(key),iv===null?null:Buffer.from(iv));
 return Buffer.concat([cipher.update(value),cipher.final()]);
}
export function kgCloudEncrypt(data:unknown,key=randomText(6,"abcdefghijklmnopqrstuvwxyz0123456789")){
 const digest=md5(key);return {key,body:aes(JSON.stringify(data),digest.slice(0,16),digest.slice(16))};
}
export function kgCloudDecrypt(body:Buffer,key:string){
 const digest=md5(key),cipher=createDecipheriv("aes-128-cbc",Buffer.from(digest.slice(0,16)),Buffer.from(digest.slice(16)));
 return JSON.parse(Buffer.concat([cipher.update(body),cipher.final()]).toString("utf8"));
}
export const kgCloudRsa=(key:string,uid:string,token:string)=>publicEncrypt({key:KG_RSA,padding:constants.RSA_PKCS1_PADDING},Buffer.from(JSON.stringify({aes:key,uid,token}))).toString("hex").toUpperCase();
export function wyEapi(uri:string,data:unknown){
 const text=JSON.stringify(data),digest=md5("nobody"+uri+"use"+text+"md5forencrypt");
 return {params:aes(uri+"-36cd479b6b5-"+text+"-36cd479b6b5-"+digest,"e82ckenh8dichen8",null).toString("hex").toUpperCase()};
}
export function wyWeapi(data:unknown,key=randomText(16)){
 const iv="0102030405060708",first=aes(JSON.stringify(data),"0CoJUm6Qyw8W8jud",iv).toString("base64");
 const block=Buffer.alloc(128),reverse=Buffer.from(key.split("").reverse().join(""));
 reverse.copy(block,128-reverse.length);
 return {params:aes(first,key,iv).toString("base64"),encSecKey:publicEncrypt({key:WY_RSA,padding:constants.RSA_NO_PADDING},block).toString("hex")};
}
export function decodeKrc(encoded:string):string{
 const bytes=Buffer.from(encoded,"base64");
 if(bytes.length<5||bytes.subarray(0,4).toString()!=="krc1"||bytes.length>4*1024*1024)throw new Error("无效 KRC");
 const key=[64,71,97,119,94,50,116,71,81,54,49,45,206,210,110,105],data=Buffer.from(bytes.subarray(4));
 for(let i=0;i<data.length;i++)data[i]^=key[i%16];
 return inflateSync(data,{maxOutputLength:4*1024*1024}).toString("utf8");
}
export const newDeviceId=()=>randomBytes(16).toString("hex");
