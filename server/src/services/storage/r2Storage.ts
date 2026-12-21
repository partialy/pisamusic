import type { S3Client } from "@aws-sdk/client-s3";
import { r2Bucket, r2Credentials, r2PublicOrigin, storageEnv } from "../../config/storageEnvironment";
import { assertPisaObjectKey, type StorageObject } from "./types";

export const R2_UPLOAD_TTL_SECONDS = 15 * 60;
export const R2_MULTIPART_THRESHOLD = 64 * 1024 * 1024;
const MIN_PART_SIZE = 16 * 1024 * 1024;

export function r2Sdk(): typeof import("@aws-sdk/client-s3") {
  return require("@aws-sdk/client-s3");
}

function r2Presigner(): typeof import("@aws-sdk/s3-request-presigner") {
  return require("@aws-sdk/s3-request-presigner");
}

let client: S3Client | undefined;
export function r2Client(): S3Client {
  if (!client) {
    const { endpoint, ...credentials } = r2Credentials();
    const { S3Client } = r2Sdk();
    client = new S3Client({
      endpoint, credentials, region: "auto", forcePathStyle: true,
      requestChecksumCalculation: "WHEN_REQUIRED", responseChecksumValidation: "WHEN_REQUIRED", maxAttempts: 3,
    });
  }
  return client;
}

export function r2IsPublic(object: StorageObject): boolean {
  return Boolean(object.bucket) && object.bucket === storageEnv("R2_PUBLIC_FILE_BUCKET");
}

export function r2Coordinates(object: StorageObject) {
  assertPisaObjectKey(object.objectKey);
  if (object.bucket !== r2Bucket(r2IsPublic(object) ? "public" : "private")) {
    throw new Error("R2 对象不属于已配置空间");
  }
  return { Bucket: object.bucket, Key: object.objectKey };
}

export function r2PublicUrl(object: StorageObject): string {
  if (!r2IsPublic(object)) throw new Error("私有对象没有公开地址");
  r2Coordinates(object);
  return r2PublicOrigin() + "/" + object.objectKey.split("/").map(encodeURIComponent).join("/");
}

export function signR2Read(object: StorageObject, expiresIn: number): Promise<string> {
  const { GetObjectCommand } = r2Sdk();
  const { getSignedUrl } = r2Presigner();
  return getSignedUrl(r2Client(), new GetObjectCommand(r2Coordinates(object)), { expiresIn });
}

export async function signR2Put(object: StorageObject, mimeType: string, checksumSha256?: string) {
  const { PutObjectCommand } = r2Sdk();
  const { getSignedUrl } = r2Presigner();
  const headers: Record<string, string> = { "Content-Type": mimeType, "If-None-Match": "*" };
  if (checksumSha256) headers["x-amz-checksum-sha256"] = checksumSha256;
  const uploadUrl = await getSignedUrl(r2Client(), new PutObjectCommand({
    ...r2Coordinates(object), ContentType: mimeType, IfNoneMatch: "*", ChecksumSHA256: checksumSha256,
  }), {
    expiresIn: R2_UPLOAD_TTL_SECONDS,
    signableHeaders: new Set(["content-type", "if-none-match"]),
    // R2 校验实际请求头里的摘要，预签名查询参数里的摘要不触发校验。
    unhoistableHeaders: new Set(["x-amz-checksum-sha256"]),
  });
  return { uploadUrl, headers };
}

export async function headR2ObjectWithChecksum(object: StorageObject, signal: AbortSignal) {
  const { HeadObjectCommand } = r2Sdk();
  return r2Client().send(new HeadObjectCommand({ ...r2Coordinates(object), ChecksumMode: "ENABLED" }), { abortSignal: signal });
}

export async function readR2ObjectPrefix(object: StorageObject, etag: string, size: number, length: number, signal: AbortSignal): Promise<Buffer> {
  const { GetObjectCommand } = r2Sdk();
  const range = `0-${length - 1}`;
  const result = await r2Client().send(new GetObjectCommand({ ...r2Coordinates(object), Range: "bytes=" + range, IfMatch: etag }), { abortSignal: signal });
  if (!result.Body || result.$metadata.httpStatusCode !== 206 || result.ContentLength !== length || result.ContentRange !== `bytes ${range}/${size}`) {
    if (result.Body && "destroy" in result.Body) result.Body.destroy();
    throw new Error("对象存储未返回预期的文件头范围");
  }
  const bytes = Buffer.from(await result.Body.transformToByteArray());
  if (bytes.length !== length) throw new Error("对象存储返回的文件头不完整");
  return bytes;
}

export async function statR2Object(object: StorageObject) {
  const { HeadObjectCommand } = r2Sdk();
  const { ContentLength, ContentType, ETag } = await r2Client().send(new HeadObjectCommand(r2Coordinates(object)));
  if (ContentLength === undefined || !ContentType || !ETag) throw new Error("R2 对象元信息不完整");
  return { bucket: object.bucket, key: object.objectKey, fileSize: ContentLength, mimeType: ContentType.toLowerCase(), hash: ETag.replace(/^"|"$/g, "") };
}

export async function deleteR2Object(object: StorageObject): Promise<void> {
  const { DeleteObjectCommand } = r2Sdk();
  await r2Client().send(new DeleteObjectCommand(r2Coordinates(object)));
}

export async function putR2Buffer(object: StorageObject, mimeType: string, data: Buffer) {
  const { PutObjectCommand } = r2Sdk();
  await r2Client().send(new PutObjectCommand({
    ...r2Coordinates(object), ContentType: mimeType, Body: data, ContentLength: data.length, IfNoneMatch: "*",
  }));
  return statR2Object(object);
}

export function r2MultipartPartSize(fileSize: number): number {
  return Math.max(MIN_PART_SIZE, Math.ceil(fileSize / 10_000));
}

export async function startR2Multipart(object: StorageObject, mimeType: string): Promise<string> {
  const { CreateMultipartUploadCommand } = r2Sdk();
  const { UploadId } = await r2Client().send(new CreateMultipartUploadCommand({ ...r2Coordinates(object), ContentType: mimeType }));
  if (!UploadId) throw new Error("R2 未返回分片上传编号");
  return UploadId;
}

export function signR2Part(object: StorageObject, uploadId: string, partNumber: number): Promise<string> {
  const { UploadPartCommand } = r2Sdk();
  const { getSignedUrl } = r2Presigner();
  return getSignedUrl(r2Client(), new UploadPartCommand({
    ...r2Coordinates(object), UploadId: uploadId, PartNumber: partNumber,
  }), { expiresIn: R2_UPLOAD_TTL_SECONDS });
}

export function r2Status(error: unknown): number | undefined {
  return (error as { $metadata?: { httpStatusCode?: number } } | null)?.$metadata?.httpStatusCode;
}

export async function completeR2Multipart(object: StorageObject, uploadId: string, fileSize: number, partSize: number): Promise<void> {
  const input = { ...r2Coordinates(object), UploadId: uploadId };
  const { ListPartsCommand, CompleteMultipartUploadCommand } = r2Sdk();
  const parts: { ETag: string; PartNumber: number; Size: number }[] = [];
  try {
    let marker: string | undefined;
    do {
      const result = await r2Client().send(new ListPartsCommand({ ...input, PartNumberMarker: marker }));
      for (const part of result.Parts ?? []) {
        if (!part.ETag || !part.PartNumber || !part.Size) throw new Error("R2 分片元信息不完整");
        parts.push({ ETag: part.ETag, PartNumber: part.PartNumber, Size: part.Size });
      }
      marker = result.NextPartNumberMarker;
      if (!result.IsTruncated) break;
      if (!marker) throw new Error("R2 分片列表分页不完整");
    } while (marker);
    parts.sort((a, b) => a.PartNumber - b.PartNumber);
    if (parts.length !== Math.ceil(fileSize / partSize) || parts.some((part, index) =>
      part.PartNumber !== index + 1 || part.Size !== Math.min(partSize, fileSize - index * partSize))) {
      throw new Error("R2 分片缺失或大小与上传声明不一致");
    }
    await r2Client().send(new CompleteMultipartUploadCommand({
      ...input, IfNoneMatch: "*", MultipartUpload: { Parts: parts.map(({ ETag, PartNumber }) => ({ ETag, PartNumber })) },
    }));
  } catch (error) {
    if (r2Status(error) !== 404 && r2Status(error) !== 412) throw error;
    const stat = await statR2Object(object);
    if (stat.fileSize !== fileSize) throw error;
  }
}

export async function abortR2Multipart(object: StorageObject, uploadId: string): Promise<void> {
  const { AbortMultipartUploadCommand } = r2Sdk();
  try {
    await r2Client().send(new AbortMultipartUploadCommand({ ...r2Coordinates(object), UploadId: uploadId }));
  } catch (error) {
    if (r2Status(error) !== 404) throw error;
  }
}
