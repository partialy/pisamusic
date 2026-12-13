import type { HistoryView } from "../api/history";
import type { ClaimJournal } from "./coordinator";
import { businessDay } from "../schedule/policy";

export type ReceiptView={day:string;state:"claimed"|"unclaimed"|"unknown"|"conflict";local:"none"|"pending"|"confirmed";checkedAt:number};
/** Reconcile explicit upstream receipt with durable local observations. Never submits a claim. */
export function reconcileReceipt(uid:string,day:string,history:HistoryView,journal:ClaimJournal,now:number):ReceiptView{
  const unknown:ReceiptView={day,state:"unknown",local:"none",checkedAt:now};
  if(day!==businessDay(now)||history.month!==day.slice(0,7)||businessDay(history.checkedAt)!==day||
    history.checkedAt>now||now-history.checkedAt>30_000)return unknown;
  const prior=journal.read(uid,day);
  const local=prior?.state??"none";
  const rows=history.records.filter(r=>r.date===day);
  if(history.state!=="known"||rows.length!==1)return {...unknown,local};
  if(!rows[0].received)return {...unknown,local,state:local==="confirmed"?"conflict":local==="pending"?"unknown":"unclaimed"};
  if(!prior)journal.reserve({userid:uid,day,reservedAt:now,state:"confirmed"});
  const actual=journal.read(uid,day);
  if(!actual)throw Error("领取记录未保存");
  if(actual.state==="pending")journal.confirm(uid,day);
  return {...unknown,state:"claimed",local:"confirmed"};
}
