import assert from "node:assert/strict";
import { test } from "vitest";
import { traversePlaylistPages } from "./playlistPaging.ts";
const rows = (start, count) => Array.from({ length: count }, (_, i) => ({ id: String(start + i) }));
const result = items => ({ items, rawCount: items.length, fingerprint: JSON.stringify(items.map(x => x.id)) });
test("declared 320, actual 312: short page succeeds without warning", async () => {
  const offsets = [];
  const loaded = await traversePlaylistPages({ pageSize: 30, key: x => x.id,
    fetchPage: async offset => { offsets.push(offset); return result(rows(offset, Math.min(30, 312 - offset))); } });
  assert.equal(loaded.items.length, 312); assert.equal(loaded.warning, undefined);
  assert.deepEqual(offsets, Array.from({ length: 11 }, (_, i) => i * 30));
});
test("full last page probes empty next page, raw cursor independent of skipped items", async () => {
  const offsets = [];
  const loaded = await traversePlaylistPages({ pageSize: 30, key: x => x.id,
    fetchPage: async offset => { offsets.push(offset); return offset === 0 ? { ...result(rows(0, 29)), rawCount: 30 } : result([]); } });
  assert.deepEqual(offsets, [0, 30]); assert.equal(loaded.items.length, 29); assert.equal(loaded.warning, undefined);
});
test("repeat or transport error retains actual rows and warns", async () => {
  for (const repeat of [true, false]) {
    const loaded = await traversePlaylistPages({ pageSize: 30, key: x => x.id,
      fetchPage: async offset => { if (offset && !repeat) throw new Error("network"); return result(rows(0, 30)); } });
    assert.equal(loaded.items.length, 30); assert.ok(loaded.warning);
  }
});
test("first request error and cancellation do not create empty/partial success", async () => {
  await assert.rejects(traversePlaylistPages({ pageSize: 30, key: x => x.id, fetchPage: async () => { throw new Error("network"); } }));
  const controller = new AbortController();
  await assert.rejects(traversePlaylistPages({ pageSize: 30, key: x => x.id, signal: controller.signal, fetchPage: async () => { controller.abort(); return result(rows(0, 30)); } }), { name: "AbortError" });
});
