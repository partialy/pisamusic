import { randomUUID } from "node:crypto";
import { getAppDb } from "../db/appDb";
import { activeTask } from "./migrationTasks";
import { readOperationState } from "./maintenance";
import { safeError } from "./mysqlTarget";
import { verifyCurrentSchema } from "./schemaVerificationService";
import type { SchemaReport } from "../db/schema/validator";

export interface SchemaVerificationTask {
  id:string; status:"running"|"completed"|"failed"; createdAt:number; completedAt?:number; report?:SchemaReport; error?:string;
}
const tasks=new Map<string,SchemaVerificationTask>();
export const activeSchemaVerification=()=>[...tasks.values()].find(task=>task.status==="running");
export const getSchemaVerification=(id:string)=>tasks.get(id);
export const latestSchemaVerification=()=>[...tasks.values()].at(-1);
export function startSchemaVerification(actor:string):SchemaVerificationTask {
  if(activeTask()||readOperationState().maintenance||activeSchemaVerification()) throw new Error("数据库正在维护、迁移或校验，请稍后重试");
  const task:SchemaVerificationTask={id:randomUUID(),status:"running",createdAt:Date.now()};
  for(const [id,previous] of tasks) if(previous.status!=="running"&&tasks.size>=30)tasks.delete(id);
  tasks.set(task.id,task);
  console.info("[schema-verify] 开始管理员结构检查",task.id,actor);
  void Promise.resolve().then(()=>verifyCurrentSchema(getAppDb())).then(report=>{task.report=report;task.status="completed";},error=>{task.status="failed";task.error=safeError(error);}).finally(()=>{
    task.completedAt=Date.now();
    console.info("[schema-verify] 完成",task.id,task.status,task.report?.passed);
  });
  return task;
}
