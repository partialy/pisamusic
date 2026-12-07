import { createServer } from "node:http";
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, expect, it, vi } from "vitest";
vi.mock("../core/appPaths", () => ({ getDatabasePath: () => ":memory:" }));
import { PublicRequestCache } from "./cacheManager";

describe("request cache real HTTP acceptance (loopback only)", () => {
  it("reduces HTTP requests across concurrency, restart, pagination and refresh; respects denial", async () => {
    const counts = new Map<string, number>();
    let status = 200;
    let now = 100000;
    const server = createServer((req, res) => {
      const key = req.url ?? "/";
      counts.set(key, (counts.get(key) ?? 0) + 1);
      res.writeHead(status, {"content-type":"application/json"});
      res.end(JSON.stringify(status === 200 ? ["public-song"] : []));
    });
    server.listen(0, "127.0.0.1");
    await once(server, "listening");
    const port = (server.address() as {port: number}).port;
    const dir = mkdtempSync(join(tmpdir(), "request-cache-http-"));
    const filename = () => join(dir, "cache.db");
    let cache = new PublicRequestCache(filename, () => now);
    const valid = (rows: string[]) => Array.isArray(rows) && rows.length > 0;
    const read = (page: number, force = false) => cache.load("songSearch", "kg|loopback", ["test", page], valid, async () => {
      const response = await fetch("http://127.0.0.1:" + port + "/search?page=" + page);
      if (!response.ok) throw Object.assign(new Error("HTTP " + response.status), {status: response.status});
      return await response.json() as string[];
    }, v => v, true, force);
    try {
      await Promise.all(Array.from({length: 20}, () => read(1)));
      for (let i=0; i<20; i++) await read(1);
      expect(counts.get("/search?page=1")).toBe(1);
      cache.close();
      cache = new PublicRequestCache(filename, () => now);
      await read(1);
      expect(counts.get("/search?page=1")).toBe(1);
      await read(2);
      expect(counts.get("/search?page=2")).toBe(1);
      await read(1, true);
      expect(counts.get("/search?page=1")).toBe(2);
      cache.configure({ttlSec:{songSearch:1}});
      now += 1000;
      status = 503;
      expect(await read(1)).toEqual(["public-song"]);
      expect(counts.get("/search?page=1")).toBe(3);
      status = 403;
      await expect(read(1)).rejects.toThrow("HTTP 403");
      expect(counts.get("/search?page=1")).toBe(4);
      expect(cache.status().staleHits).toBe(1);
      console.info("Loopback acceptance: 41 initial/restart reads -> 1 HTTP request; page 2 -> 1; forced -> 1; 503 -> 1 stale; 403 -> 1 rejected.");
    } finally {
      cache.close();
      server.closeAllConnections();
      await new Promise<void>(resolve => server.close(() => resolve()));
      rmSync(dir, {recursive:true, force:true});
    }
  });
  it("ordinary private-probe completion cannot supersede a forced refresh", async () => {
    const cache = new PublicRequestCache(() => ":memory:");
    const valid = (rows: string[]) => rows.length > 0;
    let forceDone!: (rows: string[]) => void;
    let normalDone!: (rows: string[]) => void;
    try {
      const refresh = cache.load("playlistTracks","kg",["p"],valid,() => new Promise(resolve => {forceDone=resolve;}),v=>v,false,true);
      await Promise.resolve();
      const normal = cache.load("playlistTracks","kg",["p"],valid,() => new Promise(resolve => {normalDone=resolve;}),v=>v,false);
      await Promise.resolve();
      forceDone(["fresh"]); await refresh;
      normalDone(["old"]); await normal;
      expect(await cache.load("playlistTracks","kg",["p"],valid,async()=>["unexpected"])).toEqual(["fresh"]);
    } finally {cache.close();}
  });
});
