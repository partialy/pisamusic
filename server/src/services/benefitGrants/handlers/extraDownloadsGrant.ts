import {adjustExtraQuotaInTx} from "../../../db/songDownloadStore";
import {extraQuotaOperationKey,findExtraQuotaOperation} from "../../../db/extraQuotaLedgerStore";
import type {DbTransaction} from "../../../db/core/types";
import type {BatchRow,RecordRow} from "../types";
export async function executeExtraDownloads(tx:DbTransaction,batch:BatchRow,record:RecordRow,amount:number,nowMs:number){
 const input={subjectType:"user" as const,subjectKey:record.user_id,delta:amount,sourceType:"benefit_grant" as const,refId:record.id,operationId:record.id,batchId:batch.id,actor:batch.operator,remark:batch.remark,nowMs};
 const balanceAfter=await adjustExtraQuotaInTx(tx,input);
 const log=await findExtraQuotaOperation(tx,extraQuotaOperationKey(input));
 if(!log)throw new Error("权益发放流水缺失");
 return {amount,balanceAfter,ledgerId:log.log_id};
}
