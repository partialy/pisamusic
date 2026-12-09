import {createHash,createHmac,timingSafeEqual,randomUUID} from "node:crypto";
import type {GrantInput} from "./types";
import {BenefitError} from "./types";
import {getAdminJwtSecret} from "../../middleware/requireAdminJwt";
import {readInstallation} from "../../db/installationStore";
export const hashGrant=(input:GrantInput)=>createHash("sha256").update(JSON.stringify(input)).digest("hex");
const mac=(payload:string)=>createHmac("sha256",getAdminJwtSecret()).update("benefit-preview:"+payload).digest("base64url");
export async function makePreviewToken(input:GrantInput,operator:string,now=Date.now()){
 const requestId=randomUUID(),expiresAt=now+300000,installation=(await readInstallation())?.installation_id??"";
 const payload=Buffer.from(JSON.stringify({requestId,hash:hashGrant(input),operator,installation,expiresAt})).toString("base64url");
 return {requestId,previewToken:payload+"."+mac(payload),expiresAt};
}
export async function verifyPreviewToken(token:unknown,input:GrantInput,operator:string,requestId:string){
 try{
  if(typeof token!=="string"||token.length>2048)throw Error();
  const [payload,signature,...rest]=token.split(".");
  const a=Buffer.from(signature??""),b=Buffer.from(mac(payload??""));
  if(rest.length||a.length!==b.length||!timingSafeEqual(a,b))throw Error();
  const p=JSON.parse(Buffer.from(payload,"base64url").toString("utf8"));
  if(p.requestId!==requestId||p.hash!==hashGrant(input)||p.operator!==operator||p.installation!==((await readInstallation())?.installation_id??"")||p.expiresAt<=Date.now())throw Error();
 }catch{throw new BenefitError("预览已失效，请重新预览",409,"PREVIEW_EXPIRED");}
}
