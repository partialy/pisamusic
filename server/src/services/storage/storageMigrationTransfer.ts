import { createHash } from "node:crypto";
import { createReadStream, createWriteStream } from "node:fs";
import { mkdir, mkdtemp, open, readdir, rmdir, stat as fileStat, unlink } from "node:fs/promises";
import { join } from "node:path";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { buildUrl, uploadQiniuMigrationFile } from "../qiniuReleaseFiles";
import { isPublicStorageObject, qiniuSpace, statStorageObject, storageReadUrl } from "./objectStorage";
import {
  abortR2Multipart, completeR2Multipart, r2Client, r2Coordinates, r2MultipartPartSize, r2Sdk, r2Status,
  R2_MULTIPART_THRESHOLD, startR2Multipart,
} from "./r2Storage";
import type { StorageObject, StorageStat } from "./types";

const scratchRoot = join(process.cwd(), "data", "file-migration");

export async function removeOldMigrationTemps() {
  const entries = await readdir(scratchRoot, { withFileTypes: true }).catch(() => []);
  const oldest = Date.now() - 48 * 60 * 60_000;
  for (const entry of entries) {
    if (!entry.isDirectory() || !/^copy-[A-Za-z0-9]+$/.test(entry.name)) continue;
    const directory = join(scratchRoot, entry.name);
    const details = await fileStat(directory).catch(() => null);
    if (!details || details.mtimeMs >= oldest) continue;
    await unlink(join(directory, "payload")).catch(() => {});
    await rmdir(directory).catch(() => {});
  }
}

export async function readMigrationStat(object: StorageObject) {
  try {
    return await statStorageObject(object);
  } catch (error) {
    const cause = error as { code?: number; statusCode?: number; resp?: { statusCode?: number } } | null;
    if (r2Status(error) === 404 || cause?.code === 612 || cause?.statusCode === 612 || cause?.resp?.statusCode === 612) return null;
    throw error;
  }
}

export function sameMigrationStat(stat: StorageStat | null, size: number, mimeType: string, hash: string) {
  return stat && stat.fileSize === size && stat.mimeType === mimeType && stat.hash === hash;
}

async function readStorageBytes(object: StorageObject, signal: AbortSignal): Promise<Readable> {
  if (object.provider === "r2") {
    const { GetObjectCommand } = r2Sdk();
    const { Body } = await r2Client().send(new GetObjectCommand(r2Coordinates(object)), { abortSignal: signal });
    if (Body instanceof Readable) return Body;
    throw new Error("R2 对象无法读取");
  }
  const url = isPublicStorageObject(object)
    ? buildUrl(object.objectKey, qiniuSpace(object), true)
    : await storageReadUrl(object, 900, true);
  const response = await fetch(url, { redirect: "error", signal, headers: { "Accept-Encoding": "identity" } });
  if (!response.ok || !response.body) {
    await response.body?.cancel();
    throw new Error("七牛对象读取失败");
  }
  return Readable.from(response.body);
}

async function digestObject(object: StorageObject, expectedSize: number, signal: AbortSignal, output?: string) {
  const body = await readStorageBytes(object, signal);
  const hash = createHash("sha256");
  let bytes = 0;
  async function* measure(source: AsyncIterable<Buffer>) {
    for await (const chunk of source) {
      bytes += chunk.length;
      if (bytes > expectedSize) throw new Error("实际对象大于登记大小");
      hash.update(chunk);
      yield chunk;
    }
  }
  if (output) {
    await pipeline(body, measure, createWriteStream(output, { flags: "wx", mode: 0o600 }), { signal });
  } else {
    for await (const _ of measure(body)) signal.throwIfAborted();
  }
  if (bytes !== expectedSize) throw new Error("对象字节数与登记大小不一致");
  return hash.digest("hex");
}

async function writeMigrationFile(object: StorageObject, stat: StorageStat, path: string, signal: AbortSignal) {
  const { fileSize, mimeType } = stat;
  if (object.provider === "qiniu") {
    signal.throwIfAborted();
    return uploadQiniuMigrationFile({ bucket: object.bucket, key: object.objectKey, fileSize, mimeType }, qiniuSpace(object), path);
  }
  const location = r2Coordinates(object);
  const { PutObjectCommand, UploadPartCommand } = r2Sdk();
  if (fileSize < R2_MULTIPART_THRESHOLD) {
    const body = createReadStream(path);
    try {
      await r2Client().send(new PutObjectCommand({
        ...location, Body: body, ContentLength: fileSize, ContentType: mimeType, IfNoneMatch: "*",
      }), { abortSignal: signal });
    } finally {
      body.destroy();
    }
    return;
  }

  const file = await open(path, "r");
  let uploadId: string | undefined;
  try {
    uploadId = await startR2Multipart(object, mimeType);
    const partSize = r2MultipartPartSize(fileSize);
    for (let offset = 0, part = 1; offset < fileSize; offset += partSize, part++) {
      signal.throwIfAborted();
      const buffer = Buffer.allocUnsafe(Math.min(partSize, fileSize - offset));
      const { bytesRead } = await file.read(buffer, 0, buffer.length, offset);
      if (bytesRead !== buffer.length) throw new Error("迁移临时文件分片不完整");
      await r2Client().send(new UploadPartCommand({
        ...location, UploadId: uploadId, PartNumber: part, Body: buffer, ContentLength: bytesRead,
      }), { abortSignal: signal });
    }
    await completeR2Multipart(object, uploadId, fileSize, partSize);
  } finally {
    await file.close();
    if (uploadId) await abortR2Multipart(object, uploadId).catch(() => {});
  }
}

export async function copyMigrationObject(source: StorageObject, target: StorageObject, expected: StorageStat, signal: AbortSignal) {
  const existing = await readMigrationStat(target);
  if (existing && (existing.fileSize !== expected.fileSize || existing.mimeType !== expected.mimeType)) {
    throw new Error("目标同名对象大小或类型冲突");
  }
  await mkdir(scratchRoot, { recursive: true, mode: 0o700 });
  const directory = await mkdtemp(join(scratchRoot, "copy-"));
  const path = join(directory, "payload");
  try {
    const sha256 = await digestObject(source, expected.fileSize, signal, path);
    if (!existing) {
      try {
        await writeMigrationFile(target, expected, path, signal);
      } catch (error) {
        signal.throwIfAborted();
        if (!await readMigrationStat(target)) throw error;
      }
    }
    const targetStat = await readMigrationStat(target);
    if (!targetStat || targetStat.fileSize !== expected.fileSize || targetStat.mimeType !== expected.mimeType ||
        await digestObject(target, expected.fileSize, signal) !== sha256) throw new Error("目标对象内容校验失败");
    const sourceStat = await readMigrationStat(source);
    if (!sameMigrationStat(sourceStat, expected.fileSize, expected.mimeType, expected.hash)) throw new Error("迁移期间源对象已变化");
    return { sha256, hash: targetStat.hash };
  } finally {
    await unlink(path).catch(() => {});
    await rmdir(directory).catch(() => {});
  }
}

export async function verifyMigrationDelivery(object: StorageObject, size: number, requiresRange: boolean) {
  const response = await fetch(await storageReadUrl(object, 60), {
    redirect: "error", signal: AbortSignal.timeout(15_000), headers: { Range: "bytes=0-0", "Accept-Encoding": "identity" },
  });
  await response.body?.cancel();
  if (response.status === 206 && response.headers.get("content-range") === `bytes 0-0/${size}`) return;
  if (!requiresRange && response.status === 200 && response.headers.get("content-length") === String(size)) return;
  throw new Error(requiresRange ? "目标访问入口未通过 Range 验证" : "目标访问入口未通过读取验证");
}
