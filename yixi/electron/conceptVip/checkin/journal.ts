import { createHash,randomUUID } from "node:crypto";
import { existsSync,readFileSync,openSync,writeFileSync,fsyncSync,closeSync,renameSync,unlinkSync,mkdirSync } from "node:fs";
import { join } from "node:path";
import type { ClaimAttempt,ClaimJournal } from "./coordinator";

/** Local metadata only. Exclusive creation prevents duplicate reservation across process restarts. */
export class FileClaimJournal implements ClaimJournal{
  private readonly directory:string;
  constructor(directory:string){this.directory=directory;mkdirSync(directory,{recursive:true});}
  private path(userid:string,day:string){
    if(!/^[1-9]\d{0,29}$/.test(userid)||!/^\d{4}-\d{2}-\d{2}$/.test(day))throw Error("领取记录标识无效");
    return join(this.directory,createHash("sha256").update(userid).digest("hex")+"-"+day+".json");
  }
  read(userid:string,day:string):ClaimAttempt|undefined{
    const path=this.path(userid,day);
    let raw:string;
    try{raw=readFileSync(path,"utf8");}catch(e){if((e as NodeJS.ErrnoException).code==="ENOENT")return;throw e;}
    const a=JSON.parse(raw) as ClaimAttempt;
    if(!a||a.userid!==userid||a.day!==day||!Number.isSafeInteger(a.reservedAt)||a.reservedAt<=0||!["pending","confirmed"].includes(a.state))throw Error("领取记录损坏，禁止重复请求");
    return {userid,day,reservedAt:a.reservedAt,state:a.state};
  }
  reserve(attempt:ClaimAttempt){
    const path=this.path(attempt.userid,attempt.day);
    let fd:number;
    try{fd=openSync(path,"wx",0o600);}catch(e){if((e as NodeJS.ErrnoException).code==="EEXIST")return false;throw e;}
    try{writeFileSync(fd,JSON.stringify(attempt));fsyncSync(fd);}
    finally{closeSync(fd);}
    // If interrupted, leave the reservation present. Corruption fails closed.
    return true;
  }
  confirm(userid:string,day:string){
    const a=this.read(userid,day);
    if(!a)throw Error("领取记录不存在");
    if(a.state==="confirmed")return;
    const path=this.path(userid,day),tmp=path+"."+randomUUID()+".tmp";
    try{
      const fd=openSync(tmp,"wx",0o600);
      try{writeFileSync(fd,JSON.stringify({...a,state:"confirmed"}));fsyncSync(fd);}finally{closeSync(fd);}
      renameSync(tmp,path);
    }finally{if(existsSync(tmp))unlinkSync(tmp);}
  }
}
