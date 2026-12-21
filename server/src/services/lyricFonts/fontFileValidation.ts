import { createHash } from "node:crypto";

export const MAX_LYRIC_FONT_BYTES = 25 * 1024 * 1024;
export type LyricFontFormat = "ttf" | "otf";
export type LyricFontVariant = "regular" | "bold";

export class LyricFontValidationError extends Error {
  constructor(message: string) {
    super(message);
  }
}

export function safeFontId(raw: unknown): raw is string {
  return typeof raw === "string" && /^[a-z0-9][a-z0-9_-]{1,47}$/.test(raw);
}

export function detectFontFormat(bytes: Buffer): LyricFontFormat {
  if (bytes.length < 4) {
    throw new LyricFontValidationError("字体文件内容过短或已损坏");
  }
  const b0 = bytes[0];
  const b1 = bytes[1];
  const b2 = bytes[2];
  const b3 = bytes[3];
  const tag = bytes.subarray(0, 4).toString("ascii");
  if (b0 === 0x00 && b1 === 0x01 && b2 === 0x00 && b3 === 0x00) {
    return "ttf";
  }
  if (tag === "true") {
    return "ttf";
  }
  if (tag === "OTTO") {
    return "otf";
  }
  if (tag === "ttcf") {
    throw new LyricFontValidationError("暂不支持 TTC 字体合集，请转换为单文件 TTF 或 OTF");
  }
  throw new LyricFontValidationError("不支持的字体文件格式，请上传有效的 TTF 或 OTF 文件");
}

export function mimeTypeForFontFormat(format: LyricFontFormat): string {
  return format === "otf" ? "font/otf" : "font/ttf";
}

export function validateFontHeader(bytes: Buffer, fileName?: string): LyricFontFormat {
  const format = detectFontFormat(bytes);
  if (fileName) {
    const lower = fileName.trim().toLowerCase();
    const ext = lower.endsWith(".otf") ? "otf" : lower.endsWith(".ttf") ? "ttf" : null;
    if (!ext) {
      throw new LyricFontValidationError("仅支持 .ttf 或 .otf 字体文件");
    }
    if (ext !== format) {
      throw new LyricFontValidationError(`文件扩展名 (.${ext}) 与实际字体格式 (${format.toUpperCase()}) 不一致`);
    }
  }
  return format;
}

export function validateFontBuffer(bytes: Buffer, fileName?: string) {
  if (!bytes || bytes.length < 1 || bytes.length > MAX_LYRIC_FONT_BYTES) {
    throw new LyricFontValidationError("字体文件大小须在 1 字节至 25 MiB 之间");
  }
  const format = validateFontHeader(bytes, fileName);
  const sha256 = createHash("sha256").update(bytes).digest("hex");
  return {
    format,
    mimeType: mimeTypeForFontFormat(format),
    sha256,
    sizeBytes: bytes.length,
  };
}
