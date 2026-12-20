
import { app, safeStorage } from "electron";
import { generateKeyPairSync, createPrivateKey, createPublicKey, randomUUID, sign } from "node:crypto";
import { existsSync, readFileSync, writeFileSync, renameSync, unlinkSync } from "node:fs";
import { join } from "node:path";

type SavedKey={installationId:string; encryptedPrivateKey:string; clientId?:string};
let cached: {installationId:string;privateKey:ReturnType<typeof createPrivateKey>;publicKey:string}|undefined;
function identityFilePath(){
  return join(app.getPath("userData"),"device-instance-v1.json");
}
function loadIdentity(){
  if(cached)return cached;
  // Electron safeStorage 的 OS 加密保护（并非 TPM 硬件证明）。不可用时不写明文私钥。
  if(!safeStorage.isEncryptionAvailable()|| (process.platform==="linux"&&safeStorage.getSelectedStorageBackend()==="basic_text"))return undefined;
  const path=identityFilePath();
  let installationId:string,privateKey:ReturnType<typeof createPrivateKey>;
  if(existsSync(path)){
    const saved=JSON.parse(readFileSync(path,"utf8")) as SavedKey;
    installationId=saved.installationId;
    if(!/^[a-f0-9-]{36}$/.test(installationId))throw Error("设备实例文件无效");
    privateKey=createPrivateKey(safeStorage.decryptString(Buffer.from(saved.encryptedPrivateKey,"base64")));
  }else{
    installationId=randomUUID();
    privateKey=generateKeyPairSync("ec",{namedCurve:"prime256v1"}).privateKey;
    const encryptedPrivateKey=safeStorage.encryptString(privateKey.export({format:"pem",type:"pkcs8"}).toString()).toString("base64");
    const temp=path+"."+randomUUID()+".tmp";
    writeFileSync(temp,JSON.stringify({installationId,encryptedPrivateKey}),{mode:0o600,flag:"wx"});
    renameSync(temp,path);
  }
  cached={installationId,privateKey,publicKey:createPublicKey(privateKey).export({format:"der",type:"spki"}).toString("base64")};
  return cached;
}
export function readPersistedDesktopClientId():string|undefined{
  try{
    const path=identityFilePath();
    if(!existsSync(path))return undefined;
    const saved=JSON.parse(readFileSync(path,"utf8")) as SavedKey;
    if(typeof saved.clientId==="string"&&saved.clientId.trim())return saved.clientId.trim();
  }catch{
    // 读取失败时回退至 SQLite 或重新生成。
  }
  return undefined;
}
export function savePersistedDesktopClientId(clientId:string):void{
  const normalized=clientId.trim();
  if(!normalized)return;
  const path=identityFilePath();
  if(!existsSync(path)){
    if(!loadIdentity()||!existsSync(path))return;
  }
  const temp=path+"."+randomUUID()+".tmp";
  try{
    const saved=JSON.parse(readFileSync(path,"utf8")) as SavedKey;
    if(saved.clientId===normalized)return;
    writeFileSync(temp,JSON.stringify({...saved,clientId:normalized}),{mode:0o600,flag:"wx"});
    renameSync(temp,path);
  }catch{
    try{if(existsSync(temp))unlinkSync(temp);}catch{}
  }
}
export function desktopIdentityFields(){
  const key=loadIdentity();
  return key?{installationId:key.installationId,identityPublicKey:key.publicKey}:{};
}
export function signDesktopIdentityChallenge(challenge:string){
  const key=loadIdentity();
  if(!key)throw Error("设备密钥不可用，请联系管理员");
  return {identityChallenge:challenge,identitySignature:sign("sha256",Buffer.from("pisa-device-proof-v1\n"+challenge),key.privateKey).toString("base64")};
}
