type Obj = Record<string, unknown>;
export function object(value: unknown): Obj | undefined {
  return value !== null && typeof value === "object" && !Array.isArray(value) ? value as Obj : undefined;
}
function string(value: unknown): string | undefined {
  return typeof value === "string" && value.trim() ? value : undefined;
}
function integer(value: unknown): number | undefined {
  if (typeof value === "number" && Number.isSafeInteger(value)) return value;
  if (typeof value === "string" && /^\d+$/.test(value) && Number.isSafeInteger(Number(value))) return Number(value);
}
export function successfulData(raw: unknown): Obj | undefined {
  const root = object(raw);
  if (!root || integer(root.status) !== 1 || (root.error_code != null && integer(root.error_code) !== 0)) return;
  return object(root.data);
}
export function readQrKey(raw: unknown): string {
  const key = string(successfulData(raw)?.qrcode);
  if (!key || key.length > 1024 || /[\x00-\x20\x7f]/.test(key)) throw new Error("上游登录二维码无效");
  return key;
}
export type PollResult =
  | {state:"waiting"|"confirming"|"expired"|"unknown"}
  | {state:"authorized";userid:string;token:string;nickname:string;dfid?:string;extraCookieFields:Record<string,string>};
export function readQrPoll(raw: unknown): PollResult {
  const data = successfulData(raw);
  if (!data) return {state:"unknown"};
  switch(integer(data.status)) {
    case 0: return {state:"expired"};
    case 1: return {state:"waiting"};
    case 2: return {state:"confirming"};
    case 4: {
      const userid = typeof data.userid === "number" && Number.isSafeInteger(data.userid) ? String(data.userid) : string(data.userid);
      const token = string(data.token);
      if (!userid || !/^[1-9]\d{0,29}$/.test(userid) || !token || /[;\x00-\x1f\x7f-\uffff]/.test(token)) return {state:"unknown"};
      const dfid = string(data.dfid);
      const extraCookieFields: Record<string,string> = {};
      for (const key of ["vip_type","vip_token","t1"]) {
        const value = data[key];
        if (typeof value === "string" || typeof value === "number") extraCookieFields[key] = String(value);
      }
      return {state:"authorized", userid, token, nickname:string(data.nickname) ?? "", dfid:dfid && /^[a-zA-Z0-9_-]{8,64}$/.test(dfid) ? dfid : undefined, extraCookieFields};
    }
    default: return {state:"unknown"};
  }
}
export type VipEntry = { productType: string; active: boolean; endAt: number | null };
export type VipSnapshot = {state:"known";entries:VipEntry[];checkedAt:number}|{state:"unknown";checkedAt:number};
export function parseVipTime(value: unknown): number | null {
  if (typeof value === "number" || (typeof value === "string" && /^\d{10,13}$/.test(value))) {
    const n = Number(value); const ms = n < 1e12 ? n * 1000 : n;
    return Number.isSafeInteger(ms) && ms > 0 && ms <= 8.64e15 ? ms : null;
  }
  if (typeof value !== "string") return null;
  // Local time from the Chinese upstream is explicitly Shanghai time, not device timezone.
  if (!/^\d{4}-\d{2}-\d{2}(?:[ T]\d{2}:\d{2}:\d{2})?$/.test(value)) return null;
  const local = value.length === 10 ? value + "T00:00:00" : value.replace(" ","T");
  const ms = Date.parse(local + "+08:00");
  if (!Number.isFinite(ms) || new Date(ms+8*3600000).toISOString().slice(0,19)!==local) return null;
  return ms;
}
export function readVip(raw: unknown, now: number): VipSnapshot {
  const data = successfulData(raw);
  if (!Array.isArray(data?.busi_vip)) return {state:"unknown",checkedAt:now};
  const entries: VipEntry[] = [];
  for (const item of data.busi_vip) {
    const row = object(item);
    if (row?.busi_type != null && row.busi_type !== "concept") continue;
    const productType = string(row?.product_type);
    const flag = row?.is_vip;
    const activeFlag = flag === true || flag === 1 || flag === "1";
    if (!productType || !/^[a-zA-Z0-9_-]{1,32}$/.test(productType) ||
        ![true,false,1,0,"1","0"].includes(flag as never)) return {state:"unknown",checkedAt:now};
    const endAt = parseVipTime(row?.vip_end_time);
    if ((activeFlag && (endAt === null || endAt <= now)) || (!activeFlag && endAt !== null && endAt > now)) return {state:"unknown",checkedAt:now};
    entries.push({productType,active:activeFlag && endAt!==null && endAt>now,endAt});
  }
  return {state:"known",entries,checkedAt:now};
}
