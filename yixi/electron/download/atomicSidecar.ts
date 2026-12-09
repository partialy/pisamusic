import {randomUUID} from "node:crypto";
import {constants} from "node:fs";
import {copyFile,link,open,rm} from "node:fs/promises";
import path from "node:path";
/** Publish a complete staged sidecar without overwriting any existing user file. */
export async function writeExclusiveSidecar(target:string,data:string|Buffer){
 const temporary=path.join(path.dirname(target),".pm-sidecar-"+randomUUID()+".tmp");
 try{
  const fd=await open(temporary,"wx",0o600);
  try{await fd.writeFile(data);await fd.sync();}finally{await fd.close();}
  try{await link(temporary,target);}
  catch(error){const code=(error as NodeJS.ErrnoException)?.code;if(!["EPERM","ENOTSUP","EOPNOTSUPP","EXDEV","ENOSYS"].includes(code??""))throw error;await copyFile(temporary,target,constants.COPYFILE_EXCL);}
 }finally{await rm(temporary,{force:true}).catch(()=>{});}
}
