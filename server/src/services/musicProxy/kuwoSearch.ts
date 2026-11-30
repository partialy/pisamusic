import { MusicLinkError } from "../musicLinks/types";
import type { PaginatedListData } from "../../types/response";

type Raw = Record<string, unknown>;
export type KuwoSearchSong = {
  id: number; name: string; artist: string; album: string; album_id: number | null;
  duration: number; cover: string;
  quality: Partial<Record<"hires" | "lossless" | "exhigh" | "standard", { size: string }>>;
};
const object = (v: unknown): Raw => v && typeof v === "object" && !Array.isArray(v) ? v as Raw : {};
const str = (v: unknown) => typeof v === "string" ? v.trim() : "";
const num = (v: unknown) => /^\d+$/.test(String(v)) && Number.isSafeInteger(Number(v)) ? Number(v) : 0;

function image(raw: unknown, kind: "albumcover" | "wmvpic" | "starheads"): string {
  const text = str(raw);
  if (!text) return "";
  try {
    const url = new URL(text.startsWith("//") ? "https:" + text : /^https?:\/\//i.test(text) ? text :
      "https://img1.kuwo.cn/" + (kind === "wmvpic" ? kind : "star/" + kind) + "/" + text.replace(/^\/+/, ""));
    if (!/^img\d*\.kuwo\.cn$/i.test(url.hostname) || url.username || url.password || url.port || !["http:", "https:"].includes(url.protocol)) return "";
    if (!/^\/(star\/(albumcover|starheads)|wmvpic)\/[A-Za-z0-9_./-]+\.(jpe?g|png|webp)$/i.test(url.pathname)) return "";
    url.protocol = "https:";
    url.search = ""; url.hash = "";
    return url.href;
  } catch { return ""; }
}

export function mapKuwoSearchSong(value: unknown): KuwoSearchSong | null {
  const row = object(value);
  const id = /^MUSIC_(\d+)$/.exec(str(row.MUSICRID))?.[1];
  if (!id || !num(id) || !str(row.SONGNAME)) return null;
  const quality: KuwoSearchSong["quality"] = {};
  const tiers = { "4000": "hires", "2000": "lossless", "320": "exhigh", "128": "standard" } as const;
  for (const entry of str(row.N_MINFO).split(";")) {
    const m = /^level:\w+,bitrate:(\d+),format:\w+,size:(\d+(?:\.\d+)?[KMG]B)$/i.exec(entry);
    const tier = m && tiers[m[1] as keyof typeof tiers];
    if (m && tier) quality[tier] = { size: m[2].toUpperCase() };
  }
  return { id: num(id), name: str(row.SONGNAME), artist: str(row.ARTIST), album: str(row.ALBUM),
    album_id: num(row.ALBUMID) || null, duration: num(row.DURATION), quality,
    cover: image(row.web_albumpic_short, "albumcover") || image(row.hts_MVPIC, "wmvpic") ||
      image(row.MVPIC, "wmvpic") || image(row.web_artistpic_short, "starheads") };
}

export async function searchKuwoLegacy(keyword: string, offset: number, limit: number, fetcher: typeof fetch = fetch): Promise<PaginatedListData<KuwoSearchSong>> {
  const query = keyword.trim();
  if (!query || query.length > 200 || !Number.isSafeInteger(offset) || offset < 0 || offset > 100000 ||
    !Number.isSafeInteger(limit) || limit < 1 || limit > 100) throw new MusicLinkError(400, "搜索参数无效");
  const page = Math.floor(offset / limit), skip = offset % limit;
  async function request(pn: number) {
    const url = new URL("https://search.kuwo.cn/r.s");
    url.search = new URLSearchParams({ client:"kt", all:query, pn:String(pn), rn:String(limit), uid:"naiy",
      ver:"kwplayer_ar_9.2.2.1", vipver:"1", show_copyright_off:"1", newver:"1", ft:"music",
      cluster:"0", strategy:"2012", encoding:"utf8", rformat:"json", vermerge:"1", mobi:"1", issubtitle:"1" }).toString();
    const response = await fetcher(url, { redirect:"error", signal:AbortSignal.timeout(8000) });
    if (!response.ok) throw new MusicLinkError(502, "酷我搜索请求失败");
    const reader = response.body?.getReader();
    if (!reader) throw new MusicLinkError(502, "酷我搜索响应为空");
    const chunks: Uint8Array[] = []; let size = 0;
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        size += value.byteLength;
        if (size > 4 * 1024 * 1024) throw new MusicLinkError(502, "酷我搜索响应过大");
        chunks.push(value);
      }
    } finally { await reader.cancel().catch(() => {}); reader.releaseLock(); }
    const raw = object(JSON.parse(Buffer.concat(chunks).toString("utf8")));
    if (!Array.isArray(raw.abslist)) {
      if (String(raw.TOTAL) === "0") return { rows: [] as unknown[], total: 0 };
      throw new MusicLinkError(502, "酷我搜索响应格式无效");
    }
    if (raw.abslist.length > limit || !/^\d+$/.test(String(raw.TOTAL))) throw new MusicLinkError(502, "酷我搜索分页响应无效");
    return { rows: raw.abslist as unknown[], total: num(raw.TOTAL) };
  }
  try {
    const first = await request(page);
    const combined = skip && first.rows.length === limit && offset < first.total
      ? [...first.rows, ...(await request(page + 1)).rows] : first.rows;
    const rows = combined.slice(skip, skip + limit);
    const seen = new Set<number>();
    const list = rows.map(mapKuwoSearchSong).filter((item): item is KuwoSearchSong => {
      if (!item || seen.has(item.id)) return false;
      seen.add(item.id); return true;
    });
    return { list, total:first.total, offset, limit, hasMore: rows.length > 0 && offset + rows.length < first.total };
  } catch (error) {
    if (error instanceof MusicLinkError) throw error;
    throw new MusicLinkError(502, "酷我搜索暂时不可用");
  }
}
