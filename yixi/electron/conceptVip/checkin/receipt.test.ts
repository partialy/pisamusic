import {describe,it,expect} from "vitest";
import {reconcileReceipt} from "./receipt";
import type {ClaimAttempt,ClaimJournal} from "./coordinator";
import type {HistoryView} from "../api/history";
const now=Date.parse("2026-12-12T10:00:00+08:00"),day="2026-12-12";
function fixture(prior?:ClaimAttempt){
 let entry=prior;
 const journal:ClaimJournal={read:()=>entry,reserve:a=>{if(entry)return false;entry=a;return true;},confirm:()=>{if(!entry)throw Error("missing");entry={...entry,state:"confirmed"};}};
 return {journal,get entry(){return entry;}};
}
const history=(received?:boolean):HistoryView=>({state:received===undefined?"unknown":"known",month:"2026-12",checkedAt:now,records:received===undefined?[]:[{date:day,received}]});
const pending:ClaimAttempt={userid:"123",day,reservedAt:now-1000,state:"pending"};
describe("daily receipt reconciliation",()=>{
 it("persists explicit receipt",()=>{const f=fixture();expect(reconcileReceipt("123",day,history(true),f.journal,now).state).toBe("claimed");expect(f.entry?.state).toBe("confirmed");});
 it("confirms previous pending without issuing a new claim",()=>{const f=fixture(pending);expect(reconcileReceipt("123",day,history(true),f.journal,now).local).toBe("confirmed");});
 it("does not turn missing or unclaimed into eligibility",()=>{const f=fixture();expect(reconcileReceipt("123",day,history(),f.journal,now).state).toBe("unknown");expect(reconcileReceipt("123",day,history(false),f.journal,now).state).toBe("unclaimed");expect(f.entry).toBeUndefined();});
 it("preserves pending on negative receipt and flags contradiction",()=>{const f=fixture(pending);expect(reconcileReceipt("123",day,history(false),f.journal,now).state).toBe("unknown");expect(f.entry?.state).toBe("pending");const g=fixture({...pending,state:"confirmed"});expect(reconcileReceipt("123",day,history(false),g.journal,now).state).toBe("conflict");});
 it("rejects stale and cross-day receipt",()=>{const f=fixture();expect(reconcileReceipt("123",day,{...history(true),checkedAt:now-31000},f.journal,now).state).toBe("unknown");expect(reconcileReceipt("123",day,history(true),f.journal,now+86400000).state).toBe("unknown");expect(f.entry).toBeUndefined();});
});
