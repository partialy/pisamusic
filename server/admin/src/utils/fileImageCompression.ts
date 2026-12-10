const MAX_EDGE = 1024;

export async function compressManagedImage(source: Blob, mimeType: "image/jpeg" | "image/webp", maxBytes: number, signal: AbortSignal) {
  const bitmap = await createImageBitmap(source);
  try {
    signal.throwIfAborted();
    const { width, height } = bitmap;
    const canvas = document.createElement("canvas");
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("当前浏览器无法压缩图片");
    const ratio = Math.min(1, MAX_EDGE / Math.max(width, height));
    for (const scale of [1, 0.85, 0.7, 0.55, 0.4]) {
      canvas.width = Math.max(1, Math.round(width * ratio * scale));
      canvas.height = Math.max(1, Math.round(height * ratio * scale));
      if (mimeType === "image/jpeg") {
        ctx.fillStyle = "#fff";
        ctx.fillRect(0, 0, canvas.width, canvas.height);
      }
      ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
      for (const quality of [0.9, 0.8, 0.7, 0.6, 0.5]) {
        signal.throwIfAborted();
        const output = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, mimeType, quality));
        if (output?.type !== mimeType) throw new Error("当前浏览器不支持生成所需图片格式");
        if (output.size > 0 && output.size <= maxBytes && output.size < source.size) {
          const extension = mimeType === "image/jpeg" ? "jpg" : "webp";
          return { originalSize: { width, height }, newSize: { width: canvas.width, height: canvas.height },
            file: new File([output], "compressed." + extension, { type: mimeType }) };
        }
      }
    }
    throw new Error("未找到更小的压缩结果");
  } finally {
    bitmap.close();
  }
}
