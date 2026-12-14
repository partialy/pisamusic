import type {ProviderMode} from "./types.ts";
export type ProviderResult<L,B>={kind:"custom";value:L}|{kind:"builtin";value:B};
/** Never race a side-effecting Server request against another provider. */
export async function executeProviderOrder<L,B>(mode:ProviderMode,local:()=>Promise<L|undefined>,builtin:()=>Promise<B>,canFallback:(e:unknown)=>boolean,signal?:AbortSignal):Promise<ProviderResult<L,B>>{
 const check=()=>signal?.throwIfAborted();
 const callLocal=async()=>{check();const value=await local();check();return value===undefined?undefined:{kind:"custom" as const,value};};
 const callBuiltin=async()=>{check();const value=await builtin();check();return {kind:"builtin" as const,value};};
 if(mode==="builtin")return callBuiltin();
 if(mode==="builtin_first"){
  try{return await callBuiltin();}catch(error){check();if(!canFallback(error))throw error;const result=await callLocal();if(result)return result;throw error;}
 }
 const result=await callLocal();if(result)return result;
 if(mode==="custom_only")throw Error("NO_RESOURCE");
 return callBuiltin();
}
