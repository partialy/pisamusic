import { createRequire } from "node:module";
const require = createRequire(import.meta.url);
const parseXml = (require("xml2js") as { parseStringPromise: (raw: string, options: Record<string, unknown>) => Promise<unknown> }).parseStringPromise;
const MAX = 2 * 1024 * 1024;

export async function normalizeQqLyricXml(raw: unknown): Promise<string> {
  if (typeof raw !== "string" || raw.length > MAX) return "";
  const value = raw.replace(/^\uFEFF/, "").trim();
  if (!value || /<!\s*(DOCTYPE|ENTITY)\b/i.test(value)) return "";
  if (!value.startsWith("<")) return value;
  try {
    const tree = await parseXml(value, { explicitArray: true, strict: true, attrkey: "$", trim: false });
    const queue: Array<{ key: string; value: unknown }> = [{ key: "", value: tree }];
    let visited = 0;
    while (queue.length && ++visited < 10000) {
      const item = queue.shift()!;
      if (Array.isArray(item.value)) { for (const entry of item.value) queue.push({ key: item.key, value: entry }); continue; }
      if (!item.value || typeof item.value !== "object") continue;
      const record = item.value as Record<string, unknown>;
      if (/^(lyric_|lyriccontent$)/i.test(item.key) && record.$ && typeof record.$ === "object") {
        const attr = Object.entries(record.$).find(([key]) => key.toLowerCase() === "lyriccontent")?.[1];
        if (typeof attr === "string" && attr.trim() && attr.length <= MAX) return attr;
      }
      for (const [key, child] of Object.entries(record)) if (key !== "$") queue.push({ key, value: child });
    }
  } catch { /* malformed XML is not usable lyrics */ }
  return "";
}
