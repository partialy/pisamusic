import { existsSync, readFileSync, writeFileSync, renameSync, unlinkSync, mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { randomUUID } from "node:crypto";

export type KgAccountSource = "kg" | "kg-lite";
export type KgAccountDevice = { guid: string; mid: string; dfid?: string };
const validDfid = (value: unknown): value is string => typeof value === "string" && /^[a-zA-Z0-9_-]{8,64}$/.test(value) && !["null","undefined"].includes(value);
function valid(d: KgAccountDevice): boolean {
  return validDfid(d.dfid) && !!d.guid && !!d.mid && !/[;\r\n]/.test(d.guid+d.mid);
}
/** No tokens. One binding per source + upstream userid. */
export class KgAccountDeviceStore {
  private flights = new Map<string, Promise<KgAccountDevice>>();
  constructor(private file: () => string) {}
  private key(source: KgAccountSource, uid: string) {
    if (!/^[1-9][0-9]{0,29}$/.test(uid)) throw Error("Invalid KG account identity");
    return source + ":" + uid;
  }
  private read(): Record<string, KgAccountDevice> {
    const target = this.file();
    if (!existsSync(target)) return {};
    const data = JSON.parse(readFileSync(target, "utf8"));
    if (!data || typeof data !== "object" || Array.isArray(data) || Object.values(data).some(d => !d || !valid(d as KgAccountDevice))) throw Error("Invalid KG device store");
    return data;
  }
  find(source: KgAccountSource, uid: string): KgAccountDevice | undefined {
    return this.read()[this.key(source, uid)];
  }
  adopt(source: KgAccountSource, uid: string, device: KgAccountDevice): KgAccountDevice {
    const key = this.key(source, uid), all = this.read();
    if (all[key]) return all[key];
    if (!valid(device) || Object.entries(all).some(([k,d]) => k !== key && d.dfid === device.dfid)) throw Error("DFID belongs to a different account or source");
    device = {guid:device.guid,mid:device.mid,dfid:device.dfid};
    const target = this.file(), tmp = target + "." + randomUUID() + ".tmp";
    mkdirSync(dirname(target), { recursive: true });
    try { writeFileSync(tmp, JSON.stringify({...all, [key]: device}), {mode:0o600,flag:"wx"}); renameSync(tmp,target); }
    finally { if (existsSync(tmp)) unlinkSync(tmp); }
    return device;
  }
  async resolve(source: KgAccountSource, uid: string, candidate: KgAccountDevice,
                register: (device: KgAccountDevice) => Promise<string>): Promise<KgAccountDevice> {
    const key = this.key(source, uid), existing = this.find(source, uid);
    if (existing) return existing;
    const flight = this.flights.get(key);
    if (flight) return flight;
    const work = Promise.resolve().then(async () => {
      const known = this.find(source, uid);
      if (known) return known;
      if (valid(candidate)) return this.adopt(source, uid, candidate);
      const base = {...candidate, dfid:undefined};
      return this.adopt(source, uid, {...base, dfid:await register(base)});
    }).finally(() => this.flights.delete(key));
    this.flights.set(key, work);
    return work;
  }
}
let shared: KgAccountDeviceStore | undefined;
export function configureKgAccountDeviceStore(file: () => string) { shared = new KgAccountDeviceStore(file); }
export function accountDeviceStore() { return shared; }
