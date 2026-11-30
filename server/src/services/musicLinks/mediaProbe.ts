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
function probeOnce(target: URL, signal: AbortSignal): Promise<{ status: number; location?: string; contentType?: string }> {
  return new Promise((resolve, reject) => {
    const send = target.protocol === "https:" ? httpsRequest : httpRequest;
    const req = send(target, {
      method: "GET", headers: { Range: "bytes=0-0" }, signal, agent: false,
      lookup(hostname, options, callback) {
        lookup(hostname, { all: true }, (error, addresses) => {
          if (error) return callback(error, "");
          if (!addresses.length || addresses.some(({ address }) => !isPublicMusicMediaAddress(address))) {
            return callback(new Error("媒体主机解析到非公网地址"), "");
          }
          const candidates = options.family ? addresses.filter(item => item.family === options.family) : addresses;
          if (!candidates.length) return callback(new Error("媒体主机无可用地址"), "");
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

export async function probeMusicMedia(raw: string, source: LinkSource, mediaHosts: readonly string[] = []): Promise<number | "network" | "host"> {
  const signal = AbortSignal.timeout(2500);
  let target = trustedMusicMediaUrl(raw, source, mediaHosts);
  try {
    for (let hop = 0; hop < 4; hop++) {
      if (!target) return "host";
      const { status, location } = await probeOnce(target, signal);
      if (!REDIRECTS.has(status) || !location || hop === 3) return status;
      target = trustedMusicMediaUrl(new URL(location, target).href, source, mediaHosts);
    }
  } catch {
    return "network";
  }
  return "network";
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
