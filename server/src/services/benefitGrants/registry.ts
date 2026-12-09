import type {DbTransaction} from "../../db/core/types";
import type {BatchRow,RecordRow,Benefit} from "./types";
import {executeVip} from "./handlers/vipGrant";
import {executeExtraDownloads} from "./handlers/extraDownloadsGrant";
export const benefitTypes=[{type:"vip",label:"VIP 会员",enabled:true},{type:"extra_downloads",label:"永久下载次数",enabled:true},{type:"notification",label:"消息通知",enabled:false}] as const;
type HandlerContext={tx:DbTransaction;batch:BatchRow;record:RecordRow;now:number};
const handlers:{[K in Benefit["type"]]:(c:HandlerContext,b:Extract<Benefit,{type:K}>)=>Promise<unknown>}={
 vip:(c,b)=>executeVip(c.tx,c.record.user_id,b,c.now),
 extra_downloads:(c,b)=>executeExtraDownloads(c.tx,c.batch,c.record,b.amount,c.now)
};
export function executeBenefit(context:HandlerContext,benefit:Benefit){
 switch(benefit.type){case "vip":return handlers.vip(context,benefit);case "extra_downloads":return handlers.extra_downloads(context,benefit);}
}
