import type { MusicServiceSource } from "../musicQuality/musicSourceRuntime";
/** Only public playlist/video URLs from verified providers; no arbitrary hosts or short-link redirects. */
export function parseMusicServicePlaylistLink(text: string): { source: MusicServiceSource; link: string } | null {
  for (const match of text.replace(/&amp;/g, "&").matchAll(/https?:\/\/[^\s<>"“”《》]+/gi)) {
    try {
      const url = new URL(match[0].replace(/[。，、；;！）》\]}」』,]+$/u, ""));
      if (url.username || url.password || url.port || !["https:", "http:"].includes(url.protocol)) continue;
      const host = url.hostname.toLowerCase(), path = url.pathname;
      let source: MusicServiceSource | undefined;
      if (["kuwo.cn", "www.kuwo.cn"].includes(host) && /^\/playlist_detail\/\d+\/?$/.test(path)) source = "kw";
      else if (host === "y.qq.com" && /^\/n\/ryqq\/playlist\/\d+\/?$/.test(path)) source = "qq";
      else if (["qishui.com", "www.qishui.com"].includes(host) && /^\/playlist\/\d+\/?$/.test(path)) source = "soda";
      else if (host === "music.migu.cn" && path === "/v5/" && /^#\/playlist\?/.test(url.hash)) source = "migu";
      else if (host === "music.91q.com" && /^\/songlist\/\d+\/?$/.test(path)) source = "qianqian";
      else if (["bilibili.com", "www.bilibili.com"].includes(host) && /^\/video\/BV[a-zA-Z0-9]+\/?$/.test(path)) source = "bilibili";
      else if (host === "music.apple.com" && /^\/[a-z]{2}\/playlist\/.+\/pl\.[a-zA-Z0-9.-]+\/?$/.test(path)) source = "apple";
      else if (["jamendo.com", "www.jamendo.com"].includes(host) && /^\/playlist\/\d+\/?$/.test(path)) source = "jamendo";
      else if (host === "5sing.kugou.com" && /^\/\d+\/dj\/[a-fA-F0-9]{24}\.html$/.test(path)) source = "fivesing";
      if (source) return { source, link: url.toString() };
    } catch { /* skip invalid candidate */ }
  }
  return null;
}
