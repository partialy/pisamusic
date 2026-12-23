import { createHash, randomUUID } from "node:crypto";
import { renameSync, writeFileSync } from "node:fs";
import { mkdir, readdir, readFile, rename, rm, stat, writeFile } from "node:fs/promises";
import path from "node:path";
import { normalizeImageCacheUrl } from "./urlPolicy";

export const MAX_IMAGE_CACHE_BYTES = 512 * 1024 * 1024;
const MAX_SINGLE_IMAGE_BYTES = 32 * 1024 * 1024;
const INDEX_VERSION = 1;
const INDEX_FLUSH_DELAY_MS = 800;

export type ImageCacheRecord = {
  bytes: Buffer;
  contentType: string;
};

export type ImageCacheSnapshot = {
  usedBytes: number;
  maxBytes: number;
  entryCount: number;
  directory: string;
};

export type ImageFetchResult = {
  status: number;
  bytes: Buffer;
  contentType: string | null;
};

export type ImageFetcher = (
  url: string,
  headers?: Record<string, string>,
) => Promise<ImageFetchResult | null>;

type CacheEntry = {
  hash: string;
  url: string;
  contentType: string;
  size: number;
  createdAt: number;
  lastAccessedAt: number;
};

type PersistedIndex = {
  version: number;
  entries: CacheEntry[];
};

export type DiskImageCacheOptions = {
  directory: string;
  maxBytes?: number;
  fetcher: ImageFetcher;
};

function hashUrl(url: string): string {
  return createHash("sha256").update(url).digest("hex");
}

function sniffImageContentType(bytes: Buffer): string | null {
  if (bytes.length >= 8 && bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47) {
    return "image/png";
  }
  if (bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) {
    return "image/jpeg";
  }
  if (bytes.length >= 6 && (bytes.subarray(0, 6).toString("ascii") === "GIF87a" || bytes.subarray(0, 6).toString("ascii") === "GIF89a")) {
    return "image/gif";
  }
  if (bytes.length >= 12 && bytes.subarray(0, 4).toString("ascii") === "RIFF" && bytes.subarray(8, 12).toString("ascii") === "WEBP") {
    return "image/webp";
  }
  if (bytes.length >= 2 && bytes[0] === 0x42 && bytes[1] === 0x4d) {
    return "image/bmp";
  }
  if (bytes.length >= 4 && bytes[0] === 0x00 && bytes[1] === 0x00 && bytes[2] === 0x01 && bytes[3] === 0x00) {
    return "image/x-icon";
  }
  if (bytes.length >= 12 && bytes.subarray(4, 8).toString("ascii") === "ftyp") {
    const brand = bytes.subarray(8, 12).toString("ascii");
    if (brand === "avif" || brand === "avis") return "image/avif";
  }
  const head = bytes.subarray(0, Math.min(bytes.length, 256)).toString("utf8").trimStart();
  if (head.startsWith("<svg") || (head.startsWith("<?xml") && head.includes("<svg"))) {
    return "image/svg+xml";
  }
  return null;
}

function resolveCacheableContentType(rawHeader: string | null | undefined, bytes: Buffer): string | null {
  const normalized = (rawHeader ?? "").split(";")[0].trim().toLowerCase();
  if (normalized.startsWith("image/")) {
    return normalized;
  }
  if (normalized === "text/html" || normalized === "application/json" || normalized === "text/plain") {
    return null;
  }
  const sniffed = sniffImageContentType(bytes);
  if (sniffed) return sniffed;
  if (!normalized || normalized === "application/octet-stream" || normalized === "binary/octet-stream") {
    return "application/octet-stream";
  }
  return null;
}

export class DiskImageCache {
  private readonly directory: string;
  private readonly objectsDir: string;
  private readonly indexPath: string;
  private readonly maxBytes: number;
  private readonly fetcher: ImageFetcher;

  private readonly entries = new Map<string, CacheEntry>();
  private readonly inFlight = new Map<string, Promise<ImageCacheRecord | null>>();
  private readonly urlEvictVersions = new Map<string, number>();

  private totalBytes = 0;
  private clearGeneration = 0;
  private initialized = false;
  private initPromise: Promise<void> | null = null;
  private indexDirty = false;
  private flushTimer: ReturnType<typeof setTimeout> | null = null;
  private persistChain: Promise<void> = Promise.resolve();

  constructor(options: DiskImageCacheOptions) {
    this.directory = path.resolve(options.directory);
    this.objectsDir = path.join(this.directory, "objects");
    this.indexPath = path.join(this.directory, "index.json");
    this.maxBytes = Math.max(1024, Math.floor(options.maxBytes ?? MAX_IMAGE_CACHE_BYTES));
    this.fetcher = options.fetcher;
  }

  async initialize(): Promise<void> {
    if (this.initialized) return;
    if (!this.initPromise) {
      this.initPromise = this.doInitialize().finally(() => {
        this.initPromise = null;
      });
    }
    return this.initPromise;
  }

  private async doInitialize(): Promise<void> {
    await mkdir(this.objectsDir, { recursive: true });
    this.entries.clear();
    this.totalBytes = 0;

    const loadedEntries = await this.loadPersistedIndex();
    const diskFiles = new Map<string, number>();

    try {
      const names = await readdir(this.objectsDir);
      for (const name of names) {
        const fullPath = path.join(this.objectsDir, name);
        if (name.includes(".tmp.")) {
          await rm(fullPath, { force: true }).catch(() => {});
          continue;
        }
        if (!name.endsWith(".bin")) continue;
        try {
          const info = await stat(fullPath);
          if (info.isFile() && info.size > 0) {
            diskFiles.set(name.slice(0, -4), info.size);
          } else {
            await rm(fullPath, { force: true }).catch(() => {});
          }
        } catch {
          // 忽略并发删除的文件
        }
      }
    } catch {
      // objectsDir 读取失败时按空缓存启动
    }

    loadedEntries.sort((a, b) => a.lastAccessedAt - b.lastAccessedAt);
    const seen = new Set<string>();
    let mutated = false;

    for (const item of loadedEntries) {
      const actualSize = diskFiles.get(item.hash);
      if (actualSize === undefined || seen.has(item.hash)) {
        mutated = true;
        continue;
      }
      seen.add(item.hash);
      const entry: CacheEntry = {
        hash: item.hash,
        url: item.url,
        contentType: item.contentType || "application/octet-stream",
        size: actualSize,
        createdAt: Number.isFinite(item.createdAt) ? item.createdAt : Date.now(),
        lastAccessedAt: Number.isFinite(item.lastAccessedAt) ? item.lastAccessedAt : Date.now(),
      };
      this.entries.set(entry.hash, entry);
      this.totalBytes += actualSize;
      if (actualSize !== item.size) mutated = true;
    }

    // 清理磁盘上未记录在索引中的孤立文件
    for (const hash of diskFiles.keys()) {
      if (!seen.has(hash)) {
        await rm(this.objectPath(hash), { force: true }).catch(() => {});
        mutated = true;
      }
    }

    this.initialized = true;
    const evicted = await this.evictOverflow();
    if (mutated || evicted) {
      await this.flushIndexNow();
    }
  }

  private async loadPersistedIndex(): Promise<CacheEntry[]> {
    try {
      const raw = await readFile(this.indexPath, "utf8");
      const parsed = JSON.parse(raw) as Partial<PersistedIndex>;
      if (parsed.version !== INDEX_VERSION || !Array.isArray(parsed.entries)) {
        return [];
      }
      return parsed.entries.filter(
        (entry): entry is CacheEntry =>
          Boolean(entry) &&
          typeof entry.hash === "string" &&
          entry.hash.length > 0 &&
          typeof entry.url === "string" &&
          entry.url.length > 0 &&
          typeof entry.size === "number" &&
          entry.size > 0,
      );
    } catch {
      return [];
    }
  }

  private objectPath(hash: string): string {
    return path.join(this.objectsDir, `${hash}.bin`);
  }

  getVersionTag(rawUrl: string): string {
    const normalized = normalizeImageCacheUrl(rawUrl);
    const urlVersion = normalized ? (this.urlEvictVersions.get(hashUrl(normalized)) ?? 0) : 0;
    if (this.clearGeneration === 0 && urlVersion === 0) return "";
    return `${this.clearGeneration}-${urlVersion}`;
  }

  async isCached(rawUrl: string): Promise<boolean> {
    const url = normalizeImageCacheUrl(rawUrl);
    if (!url) return false;
    await this.initialize();
    return this.entries.has(hashUrl(url));
  }

  async readCached(rawUrl: string): Promise<ImageCacheRecord | null> {
    const url = normalizeImageCacheUrl(rawUrl);
    if (!url) return null;
    await this.initialize();

    const hash = hashUrl(url);
    const entry = this.entries.get(hash);
    if (!entry) return null;

    try {
      const bytes = await readFile(this.objectPath(hash));
      if (bytes.byteLength === 0) {
        this.removeEntryFromMemory(hash);
        await rm(this.objectPath(hash), { force: true }).catch(() => {});
        this.scheduleIndexFlush();
        return null;
      }
      this.touchEntry(entry);
      return { bytes, contentType: entry.contentType };
    } catch {
      this.removeEntryFromMemory(hash);
      this.scheduleIndexFlush();
      return null;
    }
  }

  async getOrFetch(
    rawUrl: string,
    options?: { forceRefresh?: boolean; headers?: Record<string, string> },
  ): Promise<ImageCacheRecord | null> {
    const url = normalizeImageCacheUrl(rawUrl);
    if (!url) return null;
    await this.initialize();

    const forceRefresh = Boolean(options?.forceRefresh);
    if (!forceRefresh) {
      const cached = await this.readCached(url);
      if (cached) return cached;
    }

    const hash = hashUrl(url);
    const flightKey = forceRefresh ? `${hash}:refresh` : hash;
    const existing = this.inFlight.get(flightKey);
    if (existing) return existing;

    const startClearGen = this.clearGeneration;
    const startUrlVersion = this.urlEvictVersions.get(hash) ?? 0;

    const task = (async (): Promise<ImageCacheRecord | null> => {
      const fetched = await this.fetcher(url, options?.headers);
      if (!fetched || fetched.status < 200 || fetched.status >= 300 || fetched.bytes.byteLength === 0) {
        return null;
      }
      const contentType = resolveCacheableContentType(fetched.contentType, fetched.bytes);
      if (!contentType) {
        return null;
      }

      const stillFresh =
        this.clearGeneration === startClearGen &&
        (this.urlEvictVersions.get(hash) ?? 0) === startUrlVersion;

      if (stillFresh && fetched.bytes.byteLength <= MAX_SINGLE_IMAGE_BYTES && fetched.bytes.byteLength <= this.maxBytes) {
        await this.put(url, fetched.bytes, contentType);
      }
      return { bytes: fetched.bytes, contentType };
    })().finally(() => {
      if (this.inFlight.get(flightKey) === task) {
        this.inFlight.delete(flightKey);
      }
    });

    this.inFlight.set(flightKey, task);
    return task;
  }

  async put(rawUrl: string, rawBytes: Buffer | Uint8Array, rawContentType?: string): Promise<boolean> {
    const url = normalizeImageCacheUrl(rawUrl);
    if (!url) return false;
    const bytes = Buffer.isBuffer(rawBytes) ? rawBytes : Buffer.from(rawBytes);
    if (bytes.byteLength === 0 || bytes.byteLength > this.maxBytes || bytes.byteLength > MAX_SINGLE_IMAGE_BYTES) {
      return false;
    }

    await this.initialize();
    const contentType = resolveCacheableContentType(rawContentType, bytes) ?? "application/octet-stream";
    const hash = hashUrl(url);
    const targetPath = this.objectPath(hash);
    const tempPath = path.join(this.objectsDir, `${hash}.tmp.${randomUUID()}`);

    try {
      await mkdir(this.objectsDir, { recursive: true });
      await writeFile(tempPath, bytes);
      await rename(tempPath, targetPath);
    } catch {
      await rm(tempPath, { force: true }).catch(() => {});
      return false;
    }

    const now = Date.now();
    const prev = this.entries.get(hash);
    if (prev) {
      this.totalBytes = Math.max(0, this.totalBytes - prev.size);
      this.entries.delete(hash);
    }

    const entry: CacheEntry = {
      hash,
      url,
      contentType,
      size: bytes.byteLength,
      createdAt: prev?.createdAt ?? now,
      lastAccessedAt: now,
    };
    this.entries.set(hash, entry);
    this.totalBytes += entry.size;

    await this.evictOverflow(hash);
    this.scheduleIndexFlush();
    return true;
  }

  async evict(rawUrl: string): Promise<boolean> {
    const url = normalizeImageCacheUrl(rawUrl);
    if (!url) return false;
    await this.initialize();

    const hash = hashUrl(url);
    this.urlEvictVersions.set(hash, (this.urlEvictVersions.get(hash) ?? 0) + 1);
    const existed = this.removeEntryFromMemory(hash);
    await rm(this.objectPath(hash), { force: true }).catch(() => {});
    if (existed) {
      await this.flushIndexNow();
    }
    return existed;
  }

  async clear(): Promise<void> {
    await this.initialize();
    this.clearGeneration += 1;
    this.urlEvictVersions.clear();
    this.entries.clear();
    this.totalBytes = 0;
    this.clearFlushTimer();

    try {
      await rm(this.objectsDir, { recursive: true, force: true });
      await mkdir(this.objectsDir, { recursive: true });
    } catch {
      // 忽略单个文件被占用时的异常，尽力清理
    }
    await this.flushIndexNow();
  }

  async snapshot(): Promise<ImageCacheSnapshot> {
    await this.initialize();
    return {
      usedBytes: Math.max(0, this.totalBytes),
      maxBytes: this.maxBytes,
      entryCount: this.entries.size,
      directory: this.directory,
    };
  }

  close(): void {
    this.clearFlushTimer();
    if (!this.initialized || !this.indexDirty) return;
    try {
      const tempPath = `${this.indexPath}.tmp.${randomUUID()}`;
      writeFileSync(tempPath, this.serializeIndex(), "utf8");
      renameSync(tempPath, this.indexPath);
      this.indexDirty = false;
    } catch {
      // 退出阶段尽力落盘
    }
  }

  private touchEntry(entry: CacheEntry): void {
    entry.lastAccessedAt = Date.now();
    this.entries.delete(entry.hash);
    this.entries.set(entry.hash, entry);
    this.scheduleIndexFlush();
  }

  private removeEntryFromMemory(hash: string): boolean {
    const existing = this.entries.get(hash);
    if (!existing) return false;
    this.entries.delete(hash);
    this.totalBytes = Math.max(0, this.totalBytes - existing.size);
    return true;
  }

  private async evictOverflow(protectHash?: string): Promise<boolean> {
    if (this.totalBytes <= this.maxBytes) return false;
    const toDelete: string[] = [];

    for (const [hash, entry] of this.entries) {
      if (this.totalBytes <= this.maxBytes) break;
      if (protectHash && hash === protectHash) continue;
      this.entries.delete(hash);
      this.totalBytes = Math.max(0, this.totalBytes - entry.size);
      toDelete.push(hash);
    }

    for (const hash of toDelete) {
      await rm(this.objectPath(hash), { force: true }).catch(() => {});
    }
    return toDelete.length > 0;
  }

  private clearFlushTimer(): void {
    if (this.flushTimer) {
      clearTimeout(this.flushTimer);
      this.flushTimer = null;
    }
  }

  private scheduleIndexFlush(): void {
    this.indexDirty = true;
    if (this.flushTimer) return;
    this.flushTimer = setTimeout(() => {
      this.flushTimer = null;
      void this.flushIndexNow();
    }, INDEX_FLUSH_DELAY_MS);
  }

  async flushIndexNow(): Promise<void> {
    this.clearFlushTimer();
    const payload = this.serializeIndex();
    this.indexDirty = false;
    const run = async () => {
      const tempPath = `${this.indexPath}.tmp.${randomUUID()}`;
      try {
        await mkdir(this.directory, { recursive: true });
        await writeFile(tempPath, payload, "utf8");
        await rename(tempPath, this.indexPath);
      } catch {
        await rm(tempPath, { force: true }).catch(() => {});
      }
    };
    this.persistChain = this.persistChain.then(run, run);
    return this.persistChain;
  }

  private serializeIndex(): string {
    const data: PersistedIndex = {
      version: INDEX_VERSION,
      entries: Array.from(this.entries.values()),
    };
    return JSON.stringify(data);
  }
}
