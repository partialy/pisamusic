import type { CompressionMimeType } from "../api/files";

export type ImageCompressionOptions = { mimeType: CompressionMimeType; quality: number };
const PREFERENCES_KEY = "pisa-admin:file-image-compression";
const defaults: ImageCompressionOptions = { mimeType: "image/webp", quality: 90 };

export function readImageCompressionOptions(): ImageCompressionOptions {
  try {
    const options = JSON.parse(localStorage.getItem(PREFERENCES_KEY) ?? "null") as ImageCompressionOptions | null;
    if (options && (options.mimeType === "image/webp" || options.mimeType === "image/jpeg") &&
      Number.isInteger(options.quality) && options.quality >= 1 && options.quality <= 100) return options;
  } catch {
    return defaults;
  }
  return defaults;
}

export function rememberImageCompressionOptions(options: ImageCompressionOptions) {
  try { localStorage.setItem(PREFERENCES_KEY, JSON.stringify(options)); } catch { /* 浏览器可能禁用本地存储 */ }
}

export async function compressManagedImage(source: Blob, options: ImageCompressionOptions,
  maxBytes: number, maxEdge: number, signal: AbortSignal) {
  const { mimeType, quality } = options;
  const image = typeof createImageBitmap === "function" ? await createImageBitmap(source).catch(() => undefined) : undefined;
  let imageUrl: string | undefined;
  try {
    signal.throwIfAborted();
    let drawable: CanvasImageSource;
    let width: number;
    let height: number;
    if (image) {
      drawable = image;
      ({ width, height } = image);
    } else {
      const fallback = new Image();
      imageUrl = URL.createObjectURL(source);
      fallback.src = imageUrl;
      await fallback.decode().catch(() => { throw new Error("当前浏览器无法解码该图片格式"); });
      drawable = fallback;
      width = fallback.naturalWidth;
      height = fallback.naturalHeight;
    }
    signal.throwIfAborted();
    const canvas = document.createElement("canvas");
    const ratio = Math.min(1, maxEdge / Math.max(width, height));
    canvas.width = Math.max(1, Math.round(width * ratio));
    canvas.height = Math.max(1, Math.round(height * ratio));
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("当前浏览器无法压缩图片");
    if (mimeType === "image/jpeg") {
      ctx.fillStyle = "#fff";
      ctx.fillRect(0, 0, canvas.width, canvas.height);
    }
    ctx.drawImage(drawable, 0, 0, canvas.width, canvas.height);
    const output = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, mimeType, quality / 100));
    signal.throwIfAborted();
    if (output?.type !== mimeType) throw new Error("当前浏览器不支持生成所选图片格式");
    if (!output.size || output.size > maxBytes || output.size >= source.size) {
      throw new Error("当前配置未得到符合体积限制的更小图片，请降低质量或长边上限");
    }
    const extension = mimeType === "image/jpeg" ? "jpg" : "webp";
    return { originalSize: { width, height }, newSize: { width: canvas.width, height: canvas.height },
      file: new File([output], "compressed." + extension, { type: mimeType }) };
  } finally {
    image?.close();
    if (imageUrl) URL.revokeObjectURL(imageUrl);
  }
}
