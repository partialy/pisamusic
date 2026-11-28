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
  cloud: [],
};

export function trustedMusicMediaUrl(raw: string, source: LinkSource): URL | undefined {
  if (!URL.canParse(raw)) return;
  const url = new URL(raw);
  if (!["http:", "https:"].includes(url.protocol) || url.username || url.password || url.port) return;
  const hostname = url.hostname.toLowerCase();
  const localAllowlist = (process.env.MUSIC_LINK_MEDIA_HOSTS ?? "").toLowerCase().split(",").map(value => value.trim());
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

export async function probeMusicMedia(raw: string, source: LinkSource): Promise<number | "network" | "host"> {
  const signal = AbortSignal.timeout(2500);
  let target = trustedMusicMediaUrl(raw, source);
  try {
    for (let hop = 0; hop < 4; hop++) {
      if (!target) return "host";
      const response = await fetch(target, { headers: { Range: "bytes=0-0" }, signal, redirect: "manual" });
      const status = response.status;
      const location = response.headers.get("location");
      await response.body?.cancel().catch(() => {});
      if (!REDIRECTS.has(status) || !location || hop === 3) return status;
      target = trustedMusicMediaUrl(new URL(location, target).href, source);
    }
  } catch {
    return "network";
  }
  return "network";
}
