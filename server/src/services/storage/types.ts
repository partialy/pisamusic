export type StorageProvider = "qiniu" | "r2";
export type StorageClass = "large" | "small";
export type StorageVisibility = "public" | "private";

export type StorageObject = {
  provider: StorageProvider;
  bucket: string;
  objectKey: string;
};

export type StorageStat = {
  bucket: string;
  key: string;
  hash: string;
  mimeType: string;
  fileSize: number;
};

export function readStorageProvider(value: unknown): StorageProvider {
  if (value === "qiniu" || value === "r2") return value;
  throw new Error("对象存储供应商无效");
}

export function assertPisaObjectKey(key: string): void {
  if (!key.startsWith("pisamusic/") || key.length > 512 || /[\\\u0000-\u001f\u007f]/.test(key) ||
    key.split("/").some(segment => !segment || segment === "." || segment === "..")) {
    throw new Error("对象路径不属于 Pisa Music");
  }
}
