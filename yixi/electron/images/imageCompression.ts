import sharp from "sharp";
import bmp from "bmp-js";
import { open } from "node:fs/promises";
import path from "node:path";

export const MAX_IMAGE_SOURCE_BYTES = 32 * 1024 * 1024;
const MAX_PIXELS = 32_000_000;
const MAX_EDGE = 16384;
type SourceFormat = "jpeg" | "png" | "webp" | "gif" | "bmp" | "avif";
export type ImagePolicy = {
  maxEdge: number;
  maxBytes: number;
  format: "webp" | "jpeg";
  allowed: readonly SourceFormat[];
  animated?: boolean;
};
const basic = ["jpeg", "png", "webp"] as const;
export const imagePolicies = {
  avatar: { maxEdge: 1024, maxBytes: 300 * 1024, format: "webp", allowed: basic },
  playlist: { maxEdge: 1024, maxBytes: 500 * 1024, format: "jpeg", allowed: basic },
  cover: { maxEdge: 1024, maxBytes: 500 * 1024, format: "webp", allowed: [...basic, "gif", "bmp", "avif"] },
  feedback: { maxEdge: 1920, maxBytes: 1024 * 1024, format: "webp", allowed: basic },
  background: { maxEdge: 2048, maxBytes: 1536 * 1024, format: "webp", allowed: [...basic, "gif"], animated: true },
} satisfies Record<string, ImagePolicy>;

function detectFormat(data: Buffer): SourceFormat | null {
  if (data.length >= 3 && data[0] === 255 && data[1] === 216 && data[2] === 255) return "jpeg";
  if (data.subarray(0, 8).equals(Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]))) return "png";
  if (data.toString("ascii", 0, 4) === "RIFF" && data.toString("ascii", 8, 12) === "WEBP") return "webp";
  if (["GIF87a", "GIF89a"].includes(data.toString("ascii", 0, 6))) return "gif";
  if (data.toString("ascii", 0, 2) === "BM") return "bmp";
  if (data.toString("ascii", 4, 8) === "ftyp" && /avif|avis/.test(data.toString("ascii", 8, 64))) return "avif";
  return null;
}

function validateDimensions(width: number, height: number, pages = 1) {
  if (!Number.isSafeInteger(width) || !Number.isSafeInteger(height) || !Number.isSafeInteger(pages)
      || width <= 0 || height <= 0 || pages <= 0 || width > MAX_EDGE || height > MAX_EDGE
      || width * height * pages > MAX_PIXELS) throw new Error("图片尺寸过大或动画帧数过多");
}

export async function readImageSource(filePath: string): Promise<Buffer> {
  const file = await open(filePath, "r");
  let data: Buffer;
  try {
    const info = await file.stat();
    if (!info.isFile() || !info.size || info.size > MAX_IMAGE_SOURCE_BYTES) throw new Error("图片原图无效或超过 32MiB");
    const buffer = Buffer.alloc(info.size + 1);
    let size = 0;
    while (size < buffer.length) {
      const { bytesRead } = await file.read(buffer, size, buffer.length - size, size);
      if (!bytesRead) break;
      size += bytesRead;
    }
    if (size !== info.size) throw new Error("图片文件已变化，请重新选择");
    data = buffer.subarray(0, size);
  } finally {
    await file.close();
  }
  const ext = path.extname(filePath).toLowerCase();
  const actual = detectFormat(data);
  const expected = ext === ".jpg" || ext === ".jpeg" ? "jpeg" : ext.slice(1);
  if (actual !== expected) throw new Error("图片内容与扩展名不一致");
  return data;
}

/** 上传前的统一处理：校验真实格式，先限制解码像素，修正方向并按目标体积重编码。 */
export async function compressImage(data: Buffer, policy: ImagePolicy): Promise<Buffer> {
  if (!data.length || data.length > MAX_IMAGE_SOURCE_BYTES || policy.maxBytes <= 0 || policy.maxEdge <= 0) throw new Error("图片数据无效或超过安全限制");
  const format = detectFormat(data);
  if (!format || !policy.allowed.includes(format)) throw new Error("图片格式不支持");
  try {
    let input = data;
    let raw: { width: number; height: number; channels: 3 } | undefined;
    // libvips 不直接支持 BMP；先验证头部，再转换为 RGB，避免改变投稿原有格式能力。
    if (format === "bmp") {
      if (data.length < 54 || data.readUInt32LE(14) < 40) throw new Error("BMP 文件头无效");
      const width = data.readInt32LE(18);
      const height = Math.abs(data.readInt32LE(22));
      validateDimensions(width, height);
      const compression = data.readUInt32LE(30);
      if (compression !== 0 && compression !== 3) throw new Error("仅支持未压缩或位域 BMP");
      const decoded = bmp.decode(data);
      if (decoded.width !== width || decoded.height !== height || decoded.data.length !== width * height * 4) throw new Error("BMP 解码结果无效");
      input = Buffer.allocUnsafe(width * height * 3);
      for (let i = 0, j = 0; i < decoded.data.length; i += 4, j += 3) {
        input[j] = decoded.data[i + 3];
        input[j + 1] = decoded.data[i + 2];
        input[j + 2] = decoded.data[i + 1];
      }
      raw = { width, height, channels: 3 };
    }
    const options = { limitInputPixels: MAX_PIXELS, animated: policy.animated === true, failOn: "error" as const, ...(raw ? { raw } : {}) };
    const meta = await sharp(input, options).metadata();
    const width = meta.width ?? 0;
    const height = meta.pageHeight ?? meta.height ?? 0;
    validateDimensions(width, height, policy.animated ? (meta.pages ?? 1) : 1);
    let edge = Math.min(policy.maxEdge, Math.max(width, height));
    for (;;) {
      for (const quality of [90, 82, 74, 65, 55]) {
        let image = sharp(input, options).autoOrient().resize({ width: edge, height: edge, fit: "inside", withoutEnlargement: true });
        image = policy.format === "jpeg"
          ? image.flatten({ background: "#ffffff" }).jpeg({ quality, mozjpeg: true })
          : image.webp({ quality, effort: 3 });
        const encoded = await image.toBuffer();
        if (encoded.length && encoded.length <= policy.maxBytes) return encoded;
      }
      if (edge <= 256) throw new Error("图片无法压缩到目标大小");
      edge = Math.max(1, Math.floor(edge * 0.75));
    }
  } catch (error) {
    throw new Error("图片处理失败，请选择其他图片", { cause: error });
  }
}
