import type { MediaMatchTask, MediaMatchAction, MediaMatchItem, MediaMatchItemState } from "../../src/types/localMediaMatch";
export function recoverMediaTask(task:MediaMatchTask):MediaMatchTask{
  if(task.state!=="running")return task;
  return {...task,state:"paused",items:task.items.map(item=>item.state==="running"?{...item,state:"pending"}:item)};
}
export function transitionMediaTask(task:MediaMatchTask,action:MediaMatchAction):MediaMatchTask{
  let items=task.items,state=task.state;
  switch(action){
    case "pause": if(state!=="running")throw new Error("任务不在运行");state="paused";break;
    case "resume":if(state!=="paused")throw new Error("任务未暂停");state="running";items=items.map(i=>i.state==="running"?{...i,state:"pending"}:i);break;
    case "cancel":if(state!=="running"&&state!=="paused")throw new Error("任务已结束");state="cancelled";items=items.map(i=>i.state==="pending"||i.state==="running"?{...i,state:"cancelled"}:i);break;
    case "retry":if(state==="running"||state==="paused")throw new Error("请先结束当前任务");if(!items.some(i=>i.state==="failed"))throw new Error("没有失败项");state="running";items=items.map(i=>i.state==="failed"?{...i,state:"pending",message:undefined}:i);break;
    default:throw new Error("不支持的任务操作");
  }
  return {...task,state,items,updatedAt:Date.now()};
}
export function summarizeMediaTask(task:MediaMatchTask){
  const count=(state:MediaMatchItemState)=>task.items.filter(i=>i.state===state).length;
  return {id:task.id,state:task.state,createdAt:task.createdAt,updatedAt:task.updatedAt,scope:task.scope,total:task.items.length,matched:count("matched"),failed:count("failed"),review:count("review"),skipped:count("skipped")};
}
export function pendingItem(item:MediaMatchItem){return item.state==="pending"||item.state==="running";}
export function canReplaceResource(method:unknown,hasManual:boolean,hasOriginal:boolean,hasAuto:boolean,replaceAuto:boolean){
  return method!=="MANUAL"&&!hasManual&&!hasOriginal&&(!hasAuto||replaceAuto);
}
export function retryDelay(error:unknown,attempt:number){
  const status=Number((error as {status?:number})?.status);
  return status===429?Math.min(30000,2000*2**attempt):status>=500&&status<=599?1000*2**attempt:0;
}
