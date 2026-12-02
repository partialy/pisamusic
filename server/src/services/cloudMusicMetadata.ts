import { r2Endpoint } from "../config/storageEnvironment";
import path from "node:path";
import {
  CLOUD_MUSIC_DEFAULT_COVER_PATH,
  detectCoverMimeType,
  getCloudMusicAudioMaxBytes,
  getCloudMusicCoverMaxBytes,
  requireCloudMusicAssetExtension,
  type CloudMusicCoverMimeType,
} from "./cloudMusicAssets";

export type MetadataExtractInput = {
  signedUrl: string;
  fileName: string;
  expectedSize: number;
};

export type CloudMusicExtractedCover = {
  data: Buffer;
  mimeType: CloudMusicCoverMimeType;
};

export type CloudMusicExtractedMetadata = {
  title: string;
  artist: string;
  album: string;
  durationMs: number;
  format: string;
  codec: string;
  bitrate: number;
  sampleRate: number;
  channels: number;
  year: number | null;
  trackNo: number | null;
  metadata: Record<string, string | number | boolean | null | string[]>;
  warnings: string[];
  embeddedCover: CloudMusicExtractedCover | null;
};

function requireExpectedSize(expectedSize: number, maxSize: number): void {
  if (!Number.isSafeInteger(expectedSize) || expectedSize <= 0) throw new Error("临时下载声明大小不正确");
  if (expectedSize > maxSize) throw new Error("临时下载文件超过大小限制");
}

function configuredDownloadHosts(): Set<string> {
  const hosts = new Set<string>();
  for (const name of ["QINIU_DOMAIN", "QINIU_DOMAIN_CDN", "QINIU_PUBLIC_IMAGE_DOMAIN", "QINIU_PUBLIC_IMAGE_DOMAIN_CDN", "R2_PUBLIC_FILE_DOMAIN"] as const) {
    const raw = String(process.env[name] ?? "").trim();
    if (!raw) continue;
    const candidate = raw.startsWith("//") ? `https:${raw}` : /^[a-z][a-z\d+.-]*:\/\//i.test(raw) ? raw : `https://${raw}`;
    let configured: URL;
    try {
      configured = new URL(candidate);
    } catch {
      throw new Error(`对象下载域名配置无效：${name}`);
    }
    if (configured.protocol !== "https:" || !configured.host || configured.username || configured.password) {
      throw new Error(`对象下载域名配置无效：${name} 必须是不含认证信息的 HTTPS 地址`);
    }
    hosts.add(configured.host.toLowerCase());
  }
  if (process.env.R2_ACCOUNT_ID || process.env.R2_ENDPOINT) {
    try { hosts.add(new URL(r2Endpoint()).host.toLowerCase()); }
    catch { /* 未启用的 R2 配置不影响七牛历史对象读取 */ }
  }
  if (hosts.size === 0) throw new Error("缺少对象下载域名配置");
  return hosts;
}

export function validateCloudMusicSignedUrl(signedUrl: string): string {
  let url: URL;
  try {
    url = new URL(signedUrl);
  } catch {
    throw new Error("对象临时下载 URL 无效");
  }
  if (url.protocol !== "https:") throw new Error("对象临时下载 URL 仅允许 HTTPS");
  if (!url.host || url.username || url.password) throw new Error("对象临时下载 URL 不允许认证信息");
  if (!configuredDownloadHosts().has(url.host.toLowerCase())) throw new Error("对象临时下载 URL host 不在配置白名单");
  return url.toString();
}

export async function readCloudMusicDownload(
  input: Pick<MetadataExtractInput, "signedUrl" | "expectedSize">,
  maxSize: number,
  onChunk: (chunk: Uint8Array) => void | Promise<void>,
  timeoutMs: number,
): Promise<void> {
  requireExpectedSize(input.expectedSize, maxSize);
  const signedUrl = validateCloudMusicSignedUrl(input.signedUrl);
  const abortController = new AbortController();
  const timer = setTimeout(() => abortController.abort(), timeoutMs);
  try {
    const response = await fetch(signedUrl, {
      signal: abortController.signal,
      redirect: "error",
      headers: { "Accept-Encoding": "identity" },
    });
    if (!response.ok) throw new Error(`临时下载失败：HTTP ${response.status}`);
    if (!response.body) throw new Error("临时下载响应没有文件内容");

    const streamReader = response.body.getReader();
    let received = 0;
    while (true) {
      const { done, value } = await streamReader.read();
      if (done) break;
      received += value.byteLength;
      if (received > input.expectedSize) throw new Error("临时下载累计字节超过限制");
      await onChunk(value);
    }
    if (received !== input.expectedSize) throw new Error("临时下载累计字节与预期不一致");
  } finally {
    clearTimeout(timer);
    abortController.abort();
  }
}

async function parseCloudAudio(input: MetadataExtractInput, maxSize: number) {
  requireExpectedSize(input.expectedSize, maxSize);
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 300_000);
  try {
    const response = await fetch(validateCloudMusicSignedUrl(input.signedUrl), {
      signal: controller.signal, redirect: "error", headers: { "Accept-Encoding": "identity" },
    });
    if (!response.ok || !response.body) throw new Error("读取音频失败：HTTP " + response.status);
    const contentLength = response.headers.get("content-length");
    if (contentLength !== null && Number(contentLength) !== input.expectedSize) throw new Error("音频大小与预登记不一致");
    let received = 0;
    const reader = response.body.pipeThrough(new TransformStream<Uint8Array, Uint8Array>({
      transform(chunk, output) {
        received += chunk.byteLength;
        if (received > input.expectedSize) throw new Error("音频累计字节超过限制");
        output.enqueue(chunk);
      },
      flush() {
        if (received !== input.expectedSize) throw new Error("音频累计字节与预期不一致");
      },
    }));
    const { parseWebStream } = await import("music-metadata");
    return await parseWebStream(reader, { path: input.fileName, size: input.expectedSize }, { duration: true });
  } finally {
    clearTimeout(timer);
    controller.abort();
  }
}

function finiteNumber(value: unknown): number {
  const number = Number(value);
  return Number.isFinite(number) && number > 0 ? number : 0;
}

function optionalInteger(value: unknown): number | null {
  const number = Number(value);
  return Number.isInteger(number) && number > 0 ? number : null;
}

function warningMessage(value: unknown): string {
  if (typeof value === "string") return value.trim();
  if (value && typeof value === "object" && "message" in value) return String(value.message ?? "").trim();
  return "";
}

export async function extractCloudMusicMetadata(input: MetadataExtractInput): Promise<CloudMusicExtractedMetadata> {
  requireCloudMusicAssetExtension("audio", input.fileName);
  const audioMaxBytes = getCloudMusicAudioMaxBytes();
  const coverMaxBytes = getCloudMusicCoverMaxBytes();
  const parsed = await parseCloudAudio(input, audioMaxBytes);
  {
    const { common, format } = parsed;
    const ext = path.extname(input.fileName);
    const artists = common.artists
      ?.map((artist) => artist.trim())
      .filter(Boolean)
      .join(" / ");
    const warnings = (parsed.quality.warnings ?? []).map(warningMessage).filter(Boolean);

    let embeddedCover: CloudMusicExtractedCover | null = null;
    const picture = common.picture?.[0];
    if (picture) {
      try {
        const data = Buffer.from(picture.data);
        const detectedMimeType = detectCoverMimeType(data);
        if (!detectedMimeType) throw new Error("无法识别内嵌封面图片");
        if (data.byteLength > coverMaxBytes) {
          const maxMb = Number((coverMaxBytes / (1024 * 1024)).toFixed(2));
          throw new Error(`内嵌封面超过 ${maxMb} MiB`);
        }
        embeddedCover = { data, mimeType: detectedMimeType };
      } catch (error) {
        warnings.push(`内嵌封面已忽略：${error instanceof Error ? error.message : String(error)}`);
      }
    } else {
      warnings.push("未发现内嵌封面，使用默认封面");
    }

    const durationMs = Math.max(0, Math.round(finiteNumber(format.duration) * 1000));
    const bitrate = Math.max(0, Math.round(finiteNumber(format.bitrate)));
    const sampleRate = Math.max(0, Math.round(finiteNumber(format.sampleRate)));
    const channels = Math.max(0, Math.round(finiteNumber(format.numberOfChannels)));
    const normalizedFormat = String(format.container ?? "").trim().toLowerCase() || ext.slice(1).toLowerCase();
    const codec = String(format.codec ?? "").trim().toLowerCase();
    const metadata: CloudMusicExtractedMetadata["metadata"] = {
      lossless: Boolean(format.lossless),
      numberOfSamples: Math.max(0, Math.round(finiteNumber(format.numberOfSamples))),
      tagTypes: Array.isArray(format.tagTypes) ? format.tagTypes.join(",") : "",
      coverFallback: embeddedCover ? "" : CLOUD_MUSIC_DEFAULT_COVER_PATH,
      warnings,
    };

    return {
      title: common.title?.trim() || path.basename(input.fileName, ext),
      artist: artists || common.artist?.trim() || "未知歌手",
      album: common.album?.trim() || "",
      durationMs,
      format: normalizedFormat,
      codec,
      bitrate,
      sampleRate,
      channels,
      year: optionalInteger(common.year),
      trackNo: optionalInteger(common.track?.no),
      metadata,
      warnings,
      embeddedCover,
    };
  }
}

export async function readCloudMusicCoverMimeType(input: MetadataExtractInput): Promise<CloudMusicCoverMimeType> {
  const header = Buffer.alloc(Math.min(input.expectedSize, 32));
  let length = 0;
  await readCloudMusicDownload(input, getCloudMusicCoverMaxBytes(), chunk => {
    const copy = Math.min(header.length - length, chunk.byteLength);
    if (copy > 0) { header.set(chunk.subarray(0, copy), length); length += copy; }
  }, 30_000);
  const mimeType = detectCoverMimeType(header);
  if (!mimeType) throw new Error("无法识别封面图片，支持 JPEG、PNG、WebP、GIF、BMP、AVIF");
  return mimeType;
}
