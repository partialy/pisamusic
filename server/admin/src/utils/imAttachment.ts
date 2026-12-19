import type { AdminImConfig, ImAttachmentFilterMode } from "../types/im";

const IM_IMAGE_COMPRESS_SKIP_BYTES = 300 * 1024;
const IM_IMAGE_COMPRESS_MAX_EDGE = 1920;
const IM_IMAGE_COMPRESS_QUALITY = 0.9;

const KNOWN_IMAGE_EXTS = new Set([
  "jpg",
  "jpeg",
  "png",
  "webp",
  "gif",
  "bmp",
  "avif",
  "heic",
  "heif",
  "svg",
]);

export function normalizeExtension(raw: string): string {
  const cleaned = raw.trim().replace(/^\.+/, "").toLowerCase();
  if (!cleaned || !/^[a-z0-9]{1,16}$/.test(cleaned)) return "";
  return cleaned;
}

export function extractFileExtension(file: File): string {
  const name = file.name.trim();
  const dot = name.lastIndexOf(".");
  if (dot > 0 && dot < name.length - 1) {
    const ext = normalizeExtension(name.slice(dot + 1));
    if (ext) return ext;
  }
  const mime = (file.type || "").toLowerCase();
  if (mime === "image/jpeg") return "jpg";
  if (mime === "image/png") return "png";
  if (mime === "image/webp") return "webp";
  if (mime === "image/gif") return "gif";
  if (mime === "application/pdf") return "pdf";
  return "";
}

function extensionAliases(ext: string): string[] {
  if (ext === "jpg" || ext === "jpeg") return ["jpg", "jpeg"];
  if (ext === "tif" || ext === "tiff") return ["tif", "tiff"];
  return ext ? [ext] : [];
}

export function isExtensionAllowed(
  ext: string,
  mode: ImAttachmentFilterMode,
  filterTypes: readonly string[],
): boolean {
  const set = new Set<string>();
  for (const item of filterTypes) {
    const norm = normalizeExtension(item);
    if (norm) {
      for (const alias of extensionAliases(norm)) set.add(alias);
    }
  }
  const candidate = normalizeExtension(ext);
  const matched = candidate ? extensionAliases(candidate).some((a) => set.has(a)) : false;
  if (mode === "whitelist") {
    if (set.size === 0) return false;
    return matched;
  }
  if (set.size === 0) return true;
  return !matched;
}

export function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  if (bytes >= 1024 * 1024 * 1024) {
    const gb = bytes / (1024 * 1024 * 1024);
    return `${gb >= 10 ? gb.toFixed(1) : gb.toFixed(2)} GB`;
  }
  if (bytes >= 1024 * 1024) {
    const mb = bytes / (1024 * 1024);
    return `${mb >= 10 ? mb.toFixed(1) : mb.toFixed(2)} MB`;
  }
  if (bytes >= 1024) {
    return `${Math.round(bytes / 1024)} KB`;
  }
  return `${bytes} B`;
}

export function validateAttachmentBeforeUpload(
  file: File,
  kind: "image" | "file",
  config: AdminImConfig | null,
): string | null {
  const ext = extractFileExtension(file);
  const maxBytes = kind === "image"
    ? (config?.imageMaxSizeBytes ?? 10 * 1024 * 1024)
    : (config?.fileMaxSizeBytes ?? 1024 * 1024 * 1024);
  const filterMode = config?.attachmentFilterMode ?? "blacklist";
  const filterTypes = config?.attachmentFilterTypes ?? [];

  if (file.size <= 0) {
    return "文件为空，无法发送";
  }
  if (file.size > maxBytes) {
    return `${kind === "image" ? "图片" : "文件"}大小不能超过 ${formatFileSize(maxBytes)}`;
  }
  if (kind === "image" && (!ext || !KNOWN_IMAGE_EXTS.has(ext))) {
    return "仅支持发送常见图片格式（JPG/PNG/WebP/GIF 等）";
  }
  if (!isExtensionAllowed(ext, filterMode, filterTypes)) {
    if (filterMode === "whitelist" && filterTypes.length === 0) {
      return "当前启用了白名单且未配置允许的文件类型，暂不可发送";
    }
    return `当前策略不允许发送 ${ext ? `.${ext}` : "无扩展名"} 类型`;
  }
  return null;
}

export interface PreparedImageResult {
  file: File;
  width?: number;
  height?: number;
  isOriginal: boolean;
}

async function readImageDimensions(blob: Blob): Promise<{ width?: number; height?: number }> {
  try {
    if (typeof createImageBitmap === "function") {
      const bitmap = await createImageBitmap(blob);
      try {
        return { width: bitmap.width, height: bitmap.height };
      } finally {
        bitmap.close();
      }
    }
  } catch {
    // fallback to HTMLImageElement
  }
  return new Promise((resolve) => {
    const img = new Image();
    const url = URL.createObjectURL(blob);
    img.onload = () => {
      URL.revokeObjectURL(url);
      resolve({ width: img.naturalWidth || undefined, height: img.naturalHeight || undefined });
    };
    img.onerror = () => {
      URL.revokeObjectURL(url);
      resolve({});
    };
    img.src = url;
  });
}

/**
 * 准备 IM 图片：
 * - 勾选原图、GIF 动图、SVG 或体积 < 300KB 时直接发送原文件；
 * - 其余图片默认按 WebP 90% 质量 + 最长边 1920px 压缩，若压缩后未变小则回退原图。
 */
export async function prepareImImageForUpload(
  source: File,
  sendOriginal: boolean,
): Promise<PreparedImageResult> {
  const ext = extractFileExtension(source);
  const isGifOrSvg = ext === "gif" || ext === "svg" || source.type === "image/gif" || source.type === "image/svg+xml";

  if (sendOriginal || isGifOrSvg || source.size < IM_IMAGE_COMPRESS_SKIP_BYTES) {
    const dims = await readImageDimensions(source);
    return {
      file: source,
      width: dims.width,
      height: dims.height,
      isOriginal: sendOriginal || isGifOrSvg || source.size < IM_IMAGE_COMPRESS_SKIP_BYTES,
    };
  }

  let bitmap: ImageBitmap | undefined;
  let objectUrl: string | undefined;
  try {
    let drawable: CanvasImageSource;
    let origW: number;
    let origH: number;
    if (typeof createImageBitmap === "function") {
      bitmap = await createImageBitmap(source);
      drawable = bitmap;
      origW = bitmap.width;
      origH = bitmap.height;
    } else {
      const img = new Image();
      objectUrl = URL.createObjectURL(source);
      img.src = objectUrl;
      await img.decode();
      drawable = img;
      origW = img.naturalWidth;
      origH = img.naturalHeight;
    }

    const ratio = Math.min(1, IM_IMAGE_COMPRESS_MAX_EDGE / Math.max(origW, origH));
    const targetW = Math.max(1, Math.round(origW * ratio));
    const targetH = Math.max(1, Math.round(origH * ratio));
    const canvas = document.createElement("canvas");
    canvas.width = targetW;
    canvas.height = targetH;
    const ctx = canvas.getContext("2d");
    if (!ctx) {
      return { file: source, width: origW, height: origH, isOriginal: true };
    }
    ctx.drawImage(drawable, 0, 0, targetW, targetH);

    const blob = await new Promise<Blob | null>((resolve) =>
      canvas.toBlob(resolve, "image/webp", IM_IMAGE_COMPRESS_QUALITY),
    );
    if (!blob || blob.type !== "image/webp" || blob.size <= 0 || blob.size >= source.size) {
      return { file: source, width: origW, height: origH, isOriginal: true };
    }

    const baseName = source.name.replace(/\.[^.]+$/, "") || "image";
    const compressedFile = new File([blob], `${baseName}.webp`, { type: "image/webp" });
    return {
      file: compressedFile,
      width: targetW,
      height: targetH,
      isOriginal: false,
    };
  } catch {
    const dims = await readImageDimensions(source);
    return { file: source, width: dims.width, height: dims.height, isOriginal: true };
  } finally {
    bitmap?.close();
    if (objectUrl) URL.revokeObjectURL(objectUrl);
  }
}
