import { createHmac, timingSafeEqual } from "node:crypto";
import { getAppDb } from "./appDb";
import { authScopeKey, lockAuthScopes } from "./authGuardLockStore";
import { getUserJwtSecret } from "../middleware/requireUserJwt";
import type { ContactChannel, ContactCodePurpose } from "../services/emailCodeService";

function key(channel:ContactChannel,contact:string,purpose:ContactCodePurpose) {
  return authScopeKey("challenge",channel+":"+purpose+":"+contact);
}
function digest(scope:string,code:string) {
  return createHmac("sha256",getUserJwtSecret()).update(scope+"\0"+code).digest("hex");
}
type Challenge = {record_id:string;code_digest:string;device_key:string;expires_at:number;failed_attempts:number;consumed_at:number|null};
export async function saveChallenge(input:{channel:ContactChannel;contact:string;purpose:ContactCodePurpose;code:string;deviceKey:string;recordId:string;expiresAt:number}) {
  const scope=key(input.channel,input.contact,input.purpose);
  await getAppDb().transaction(async tx=>{
    await lockAuthScopes(tx,[scope]);
    const existing=await tx.queryOne<Challenge & {issued_at:number|null}>("SELECT c.*,v.created_at AS issued_at FROM auth_verification_challenges c LEFT JOIN verification_code_records v ON v.id=c.record_id WHERE c.scope_key=?",[scope]);
    const incoming=await tx.queryOne<{created_at:number}>("SELECT created_at FROM verification_code_records WHERE id=?",[input.recordId]);
    if (existing && incoming && existing.issued_at!==null && Number(existing.issued_at)>Number(incoming.created_at)) {
      await tx.execute("UPDATE verification_code_records SET status='expired' WHERE id=? AND status='sent'",[input.recordId]);
      return;
    }
    if (existing) {
      await tx.execute("UPDATE verification_code_records SET status='expired' WHERE id=? AND status='sent'",[existing.record_id]);
      await tx.execute("DELETE FROM auth_verification_challenges WHERE scope_key=?",[scope]);
    }
    await tx.execute("INSERT INTO auth_verification_challenges(scope_key,record_id,code_digest,device_key,expires_at,failed_attempts,consumed_at) VALUES(?,?,?,?,?,0,NULL)",[scope,input.recordId,digest(scope,input.code),input.deviceKey,input.expiresAt]);
  });
}
export async function consumeChallenge(channel:ContactChannel,contact:string,purpose:ContactCodePurpose,code:string,deviceKey?:string): Promise<string | null> {
  const scope=key(channel,contact,purpose);
  return getAppDb().transaction(async tx=>{
    await lockAuthScopes(tx,[scope]);
    const row=await tx.queryOne<Challenge>("SELECT * FROM auth_verification_challenges WHERE scope_key=?"+(tx.dialect==="mysql"?" FOR UPDATE":""),[scope]);
    const now=Date.now();
    if (!row || row.consumed_at!==null || Number(row.expires_at)<=now || Number(row.failed_attempts)>=5) return null;
    if (row.device_key && row.device_key!==deviceKey) return null;
    if (!timingSafeEqual(Buffer.from(row.code_digest,"hex"),Buffer.from(digest(scope,code.trim()),"hex"))) {
      await tx.execute("UPDATE auth_verification_challenges SET failed_attempts=failed_attempts+1 WHERE scope_key=?",[scope]);
      return null;
    }
    await tx.execute("UPDATE auth_verification_challenges SET consumed_at=? WHERE scope_key=?",[now,scope]);
    await tx.execute("UPDATE verification_code_records SET status='verified',verified_at=? WHERE id=?",[now,row.record_id]);
    return row.record_id;
  });
}
