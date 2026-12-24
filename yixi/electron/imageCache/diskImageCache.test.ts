import { mkdtemp, readdir, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { afterEach, describe, expect, it, vi } from "vitest";
import { DiskImageCache, type ImageFetcher } from "./diskImageCache";

const BASE = ["https", "://", "cdn.example.test/"].join("");
const PNG_HEADER = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const tempDirs: string[] = [];

async function makeTempDir(): Promise<string> {
  const dir = await mkdtemp(path.join(os.tmpdir(), "yixi-image-cache-"));
  tempDirs.push(dir);
  return dir;
}

function makePngBytes(size: number, fill = 0x41): Buffer {
  const buf = Buffer.alloc(Math.max(PNG_HEADER.length, size), fill);
  PNG_HEADER.copy(buf, 0);
  return buf;
}

afterEach(async () => {
  while (tempDirs.length > 0) {
    const dir = tempDirs.pop()!;
    await rm(dir, { recursive: true, force: true });
  }
});

describe("DiskImageCache", () => {
  it("caches fetched image on disk, ignores upstream revalidation, and persists across restarts", async () => {
    const dir = await makeTempDir();
    const url = `${BASE}cover1.png`;
    const body = makePngBytes(256, 0x22);
    const fetcher = vi.fn<ImageFetcher>().mockResolvedValue({
      status: 200,
      bytes: body,
      contentType: "image/png",
    });

    const cache1 = new DiskImageCache({ directory: dir, maxBytes: 4096, fetcher });
    const first = await cache1.getOrFetch(url);
    expect(first?.contentType).toBe("image/png");
    expect(first?.bytes.equals(body)).toBe(true);
    expect(fetcher).toHaveBeenCalledTimes(1);

    const second = await cache1.getOrFetch(url);
    expect(second?.bytes.equals(body)).toBe(true);
    expect(fetcher).toHaveBeenCalledTimes(1);
    expect(await cache1.isCached(url)).toBe(true);

    await cache1.flushIndexNow();
    cache1.close();

    const fetcher2 = vi.fn<ImageFetcher>();
    const cache2 = new DiskImageCache({ directory: dir, maxBytes: 4096, fetcher: fetcher2 });
    const persisted = await cache2.readCached(url);
    expect(persisted?.contentType).toBe("image/png");
    expect(persisted?.bytes.equals(body)).toBe(true);
    expect(fetcher2).not.toHaveBeenCalled();

    const snap = await cache2.snapshot();
    expect(snap.usedBytes).toBe(256);
    expect(snap.entryCount).toBe(1);
    cache2.close();
  });

  it("coalesces concurrent in-flight fetches for the same URL", async () => {
    const dir = await makeTempDir();
    const url = `${BASE}shared.png`;
    const body = makePngBytes(128, 0x33);
    let resolveFetch!: (value: { status: number; bytes: Buffer; contentType: string }) => void;
    const fetcher = vi.fn<ImageFetcher>(
      () =>
        new Promise((resolve) => {
          resolveFetch = resolve;
        }),
    );

    const cache = new DiskImageCache({ directory: dir, maxBytes: 4096, fetcher });
    const p1 = cache.getOrFetch(url);
    const p2 = cache.getOrFetch(url);
    const p3 = cache.getOrFetch(url);

    await new Promise((r) => setTimeout(r, 20));
    expect(fetcher).toHaveBeenCalledTimes(1);
    resolveFetch({ status: 200, bytes: body, contentType: "image/png" });

    const [r1, r2, r3] = await Promise.all([p1, p2, p3]);
    expect(r1?.bytes.equals(body)).toBe(true);
    expect(r2?.bytes.equals(body)).toBe(true);
    expect(r3?.bytes.equals(body)).toBe(true);
    cache.close();
  });

  it("evicts least-recently-used entries when exceeding maxBytes", async () => {
    const dir = await makeTempDir();
    const fetcher = vi.fn<ImageFetcher>();
    const cache = new DiskImageCache({ directory: dir, maxBytes: 1200, fetcher });

    await cache.put(`${BASE}a.png`, makePngBytes(500, 0x01), "image/png");
    await cache.put(`${BASE}b.png`, makePngBytes(500, 0x02), "image/png");
    expect(await cache.readCached(`${BASE}a.png`)).not.toBeNull();

    await cache.put(`${BASE}c.png`, makePngBytes(500, 0x03), "image/png");

    expect(await cache.isCached(`${BASE}a.png`)).toBe(true);
    expect(await cache.isCached(`${BASE}b.png`)).toBe(false);
    expect(await cache.isCached(`${BASE}c.png`)).toBe(true);

    const snap = await cache.snapshot();
    expect(snap.usedBytes).toBe(1000);
    expect(snap.entryCount).toBe(2);
    cache.close();
  });

  it("supports targeted evict and full clear with version tag updates", async () => {
    const dir = await makeTempDir();
    const fetcher = vi.fn<ImageFetcher>();
    const cache = new DiskImageCache({ directory: dir, maxBytes: 4096, fetcher });
    const url = `${BASE}avatar.png`;

    await cache.put(url, makePngBytes(200, 0x05), "image/png");
    expect(cache.getVersionTag(url)).toBe("");

    const evicted = await cache.evict(url);
    expect(evicted).toBe(true);
    expect(await cache.isCached(url)).toBe(false);
    expect(cache.getVersionTag(url)).toBe("0-1");

    await cache.put(`${BASE}x.png`, makePngBytes(300, 0x06), "image/png");
    await cache.clear();
    const snap = await cache.snapshot();
    expect(snap.usedBytes).toBe(0);
    expect(snap.entryCount).toBe(0);
    expect(cache.getVersionTag(url)).toBe("1-0");
    cache.close();
  });

  it("rejects non-image HTML/JSON error pages and cleans orphan/temp files on startup", async () => {
    const dir = await makeTempDir();
    const objectsDir = path.join(dir, "objects");
    const fetcher = vi.fn<ImageFetcher>().mockResolvedValue({
      status: 200,
      bytes: Buffer.from("<html>error</html>"),
      contentType: "text/html; charset=utf-8",
    });

    const cache = new DiskImageCache({ directory: dir, maxBytes: 4096, fetcher });
    await cache.initialize();
    await writeFile(path.join(objectsDir, "orphan.bin"), makePngBytes(64));
    await writeFile(path.join(objectsDir, "stale.tmp.123"), makePngBytes(64));

    expect(await cache.getOrFetch(`${BASE}not-image`)).toBeNull();
    expect(await cache.isCached(`${BASE}not-image`)).toBe(false);
    cache.close();

    const cache2 = new DiskImageCache({ directory: dir, maxBytes: 4096, fetcher });
    await cache2.initialize();
    const files = await readdir(objectsDir);
    expect(files).toEqual([]);
    cache2.close();
  });
});
