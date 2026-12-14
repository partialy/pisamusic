import {beginDiagnostic,withDiagnosticTrace} from "../clientLogs/capture.ts";
export const customActions=["script_init","script_resolve","script_import","script_update","script_test","script_delete","script_enable","script_reorder","script_configure","script_export","script_preview","script_rollback"] as const;
export type CustomAction=typeof customActions[number];
export async function withCustomSourceDiagnostic<T>(action:CustomAction,run:()=>Promise<T>|T,sha?:string,source?:string):Promise<T>{
 return withDiagnosticTrace(async()=>{
  const finish=beginDiagnostic("custom_source_operation",{customAction:action,customVersion:sha,source:source==="tx"?"qq":source==="mg"?"migu":source});
  try{const result=await run();finish("ok");return result;}
  catch(error){
   const code=error instanceof Error?error.message:"SCRIPT_RUNTIME_ERROR";
   finish(code==="CANCELLED"?"cancelled":"failed",{customCode:code});
   throw error;
  }
 });
}
