import type { StorageVisibility } from "../services/storage/types";

export function storageEnv(name: string): string {
  return (process.env[name] ?? "").trim();
}

function requireEnv(name: string): string {
  const value = storageEnv(name);
  if (!value) throw new Error("缺少对象存储配置 " + name);
  return value;
}

function httpsOrigin(value: string, name: string): string {
  let url: URL;
  try { url = new URL(value.includes("://") ? value : "https://" + value); }
  catch { throw new Error("对象存储地址无效 " + name); }
  if (url.protocol !== "https:" || url.username || url.password || url.pathname !== "/" || url.search || url.hash) {
    throw new Error("对象存储地址必须为 HTTPS origin " + name);
  }
  return url.origin;
}

export function r2Endpoint() {
  const endpoint = httpsOrigin(storageEnv("R2_ENDPOINT") || requireEnv("R2_ACCOUNT_ID") + ".r2.cloudflarestorage.com", "R2_ENDPOINT");
  if (!new URL(endpoint).hostname.endsWith(".r2.cloudflarestorage.com")) {
    throw new Error("R2_ENDPOINT 必须使用 Cloudflare R2 S3 地址");
  }
  return endpoint;
}

export function r2Credentials() {
  return { endpoint: r2Endpoint(), accessKeyId: requireEnv("R2_ACCESS_KEY_ID"), secretAccessKey: requireEnv("R2_SECRET_ACCESS_KEY") };
}

export function r2Bucket(visibility: StorageVisibility): string {
  const name = visibility === "public" ? "R2_PUBLIC_FILE_BUCKET" : "R2_PRIVATE_FILE_BUCKET";
  const bucket = requireEnv(name);
  if (!/^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$/.test(bucket)) throw new Error("R2 存储桶名称无效 " + name);
  if (bucket === storageEnv(visibility === "public" ? "R2_PRIVATE_FILE_BUCKET" : "R2_PUBLIC_FILE_BUCKET")) {
    throw new Error("R2 公开桶和私有桶必须分开");
  }
  return bucket;
}

export function r2PublicOrigin() {
  return httpsOrigin(requireEnv("R2_PUBLIC_FILE_DOMAIN"), "R2_PUBLIC_FILE_DOMAIN");
}

export function validateStorageSelection(value: unknown, includePrivate: boolean): string | null {
  try {
    if (value === "r2") {
      r2Credentials();
      r2Bucket("public");
      r2PublicOrigin();
      if (includePrivate) r2Bucket("private");
    } else if (value === "qiniu") {
      requireEnv("QINIU_ACCESS_KEY");
      requireEnv("QINIU_SECRET_KEY");
      const publicBucket = requireEnv("QINIU_PUBLIC_IMAGE_BUCKET");
      if (publicBucket === storageEnv("QINIU_BUCKET")) throw new Error("七牛公开桶和私有桶必须分开");
      if (!storageEnv("QINIU_PUBLIC_IMAGE_DOMAIN_CDN")) requireEnv("QINIU_PUBLIC_IMAGE_DOMAIN");
      if (includePrivate) {
        requireEnv("QINIU_BUCKET");
        if (!storageEnv("QINIU_DOMAIN_CDN")) requireEnv("QINIU_DOMAIN");
      }
    } else return "请选择七牛或 R2";
    return null;
  } catch (error) {
    return error instanceof Error ? error.message : "对象存储配置无效";
  }
}
