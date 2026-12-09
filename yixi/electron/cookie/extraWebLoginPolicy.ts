import { createHash } from "node:crypto";
import type { ExtraWebMusicSource } from "../../src/types/webMusicAccount";

export const extraWebLoginSpecs = {
  migu: { title: "咪咕音乐", url: "https://music.migu.cn/", origins: ["https://music.migu.cn/", "https://m.music.migu.cn/", "https://passport.migu.cn/"], domains: ["migu.cn", "10086.cn", "cmvideo.cn"], ids: ["migu_music_uid","migu_uid","userid","uid"], keys: ["migu_music_sid","SESSION"] },
  fivesing: { title: "5sing", url: "https://5sing.kugou.com/", origins: ["https://5sing.kugou.com/", "https://login.kugou.com/", "https://kugou.com/"], domains: ["kugou.com"], ids: ["userid","5sing_uid","uid"], keys: ["5sing_auth"] },
  qianqian: { title: "千千音乐", url: "https://music.91q.com/", origins: ["https://music.91q.com/", "https://91q.com/", "https://passport.91q.com/", "https://taihe.com/", "https://music.taihe.com/"], domains: ["91q.com","taihe.com"], ids: ["uid","userid","passport_uid"], keys: ["access_token","token","BDUSS"] },
} as const;
export function isExtraWebMusicSource(value: unknown): value is ExtraWebMusicSource {
  return value === "migu" || value === "fivesing" || value === "qianqian";
}
export function isExtraWebLoginNavigation(source: ExtraWebMusicSource, value: string) {
  try {
    const url = new URL(value);
    if (url.protocol !== "https:" || url.username || url.password || url.port) return false;
    return [...extraWebLoginSpecs[source].domains,"open.weixin.qq.com","graph.qq.com","accounts.qq.com","ptlogin2.qq.com","api.weibo.com","login.sina.com.cn"]
      .some(domain => url.hostname === domain || url.hostname.endsWith("." + domain));
  } catch { return false; }
}
export function webMusicScopeKey(device: string, account: string, source: ExtraWebMusicSource) {
  return createHash("sha256").update(JSON.stringify([device, account, source])).digest("hex");
}
type MusicCookie = { name:string; value:string };
export function pickExtraMusicSession(source: ExtraWebMusicSource, cookies: readonly MusicCookie[]) {
  const spec=extraWebLoginSpecs[source], picked=new Map<string,string>();
  for (const {name,value} of cookies) {
    if (!/^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/.test(name) || !value || value.length>16384 || !/^[\x21\x23-\x2B\x2D-\x3A\x3C-\x5B\x5D-\x7E]+$/.test(value)) continue;
    if(!picked.has(name)) picked.set(name,value);
  }
  const meaningful=(key:string)=>{const value=picked.get(key);return value&&!["null","undefined","0"].includes(value.toLowerCase())?value:"";};
  const userId=spec.ids.map(meaningful).find(Boolean)||"";
  if (!userId && !spec.keys.some(meaningful) && !(source==="migu"&&picked.get("migu_music_status")==="1")) return null;
  const cookie=[...picked].map(([name,value])=>name+"="+value).join("; ");
  return cookie.length<=65536?{cookie,userId}:null;
}
