import { createHash } from "node:crypto";
import { open, mkdir, stat, writeFile, copyFile } from "node:fs/promises";
import path from "node:path";
import sharp from "sharp";
import { dialog, shell } from "electron";
import {
  IM_IMAGE_COMPRESS_MAX_EDGE,
  IM_IMAGE_COMPRESS_QUALITY,
  extractImExtension,
  shouldSkipImImageCompression,
  validateImAttachment,
  type ImAttachmentPolicyDto,
  type ImAttachmentUploadResult,
} from "../../src/types/im";
import { getAppDataPath } from "../core/appPaths";
import { diagnosticFetch } from "../clientLogs/diagnosticFetch";
import { storageHttpsAddress, uploadStorageObject } from "../system/uploadStorageObject";
import {
  abortImUpload,
  completeImAttachmentUpload,
  createImAttachmentToken,
  requestImUploadParts,
} from "./imClient";

const MAX_PIXELS = 32_000_000;
const PART_BATCH_SIZE = 8;
const PART_MAX_RETRIES = 3;

export interface ImUploadAttachmentInput {
  uploadId: string;
  conversationId: string;
  kind: "image" | "file";
  fileName: string;
  mimeType: string;
  data?: ArrayBuffer;
  filePath?: string;
  sendOriginal?: boolean;
  policy?: Partial<ImAttachmentPolicyDto> | null;
}

export interface ImPickedLocalFile {
  filePath: string;
  fileName: string;
  fileSize: number;
  mimeType: string;
}

function guessMimeFromExt(ext: string, kind: "image" | "file"): string {
  const map: Record<string, string> = {
    jpg: "image/jpeg",
    jpeg: "image/jpeg",
    png: "image/png",
    webp: "image/webp",
    gif: "image/gif",
    bmp: "image/bmp",
    avif: "image/avif",
    svg: "image/svg+xml",
    pdf: "application/pdf",
    zip: "application/zip",
    txt: "text/plain",
    json: "application/json",
    mp3: "audio/mpeg",
    flac: "audio/flac",
    mp4: "video/mp4",
  };
  return map[ext] || (kind === "image" ? "image/jpeg" : "application/octet-stream");
}

async function compressImImage(
  input: Buffer,
  originalName: string,
): Promise<{ buffer: Buffer; fileName: string; mimeType: string; width: number; height: number } | null> {
  try {
    const pipeline = sharp(input, { limitInputPixels: MAX_PIXELS, failOn: "error" })
      .rotate()
      .resize({
        width: IM_IMAGE_COMPRESS_MAX_EDGE,
        height: IM_IMAGE_COMPRESS_MAX_EDGE,
        fit: "inside",
        withoutEnlargement: true,
      })
      .webp({ quality: IM_IMAGE_COMPRESS_QUALITY, effort: 3 });
    const { data, info } = await pipeline.toBuffer({ resolveWithObject: true });
    if (!data.length || data.length >= input.length) return null;
    const baseName = originalName.replace(/\.[^.]+$/, "") || "image";
    return {
      buffer: data,
      fileName: `${baseName}.webp`,
      mimeType: "image/webp",
      width: info.width,
      height: info.height,
    };
  } catch {
    return null;
  }
}

async function readImageDimensions(input: Buffer): Promise<{ width?: number; height?: number }> {
  try {
    const meta = await sharp(input, { limitInputPixels: MAX_PIXELS }).metadata();
    const swapped = meta.orientation && meta.orientation >= 5 && meta.orientation <= 8;
    const w = swapped ? meta.height : meta.width;
    const h = swapped ? meta.width : meta.height;
    return { width: w && w > 0 ? w : undefined, height: h && h > 0 ? h : undefined };
  } catch {
    return {};
  }
}

async function putPartWithRetry(url: string, body: Buffer): Promise<void> {
  const safeUrl = storageHttpsAddress(url);
  let lastError: unknown;
  for (let attempt = 1; attempt <= PART_MAX_RETRIES; attempt++) {
    try {
      const res = await diagnosticFetch(
        safeUrl,
        {
          method: "PUT",
          body: new Uint8Array(body),
          redirect: "error",
          signal: AbortSignal.timeout(90_000),
        },
        fetch,
        true,
      );
      if (res.ok || res.status === 412) return;
      lastError = new Error(`分片上传失败：HTTP ${res.status}`);
    } catch (err) {
      lastError = err;
    }
    if (attempt < PART_MAX_RETRIES) {
      await new Promise((r) => setTimeout(r, attempt * 600));
    }
  }
  throw lastError instanceof Error ? lastError : new Error("分片上传失败");
}

async function readChunkFromFile(filePath: string, offset: number, length: number): Promise<Buffer> {
  const fh = await open(filePath, "r");
  try {
    const buf = Buffer.allocUnsafe(length);
    let readTotal = 0;
    while (readTotal < length) {
      const { bytesRead } = await fh.read(buf, readTotal, length - readTotal, offset + readTotal);
      if (bytesRead <= 0) break;
      readTotal += bytesRead;
    }
    return buf.subarray(0, readTotal);
  } finally {
    await fh.close();
  }
}

export async function pickLocalFileForIm(): Promise<ImPickedLocalFile | null> {
  const result = await dialog.showOpenDialog({
    title: "选择要发送的文件",
    properties: ["openFile"],
  });
  if (result.canceled || !result.filePaths.length) return null;
  const filePath = result.filePaths[0];
  const info = await stat(filePath);
  if (!info.isFile()) throw new Error("请选择有效的文件");
  const fileName = path.basename(filePath);
  const ext = extractImExtension(fileName);
  return {
    filePath,
    fileName,
    fileSize: info.size,
    mimeType: guessMimeFromExt(ext, "file"),
  };
}

export async function uploadImAttachment(
  input: ImUploadAttachmentInput,
  onProgress: (percent: number) => void,
): Promise<ImAttachmentUploadResult> {
  const kind = input.kind;
  let sourcePath = input.filePath?.trim() || "";
  let inMemoryBuffer: Buffer | null = input.data ? Buffer.from(input.data) : null;
  let fileName = (input.fileName || (sourcePath ? path.basename(sourcePath) : "")).trim() || (kind === "image" ? "image.jpg" : "file.bin");
  let fileSize = 0;

  if (inMemoryBuffer) {
    fileSize = inMemoryBuffer.byteLength;
  } else if (sourcePath) {
    const info = await stat(sourcePath);
    if (!info.isFile()) throw new Error("待上传文件不存在");
    fileSize = info.size;
  } else {
    throw new Error("缺少上传文件数据");
  }

  const ext = extractImExtension(fileName, input.mimeType);
  let mimeType = (input.mimeType || "").trim() || guessMimeFromExt(ext, kind);

  const preErr = validateImAttachment({
    kind,
    fileName,
    mimeType,
    fileSize,
    policy: input.policy,
  });
  if (preErr) throw new Error(preErr);

  let width: number | undefined;
  let height: number | undefined;
  let isOriginal: boolean | undefined;

  if (kind === "image") {
    if (!inMemoryBuffer && sourcePath) {
      inMemoryBuffer = await readChunkFromFile(sourcePath, 0, fileSize);
      sourcePath = "";
    }
    if (!inMemoryBuffer) throw new Error("读取图片失败");

    const skipCompress = shouldSkipImImageCompression({
      ext,
      mimeType,
      fileSize,
      sendOriginal: Boolean(input.sendOriginal),
      policy: input.policy,
    });

    if (!skipCompress) {
      const compressed = await compressImImage(inMemoryBuffer, fileName);
      if (compressed) {
        const postErr = validateImAttachment({
          kind: "image",
          fileName: compressed.fileName,
          mimeType: compressed.mimeType,
          fileSize: compressed.buffer.byteLength,
          policy: input.policy,
        });
        if (postErr) throw new Error(postErr);
        inMemoryBuffer = compressed.buffer;
        fileName = compressed.fileName;
        mimeType = compressed.mimeType;
        fileSize = compressed.buffer.byteLength;
        width = compressed.width;
        height = compressed.height;
        isOriginal = false;
      } else {
        const dims = await readImageDimensions(inMemoryBuffer);
        width = dims.width;
        height = dims.height;
        isOriginal = true;
      }
    } else {
      const dims = await readImageDimensions(inMemoryBuffer);
      width = dims.width;
      height = dims.height;
      isOriginal = true;
    }
  }

  onProgress(3);

  const ticket = await createImAttachmentToken({
    conversationId: input.conversationId,
    kind,
    fileName,
    fileSize,
    mimeType,
  });
  const sessionId = ticket.sessionId;
  if (!sessionId) throw new Error("服务端未返回有效上传会话标识");

  try {
    if (ticket.method === "MULTIPART") {
      const partSize = Math.max(5 * 1024 * 1024, ticket.partSize || 8 * 1024 * 1024);
      const partCount = Math.max(1, ticket.partCount || Math.ceil(fileSize / partSize));
      let uploadedBytes = 0;

      for (let startPart = 1; startPart <= partCount; startPart += PART_BATCH_SIZE) {
        const batchNums: number[] = [];
        for (let p = startPart; p < startPart + PART_BATCH_SIZE && p <= partCount; p++) {
          batchNums.push(p);
        }
        const signedParts = await requestImUploadParts(sessionId, batchNums);
        const urlMap = new Map(signedParts.map((p) => [p.partNumber, p.uploadUrl]));
        for (const partNo of batchNums) {
          const uploadUrl = urlMap.get(partNo);
          if (!uploadUrl) throw new Error(`缺少分片 #${partNo} 上传凭证`);
          const offset = (partNo - 1) * partSize;
          const chunkLen = Math.min(partSize, fileSize - offset);
          const chunk = inMemoryBuffer
            ? inMemoryBuffer.subarray(offset, offset + chunkLen)
            : await readChunkFromFile(sourcePath, offset, chunkLen);
          await putPartWithRetry(uploadUrl, chunk);
          uploadedBytes += chunk.byteLength;
          onProgress(Math.min(96, Math.max(5, Math.round((uploadedBytes / fileSize) * 92) + 4)));
        }
      }
    } else {
      const payloadBuf = inMemoryBuffer ?? (await readChunkFromFile(sourcePath, 0, fileSize));
      onProgress(24);
      await uploadStorageObject(
        ticket,
        payloadBuf.buffer.slice(payloadBuf.byteOffset, payloadBuf.byteOffset + payloadBuf.byteLength) as ArrayBuffer,
        fileName,
        mimeType,
      );
      onProgress(92);
    }

    const completed = await completeImAttachmentUpload({
      conversationId: input.conversationId,
      kind,
      sessionId,
      fileName,
      width,
      height,
      isOriginal,
    });
    onProgress(100);
    return completed;
  } catch (error) {
    await abortImUpload(sessionId);
    throw error;
  }
}

function sanitizeLocalName(raw: string): string {
  const base = path.basename(raw || "file").replace(/[<>:"/\\|?*\x00-\x1f]/g, "_").trim();
  return base.slice(0, 120) || "attachment";
}

function assertDownloadUrl(raw: string): string {
  const url = new URL(raw);
  const isLocalHttp =
    url.protocol === "http:" && (url.hostname === "127.0.0.1" || url.hostname === "localhost");
  if (url.protocol !== "https:" && !isLocalHttp) {
    throw new Error("附件下载地址协议不受支持");
  }
  return url.toString();
}

async function ensureCachedAttachment(url: string, fileName: string, fileId?: string): Promise<string> {
  const safeUrl = assertDownloadUrl(url);
  const dir = getAppDataPath("im_files");
  await mkdir(dir, { recursive: true });
  const hash = createHash("sha256").update(fileId || safeUrl).digest("hex").slice(0, 14);
  const target = path.join(dir, `${hash}_${sanitizeLocalName(fileName)}`);
  try {
    const existing = await stat(target);
    if (existing.isFile() && existing.size > 0) return target;
  } catch {
    // not cached yet
  }
  const res = await diagnosticFetch(
    safeUrl,
    { method: "GET", signal: AbortSignal.timeout(120_000) },
    fetch,
    true,
  );
  if (!res.ok) throw new Error(`下载附件失败：HTTP ${res.status}`);
  const arr = await res.arrayBuffer();
  await writeFile(target, Buffer.from(arr));
  return target;
}

export async function handleImAttachmentFileAction(params: {
  url: string;
  fileName: string;
  fileId?: string;
  action: "open" | "reveal" | "save-as";
}): Promise<{ ok: boolean; path?: string; canceled?: boolean }> {
  const localPath = await ensureCachedAttachment(params.url, params.fileName, params.fileId);
  if (params.action === "open") {
    const errMsg = await shell.openPath(localPath);
    if (errMsg) throw new Error(errMsg);
    return { ok: true, path: localPath };
  }
  if (params.action === "reveal") {
    shell.showItemInFolder(localPath);
    return { ok: true, path: localPath };
  }
  const saved = await dialog.showSaveDialog({
    title: "另存为",
    defaultPath: sanitizeLocalName(params.fileName),
  });
  if (saved.canceled || !saved.filePath) {
    return { ok: false, canceled: true };
  }
  await copyFile(localPath, saved.filePath);
  return { ok: true, path: saved.filePath };
}
