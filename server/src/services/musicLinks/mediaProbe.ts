import { lookup } from "node:dns";
import { request as httpRequest } from "node:http";
import { request as httpsRequest } from "node:https";
import type { LinkSource } from "./types";

const REDIRECTS = new Set([301, 302, 303, 307, 308]);

export function trustedMusicMediaUrl(raw: string, _source?: LinkSource, _mediaHosts: readonly string[] = []): URL | undefined {
  if (!URL.canParse(raw)) return;
  const url = new URL(raw);
  if (!["http:", "https:"].includes(url.protocol)) return;
  return url;
}

/** 在连接阶段使用经过校验的 DNS 结果，避免二次解析并保留诊断记录。 */
export type ProbeDiagnostic = Record<string, string | number | boolean | null | string[]>;
export type ProbeObserver = (data: ProbeDiagnostic) => void;
function probeError(code: string, message: string) { return Object.assign(new Error(message), { code }); }
function diagnosticError(error: unknown, signal: AbortSignal): ProbeDiagnostic {
  const err=error as {code?: unknown;name?: unknown;message?: unknown};
  const code=typeof err?.code==="string" && /^[A-Z0-9_]{1,64}$/.test(err.code) ? err.code : "UNKNOWN";
  const type=signal.aborted || ["ETIMEDOUT","ABORT_ERR"].includes(code) ? "TIMEOUT" :
    code==="DNS_NO_ADDRESS" ? code :
    ["ENOTFOUND","EAI_AGAIN","EAI_FAIL"].includes(code) ? "DNS_LOOKUP_FAILED" :
    code==="ECONNREFUSED" ? "CONNECT_REFUSED" :
    ["ENETUNREACH","EHOSTUNREACH","EADDRNOTAVAIL"].includes(code) ? "NETWORK_UNREACHABLE" :
    /^(ERR_TLS|ERR_SSL|CERT_|UNABLE_TO|DEPTH_ZERO|SELF_SIGNED)/.test(code) ? "TLS_ERROR" : "UNKNOWN";
  const message=({TIMEOUT:"请求超时",DNS_NO_ADDRESS:"媒体主机无可用地址",DNS_LOOKUP_FAILED:"DNS 解析失败",CONNECT_REFUSED:"连接被拒绝",NETWORK_UNREACHABLE:"网络不可达",TLS_ERROR:"TLS 握手或证书异常",UNKNOWN:"网络请求异常"} as Record<string,string>)[type];
  return {errorCode:type,nativeCode:code,errorMessage:message};
}
function probeHeaders(source?: LinkSource): Record<string, string> {
  const headers: Record<string, string> = { Range: "bytes=0-0" };
  if (source === "bilibili") {
    headers.Referer = "https://www.bilibili.com/";
    headers["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
  } else if (source === "joox") {
    headers.Referer = "https://www.joox.com/";
  }
  return headers;
}

function probeOnce(target: URL, signal: AbortSignal, observe?: ProbeObserver, source?: LinkSource): Promise<{ status: number; location?: string; contentType?: string }> {
  return new Promise((resolve, reject) => {
    const send = target.protocol === "https:" ? httpsRequest : httpRequest;
    const req = send(target, {
      method: "GET", headers: probeHeaders(source), signal, agent: false,
      lookup(hostname, options, callback) {
        lookup(hostname, { all: true }, (error, addresses) => {
          if (error) { observe?.({type:"dns",hostname,resolvedAddresses:[],...diagnosticError(error,signal)}); return callback(error, ""); }
          observe?.({type:"dns",hostname,resolvedAddresses:addresses.slice(0,32).map(item=>item.address)});
          if (!addresses.length) {
            return callback(probeError("DNS_NO_ADDRESS", "媒体主机无可用地址"), "");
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

export async function probeMusicMedia(raw: string, source: LinkSource, _mediaHosts: readonly string[] = [], observe?: ProbeObserver): Promise<number | "network" | "host"> {
  const signal = AbortSignal.timeout(2500);
  const started=Date.now();
  let target = trustedMusicMediaUrl(raw, source);
  try {
    for (let hop = 0; hop < 4; hop++) {
      if (!target) { observe?.({type:"result",status:"host",errorCode:hop ? "REDIRECT_REJECTED" : "HOST_REJECTED",durationMs:Date.now()-started}); return "host"; }
      const hostname=target.hostname;
      const hopStarted=Date.now();
      observe?.({type:"request",hostname,hop,method:"GET",range:"bytes=0-0"});
      const { status, location } = await probeOnce(target, signal, observe, source);
      observe?.({type:"response",hostname,hop,status,durationMs:Date.now()-hopStarted,redirect:Boolean(location && REDIRECTS.has(status))});
      if (!REDIRECTS.has(status) || !location || hop === 3) { observe?.({type:"result",status,durationMs:Date.now()-started,...(status>=200 && status<300 ? {} : {errorCode:"HTTP_ERROR"})}); return status; }
      target = trustedMusicMediaUrl(new URL(location, target).href, source);
    }
  } catch (error) {
    observe?.({type:"result",status:"network",hostname:target?.hostname??null,durationMs:Date.now()-started,...diagnosticError(error,signal)});
    return "network";
  }
  return "network";
}

/** 仅业务取链受动态开关控制，健康检测保持独立。 */
export async function probeMusicMediaWithPolicy(raw: string, source: LinkSource, enabled: boolean, _hosts: readonly string[], observe?: ProbeObserver) {
  if (enabled) return probeMusicMedia(raw, source, [], observe);
  if (!trustedMusicMediaUrl(raw, source)) {
    observe?.({type:"result",status:"host",errorCode:"HOST_REJECTED",durationMs:0});
    return "host" as const;
  }
  observe?.({type:"result",status:"skipped",reason:"disabled",durationMs:0});
  return "skipped" as const;
}

/** 仅健康任务使用严格的媒体类型判断，保留原有业务探测语义。 */
export async function probeMusicMediaHealth(raw: string, source: LinkSource, _mediaHosts: readonly string[], cancel: AbortSignal): Promise<number | "network" | "host" | "available" | "not-media"> {
  const signal = AbortSignal.any([cancel, AbortSignal.timeout(5000)]);
  let target = trustedMusicMediaUrl(raw, source);
  try {
    for (let hop = 0; hop < 4; hop++) {
      if (!target) return "host";
      const { status, location, contentType } = await probeOnce(target, signal, undefined, source);
      if (REDIRECTS.has(status) && location && hop < 3) {
        target = trustedMusicMediaUrl(new URL(location, target).href, source);
        continue;
      }
      if (status !== 200 && status !== 206) return status;
      return /^(audio\/|video\/|application\/(octet-stream|ogg|x-flac))/i.test(contentType ?? "") ? "available" : "not-media";
    }
  } catch { return "network"; }
  return "network";
}
