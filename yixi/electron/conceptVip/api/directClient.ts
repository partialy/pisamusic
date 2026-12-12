import { createHash } from "node:crypto";

/** Protocol based on the MIT KG upstream QR/VIP modules, independently implemented.
 * No Pisa gateway, server signing key, user IP override or arbitrary URL forwarding. */
export type DirectDevice = { guid: string; mid: string; dfid?: string; dev?: string };
export type DirectCredential = { userid: string; token: string };
type Endpoint = "qrKey" | "qrPoll" | "unionVip" | "history";
const endpoints: Record<Endpoint, { origin: string; path: string; web: boolean }> = {
  qrKey: { origin: "https://login-user.kugou.com", path: "/v2/qrcode", web: true },
  qrPoll: { origin: "https://login-user.kugou.com", path: "/v2/get_userinfo_qrcode", web: true },
  unionVip: { origin: "https://kugouvip.kugou.com", path: "/v1/get_union_vip", web: false },
  history: { origin: "https://gateway.kugou.com", path: "/youth/v1/activity/get_month_vip_record", web: false },
};
const APPID = "3116";
const CLIENT_VERSION = "11440";
const SRC_APPID = "2919";
const md5 = (value: string) => createHash("md5").update(value, "utf8").digest("hex");
export function deviceFromGuid(guid: string): DirectDevice {
  return { guid, mid: BigInt("0x" + md5(guid)).toString(10) };
}
export function directRequest(endpoint: Endpoint, device: DirectDevice, now: number, qrKey?: string, credential?: DirectCredential) {
  const spec = endpoints[endpoint], clienttime = String(Math.floor(now / 1000));
  const params: Record<string, string> = {
    dfid: device.dfid || "-", mid: device.mid, uuid: "-", appid: APPID,
    clientver: CLIENT_VERSION, clienttime,
  };
  if (endpoint === "qrKey") Object.assign(params, {
    appid: "1001", type: "1", plat: "4", srcappid: SRC_APPID,
    qrcode_txt: "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=" + APPID + "&",
  });
  if (endpoint === "qrPoll") {
    if (!qrKey) throw new Error("登录会话无效");
    Object.assign(params, { plat: "4", srcappid: SRC_APPID, qrcode: qrKey });
    if (device.dev) params.dev = device.dev;
  }
  if (endpoint === "unionVip") {
    if (!credential) throw new Error("账号未登录");
    Object.assign(params, { userid: credential.userid, token: credential.token, busi_type: "concept" });
  }
  if (endpoint === "history") {
    if (!credential || !device.dfid) throw new Error("请先完成账号及设备绑定");
    Object.assign(params, { userid: credential.userid, token: credential.token, latest_limit: "100" });
  }
  const salt = spec.web ? "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt" : "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA";
  const canonical = Object.keys(params).sort().map(key => key + "=" + params[key]).join("");
  const url = new URL(spec.path, spec.origin);
  for (const [key,value] of Object.entries({...params, signature: md5(salt + canonical + salt)})) url.searchParams.set(key,value);
  return { url, headers: { dfid: params.dfid, mid: params.mid, clienttime, "cache-control": "no-store", accept: "application/json" } };
}

async function boundedJson(response: Response): Promise<unknown> {
  const reader = response.body?.getReader();
  if (!reader) throw new Error("上游响应为空");
  const chunks: Uint8Array[] = []; let bytes = 0;
  try {
    for (;;) {
      const {done,value} = await reader.read();
      if (done) break;
      bytes += value.byteLength;
      if (bytes > 512 * 1024) throw new Error("上游响应过大");
      chunks.push(value);
    }
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } finally { await reader.cancel().catch(() => {}); reader.releaseLock(); }
}
export class ConceptVipDirectClient {
  private readonly fetcher: typeof fetch;
  private readonly clock: () => number;
  constructor(fetcher: typeof fetch = fetch, clock = Date.now) {
    this.fetcher = fetcher;
    this.clock = clock;
  }
  async get(endpoint: Endpoint, device: DirectDevice, options: {qrKey?:string;credential?:DirectCredential;signal?:AbortSignal} = {}): Promise<unknown> {
    const {url,headers} = directRequest(endpoint,device,this.clock(),options.qrKey,options.credential);
    try {
      const timeout = AbortSignal.timeout(15000);
      const response = await this.fetcher(url, {
        method: "GET", headers, redirect: "error", cache: "no-store",
        signal: options.signal ? AbortSignal.any([timeout, options.signal]) : timeout,
      });
      if (!response.ok) throw new Error("请求失败");
      return await boundedJson(response);
    } catch {
      // Never expose URL (which may include token), body or fetch stack to renderer/logs.
      options.signal?.throwIfAborted();
      throw new Error("概念版接口请求失败，请稍后重试");
    }
  }
}
