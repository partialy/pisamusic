import {createHash} from "node:crypto";
import {getAppDatabase} from "./index";
import {captureAccountLibrary} from "../account/accountLibraryContext";
import {normalizeTrackSnapshot} from "./normalizers";
import type {QueueSnapshot} from "./types";
import {isPersonalCloudSongId} from "../../src/types/personalCloud";
export type QueueHistoryEntry=QueueSnapshot & {id:string};
function key(){const {scope}=captureAccountLibrary();return "main:queue-history:"+createHash("sha256").update(JSON.stringify(scope)).digest("hex");}
export function listQueueHistory(){return getAppDatabase().getSetting<QueueHistoryEntry[]>(key())?.value??[];}
export function clearQueueHistory(){return getAppDatabase().deleteSetting(key());}
export function recordQueueHistory(snapshot:Pick<QueueSnapshot,"currentIndex"|"queue">){
 if(!Array.isArray(snapshot.queue)||!snapshot.queue.length||snapshot.queue.some(s=>isPersonalCloudSongId(s.id)))return;
 const queue=snapshot.queue.slice(0,2000).map(normalizeTrackSnapshot);
 const currentIndex=Math.max(0,Math.min(queue.length-1,Number.isSafeInteger(snapshot.currentIndex)?snapshot.currentIndex:0));
 const id=createHash("sha256").update(JSON.stringify(queue.map(s=>[s.source,s.id]))).digest("hex");
 const entries=listQueueHistory();
 if(entries[0]?.id===id&&entries[0].currentIndex===currentIndex)return;
 const entry={id,currentIndex,queue,updatedAt:new Date().toISOString()};
 getAppDatabase().setSetting(key(),[entry,...entries.filter(e=>e.id!==id)].slice(0,30));
}
