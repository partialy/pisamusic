/** 只接收已知公开音乐图片 CDN 的稳定地址，避免将本地路径或私有授权 URL 写入统计。 */
export function normalizeListeningCover(source: string, value: unknown): string | undefined {
  if (typeof value !== "string" || !value.trim() || value.length > 2048) return;
  const hosts: Record<string, RegExp> = {
    kg: /^(?:img[a-z0-9-]*|album|singer)(?:\.[a-z0-9-]+)*\.(?:kugou|kgimg)\.com$/i,
    wy: /^p[0-9]+\.music\.126\.net$/i,
    kw: /^img[0-9]*\.kuwo\.cn$/i,
  };
  const allowed = hosts[source === "kg-lite" ? "kg" : source];
  if (!allowed) return;
  try {
    const url = new URL(value.trim());
    if (!["http:","https:"].includes(url.protocol) || url.username || url.password || url.port || url.hash || !allowed.test(url.hostname)) return;
    if (!/\.(?:jpg|jpeg|png|webp|gif|bmp|avif)$/i.test(url.pathname)) return;
    for (const [key,val] of url.searchParams) if (key !== "param" || !/^\d{1,4}y\d{1,4}$/.test(val)) return;
    return url.href;
  } catch { return; }
}
