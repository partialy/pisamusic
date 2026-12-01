import { lookup } from "node:dns";
import { request as httpRequest } from "node:http";
import { request as httpsRequest } from "node:https";
import { BlockList, isIP } from "node:net";
import type { LinkSource } from "./types";

const REDIRECTS = new Set([301, 302, 303, 307, 308]);
const SOURCE_DOMAINS: Record<LinkSource, string[]> = {
  kg: ["kugou.com", "kugou.net", "kgimg.com"],
  wy: ["music.126.net", "music.163.com"],
  kw: ["kuwo.cn", "kuwo.com"],
  qq: ["qq.com", "gtimg.cn", "gtimg.com"],
  soda: ["douyin.com", "bytecdn.cn", "byteimg.com", "volccdn.com", "douyinvod.com", "snssdk.com"],
  migu: ["migu.cn", "cmvideo.cn", "miguvideo.com"],
  qianqian: ["taihe.com", "91q.com", "qianqian.com", "qianqianmusic.com"],
  fivesing: ["5sing.com", "kugou.com", "kugou.net"],
  bilibili: ["bilivideo.com", "bilivideo.cn", "hdslb.com"],
  apple: ["mzstatic.com", "apple.com"],
  jamendo: ["prod-1.storage.jamendo.com"],
  joox: ["hk.stream.music.joox.com", "ak-hk.stream.music.joox.com"],
  cloud: [],
};

export function trustedMusicMediaUrl(raw: string, source: LinkSource, mediaHosts: readonly string[] = []): URL | undefined {
  if (!URL.canParse(raw)) return;
  const url = new URL(raw);
  if (!["http:", "https:"].includes(url.protocol) || url.username || url.password || url.port) return;
  const hostname = url.hostname.toLowerCase();
  if (isIP(hostname.replace(/^\[|\]$/g, ""))) return;
  const localAllowlist = mediaHosts;
  if (source === "cloud") {
    for (const config of [process.env.QINIU_DOMAIN, process.env.QINIU_DOMAIN_CDN]) {
      if (!config) continue;
      const normalized = config.includes("://") ? config : "https://" + config;
      if (URL.canParse(normalized) && new URL(normalized).hostname === hostname) return url;
    }
  }
  if (localAllowlist.includes(hostname) ||
      SOURCE_DOMAINS[source].some(domain => hostname === domain || hostname.endsWith("." + domain))) return url;
}

const privateAddresses = new BlockList();
for (const [address, prefix] of [
  ["0.0.0.0", 8], ["10.0.0.0", 8], ["100.64.0.0", 10], ["127.0.0.0", 8],
  ["169.254.0.0", 16], ["172.16.0.0", 12], ["192.0.0.0", 24], ["192.0.2.0", 24],
  ["192.88.99.0", 24], ["192.168.0.0", 16], ["198.18.0.0", 15], ["198.51.100.0", 24],
  ["203.0.113.0", 24], ["224.0.0.0", 3],
] as const) privateAddresses.addSubnet(address, prefix, "ipv4");
const globalV6 = new BlockList();
globalV6.addSubnet("2000::", 3, "ipv6");
for (const [address, prefix] of [
  ["2001::", 23], ["2001:db8::", 32], ["2002::", 16], ["3fff::", 20],
] as const) privateAddresses.addSubnet(address, prefix, "ipv6");

export function isPublicMusicMediaAddress(address: string): boolean {
  const family = isIP(address);
  if (family === 4) return !privateAddresses.check(address, "ipv4");
  if (family === 6) return globalV6.check(address, "ipv6") && !privateAddresses.check(address, "ipv6");
  return false;
}

/** 在连接阶段使用经过校验的 DNS 结果，避免二次解析导致 DNS rebinding。 */
export type ProbeDiagnostic = Record<string, string | number | boolean | null | string[]>;
export type ProbeObserver = (data: ProbeDiagnostic) => void;
function probeError(code: string, message: string) { return Object.assign(new Error(message), { code }); }
function diagnosticError(error: unknown, signal: AbortSignal): ProbeDiagnostic {
  const err=error as {code?: unknown;name?: unknown;message?: unknown};
  const code=typeof err?.code==="string" && /^[A-Z0-9_]{1,64}$/.test(err.code) ? err.code : "UNKNOWN";
  const type=signal.aborted || ["ETIMEDOUT","ABORT_ERR"].includes(code) ? "TIMEOUT" :
    code==="DNS_PRIVATE_ADDRESS" || code==="DNS_NO_ADDRESS" ? code :
    ["ENOTFOUND","EAI_AGAIN","EAI_FAIL"].includes(code) ? "DNS_LOOKUP_FAILED" :
    code==="ECONNREFUSED" ? "CONNECT_REFUSED" :
    ["ENETUNREACH","EHOSTUNREACH","EADDRNOTAVAIL"].includes(code) ? "NETWORK_UNREACHABLE" :
    /^(ERR_TLS|ERR_SSL|CERT_|UNABLE_TO|DEPTH_ZERO|SELF_SIGNED)/.test(code) ? "TLS_ERROR" : "UNKNOWN";
  // Error messages can include signed URL or credentials; keep stable diagnostics and native codes.
  const message=({TIMEOUT:"请求超时",DNS_PRIVATE_ADDRESS:"媒体主机解析到非公网地址",DNS_NO_ADDRESS:"媒体主机无可用地址",DNS_LOOKUP_FAILED:"DNS 解析失败",CONNECT_REFUSED:"连接被拒绝",NETWORK_UNREACHABLE:"网络不可达",TLS_ERROR:"TLS 握手或证书异常",UNKNOWN:"网络请求异常"} as Record<string,string>)[type];
  return {errorCode:type,nativeCode:code,errorMessage:message};
}
function probeOnce(target: URL, signal: AbortSignal, observe?: ProbeObserver): Promise<{ status: number; location?: string; contentType?: string }> {
  return new Promise((resolve, reject) => {
    const send = target.protocol === "https:" ? httpsRequest : httpRequest;
    const req = send(target, {
      method: "GET", headers: { Range: "bytes=0-0" }, signal, agent: false,
      lookup(hostname, options, callback) {
        lookup(hostname, { all: true }, (error, addresses) => {
          if (error) { observe?.({type:"dns",hostname,resolvedAddresses:[],...diagnosticError(error,signal)}); return callback(error, ""); }
          observe?.({type:"dns",hostname,resolvedAddresses:addresses.slice(0,32).map(item=>item.address)});
          if (!addresses.length || addresses.some(({ address }) => !isPublicMusicMediaAddress(address))) {
            return callback(probeError(addresses.length ? "DNS_PRIVATE_ADDRESS" : "DNS_NO_ADDRESS", "媒体主机解析到非公网地址"), "");
          }
          const candidates = options.family ? addresses.filter(item => item.family === options.family) : addresses;
          if (!candidates.length) return callback(probeError("DNS_NO_ADDRESS", "媒体主机无可用地址"), "");
          if (options.all) callback(null, candidates);
          else callback(null, candidates[0].address, candidates[0].family);
        });
      },
    }, response => {
      const status = response.statusCode ?? 0;
      const location = response.headers.location;
      response.destroy();
      resolve({ status, location, contentType: response.headers["content-type"] });
    });
    req.on("error", reject);
    req.end();
  });
}

export async function probeMusicMedia(raw: string, source: LinkSource, mediaHosts: readonly string[] = [], observe?: ProbeObserver): Promise<number | "network" | "host"> {
  const signal = AbortSignal.timeout(2500);
  const started=Date.now();
  let target = trustedMusicMediaUrl(raw, source, mediaHosts);
  try {
    for (let hop = 0; hop < 4; hop++) {
      if (!target) { observe?.({type:"result",status:"host",errorCode:hop ? "REDIRECT_REJECTED" : "HOST_REJECTED",durationMs:Date.now()-started}); return "host"; }
      const hostname=target.hostname;
      const hopStarted=Date.now();
      observe?.({type:"request",hostname,hop,method:"GET",range:"bytes=0-0"});
      const { status, location } = await probeOnce(target, signal, observe);
      observe?.({type:"response",hostname,hop,status,durationMs:Date.now()-hopStarted,redirect:Boolean(location && REDIRECTS.has(status))});
      if (!REDIRECTS.has(status) || !location || hop === 3) { observe?.({type:"result",status,durationMs:Date.now()-started,...(status>=200 && status<300 ? {} : {errorCode:"HTTP_ERROR"})}); return status; }
      target = trustedMusicMediaUrl(new URL(location, target).href, source, mediaHosts);
    }
  } catch (error) {
    observe?.({type:"result",status:"network",hostname:target?.hostname??null,durationMs:Date.now()-started,...diagnosticError(error,signal)});
    return "network";
  }
  return "network";
}

/** 仅业务取链受动态开关控制，健康检测保持独立。 */
export async function probeMusicMediaWithPolicy(raw: string, source: LinkSource, enabled: boolean, hosts: readonly string[], observe?: ProbeObserver) {
  if (enabled) return probeMusicMedia(raw,source,hosts,observe);
  if (!trustedMusicMediaUrl(raw,source,hosts)) {
    observe?.({type:"result",status:"host",errorCode:"HOST_REJECTED",durationMs:0});
    return "host" as const;
  }
  observe?.({type:"result",status:"skipped",reason:"disabled",durationMs:0});
  return "skipped" as const;
}

/** 仅健康任务使用严格的媒体类型判断，保留原有业务探测语义。 */
export async function probeMusicMediaHealth(raw: string, source: LinkSource, mediaHosts: readonly string[], cancel: AbortSignal): Promise<number | "network" | "host" | "available" | "not-media"> {
  const signal = AbortSignal.any([cancel, AbortSignal.timeout(5000)]);
  let target = trustedMusicMediaUrl(raw, source, mediaHosts);
  try {
    for (let hop = 0; hop < 4; hop++) {
      if (!target) return "host";
      const { status, location, contentType } = await probeOnce(target, signal);
      if (REDIRECTS.has(status) && location && hop < 3) {
        target = trustedMusicMediaUrl(new URL(location, target).href, source, mediaHosts);
        continue;
      }
      if (status !== 200 && status !== 206) return status;
      return /^(audio\/|video\/|application\/(octet-stream|ogg|x-flac))/i.test(contentType ?? "") ? "available" : "not-media";
    }
  } catch { return "network"; }
  return "network";
}
