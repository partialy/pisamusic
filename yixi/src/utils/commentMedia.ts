export type CommentMediaKind = "image" | "voice";
const hosts: Record<CommentMediaKind, ReadonlySet<string>> = {
  image: new Set(["cmtimgbssdl.cloud.kugou.com", "cmtimgbssdl.kugou.com"]),
  voice: new Set(["commentaudio.music.126.net"]),
};

export function normalizeCommentMediaUrl(value: string, kind: CommentMediaKind): string | null {
  if (!value || /[\u0000-\u0020\u007f\\]/.test(value)) return null;
  const normalized = value.replace(/^http:\/\//i, "https://");
  try {
    const parsed = new URL(normalized);
    return parsed.protocol === "https:" && hosts[kind].has(parsed.hostname) &&
      !parsed.username && !parsed.password && !parsed.port ? normalized : null;
  } catch { return null; }
}

// Comment media is fetched without credentials or redirects, then rendered from an ephemeral blob.
export async function fetchCommentMedia(url: string, kind: CommentMediaKind, signal: AbortSignal): Promise<Blob> {
  const safe = normalizeCommentMediaUrl(url, kind);
  if (!safe) throw new Error("Invalid comment media");
  const max = kind === "voice" ? 12 * 1024 * 1024 : 16 * 1024 * 1024;
  const response = await fetch(safe, { credentials: "omit", redirect: "error", cache: "no-store", signal });
  if (!response.ok || !response.body) throw new Error("Comment media unavailable");
  const length = Number(response.headers.get("content-length"));
  const type = (response.headers.get("content-type") ?? "").split(";")[0].trim().toLowerCase();
  if (length > max || (kind === "image" ? !["image/jpeg", "image/png", "image/webp", "image/gif"].includes(type) : !["audio/x-m4a", "audio/mp4", "audio/aac", "audio/mpeg", "application/octet-stream"].includes(type))) {
    await response.body.cancel();
    throw new Error("Unsupported comment media");
  }
  const reader = response.body.getReader();
  const parts: ArrayBuffer[] = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > max) throw new Error("Comment media too large");
      parts.push(Uint8Array.from(value).buffer);
    }
  } finally { await reader.cancel().catch(() => {}); }
  if (!total) throw new Error("Empty comment media");
  return new Blob(parts, { type });
}
