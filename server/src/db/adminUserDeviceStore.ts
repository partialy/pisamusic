import { countDeviceAccounts } from "./userDeviceStore";
import { getAppDb } from "./appDb";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { registrationPolicy } from "../services/registrationGuardService";
import type { DeviceMessageKind } from "../middleware/deviceMessageToken";

const names = "COALESCE(a.device_name,d.device_name,r.device_id)";
const deviceJoins = " LEFT JOIN device_info a ON r.device_kind='android' AND a.fingerprint=r.fingerprint LEFT JOIN desktop_device_info d ON r.device_kind='desktop' AND d.fingerprint=r.fingerprint";
const userColumns = "u.id AS userId,u.username,u.email,u.phone";

export async function listUserDevices(userId:string, rawOffset:unknown, rawLimit:unknown) {
  const db=getAppDb(), {offset,limit}=normalizePagination(rawOffset,rawLimit);
  const total=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM user_device_relations WHERE user_id=?",[userId]);
  const list=await db.query<{deviceKind:DeviceMessageKind;fingerprint:string;[key:string]:unknown}>(`SELECT r.device_kind AS deviceKind,r.fingerprint,COALESCE(a.id,d.id,r.device_id) AS deviceId,${names} AS deviceName,
      r.first_seen_at AS firstSeenAt,r.last_seen_at AS lastSeenAt,r.last_login_at AS lastLoginAt,r.first_ip AS firstIp,r.last_ip AS lastIp,r.registered_here AS registeredHere,
      (SELECT COUNT(*) FROM user_device_relations x INNER JOIN users ux ON ux.id=x.user_id WHERE x.device_kind=r.device_kind AND x.fingerprint=r.fingerprint) AS accountCount,
      (SELECT COUNT(*) FROM device_registration_history h WHERE h.device_kind=r.device_kind AND h.fingerprint=r.fingerprint) AS registrationCount
    FROM user_device_relations r${deviceJoins} WHERE r.user_id=? ORDER BY r.last_seen_at DESC,r.device_kind,r.fingerprint LIMIT ? OFFSET ?`,[userId,limit,offset]);
  const enriched=await Promise.all(list.map(async ({fingerprint,...r})=>({...r,historicalAccountCount:await countDeviceAccounts({kind:r.deviceKind,fingerprint},db)})));
  return {...buildPaginatedList(enriched,total?.total,offset,limit),policy:registrationPolicy()};
}
export async function listRelatedUsers(userId:string,rawOffset:unknown,rawLimit:unknown) {
  const db=getAppDb(), {offset,limit}=normalizePagination(rawOffset,rawLimit);
  const join=" FROM user_device_relations mine JOIN user_device_relations r ON r.device_kind=mine.device_kind AND r.fingerprint=mine.fingerprint JOIN users u ON u.id=r.user_id WHERE mine.user_id=? AND r.user_id<>?";
  const total=await db.queryOne<{total:number}>("SELECT COUNT(DISTINCT u.id) AS total"+join,[userId,userId]);
  const rows=await db.query<{userId:string;username:string;email:string;phone:string|null;sharedCount:number;lastSeenAt:number}>(`SELECT ${userColumns},COUNT(*) AS sharedCount,MAX(r.last_seen_at) AS lastSeenAt${join}
    GROUP BY u.id,u.username,u.email,u.phone ORDER BY lastSeenAt DESC,u.id LIMIT ? OFFSET ?`,[userId,userId,limit,offset]);
  const list=await Promise.all(rows.map(async row=>({...row, devices:await db.query(`SELECT r.device_kind AS deviceKind,COALESCE(a.id,d.id,r.device_id) AS deviceId,${names} AS deviceName,r.registered_here AS registeredHere
    FROM user_device_relations mine JOIN user_device_relations r ON r.device_kind=mine.device_kind AND r.fingerprint=mine.fingerprint${deviceJoins}
    WHERE mine.user_id=? AND r.user_id=? ORDER BY r.last_seen_at DESC LIMIT 20`,[userId,row.userId])})));
  return buildPaginatedList(list,total?.total,offset,limit);
}
export async function listDeviceUsers(kind:DeviceMessageKind,id:string,rawOffset:unknown,rawLimit:unknown) {
  const db=getAppDb(), {offset,limit}=normalizePagination(rawOffset,rawLimit);
  const device=await db.queryOne<{fingerprint:string}>(`SELECT fingerprint FROM ${kind==="android"?"device_info":"desktop_device_info"} WHERE id=?`,[id]);
  if (!device) return null;
  const where=" FROM user_device_relations r JOIN users u ON u.id=r.user_id WHERE r.device_kind=? AND r.fingerprint=?";
  const total=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total"+where,[kind,device.fingerprint]);
  const history=await db.queryOne<{total:number}>("SELECT COUNT(*) AS total FROM device_registration_history WHERE device_kind=? AND fingerprint=?",[kind,device.fingerprint]);
  const list=await db.query(`SELECT ${userColumns},r.first_seen_at AS firstSeenAt,r.last_seen_at AS lastSeenAt,r.last_login_at AS lastLoginAt,r.registered_here AS registeredHere${where} ORDER BY r.last_seen_at DESC,u.id LIMIT ? OFFSET ?`,[kind,device.fingerprint,limit,offset]);
  return {...buildPaginatedList(list,total?.total,offset,limit),registrationCount:Number(history?.total??0),historicalAccountCount:await countDeviceAccounts({kind,fingerprint:device.fingerprint},db),policy:registrationPolicy()};
}
