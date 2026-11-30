import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { SqliteClient } from "../../db/core/sqliteClient";
import { MUSIC_CREDENTIAL_SQL } from "../../db/schema/musicCredentialSchema";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { writeCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { fetchManagedMusicLink } from "./managedLink";

test("托管取链轮询、Cookie 参数覆盖、权限拒绝不切换及匿名回退", async () => {
  const previous = process.env.MUSIC_CREDENTIALS_KEY;
  process.env.MUSIC_CREDENTIALS_KEY = "c".repeat(64);
  const raw = new DatabaseSync(":memory:"), db = new SqliteClient(raw);
  const signing = { secret: "test", as: "test" };
  const url = new URL("https://example.test/wy-service/song/url");
  const calls: string[] = [];
  try {
    raw.exec(MUSIC_CREDENTIAL_SQL);
    raw.exec("CREATE TABLE runtime_configs (`key` TEXT PRIMARY KEY,name TEXT,value_json TEXT,updated_at INTEGER)");
    const store = new MusicCredentialStore(db);
    const a = await store.create({ source: "wy", name: "主账号", cookie: "MUSIC_U=a=b; os=pc; other=", priority: 1 });
    const b = await store.create({ source: "wy", name: "备用", cookie: "MUSIC_U=b", priority: 2 });
    await writeCredentialSettings(db, { kgMode: "round-robin", wyMode: "round-robin", wyOs: "android", wyAppver: "9.6.22" });
    const fetcher: typeof fetch = async (_url, init) => {
      calls.push(new Headers(init?.headers).get("Cookie") ?? "");
      return new Response(JSON.stringify({ code: 200, data: [{ url: "https://music.126.net/audio" }] }), { headers: { "content-type": "application/json" } });
    };
    assert.equal((await fetchManagedMusicLink(db, "wy", url, signing, fetcher)).credentialId, a);
    assert.equal((await fetchManagedMusicLink(db, "wy", url, signing, fetcher)).credentialId, b);
    assert.equal(calls[0], "MUSIC_U=a=b; os=android; other=; appver=9.6.22");
    assert.equal((await store.read(a))?.success_count, 1);
    let attempts = 0;
    const denied = await fetchManagedMusicLink(db, "wy", url, signing, async () => {
      attempts++;
      return new Response(JSON.stringify({ code: 403 }), { status: 403, headers: { "content-type": "application/json" } });
    });
    assert.equal(denied.status, 403);
    assert.equal(attempts, 1);
    assert.equal(await store.updateAccount(a, 1, { name: "主账号", enabled: false, priority: 1 }), true);
    assert.equal(await store.updateAccount(b, 1, { name: "备用", enabled: false, priority: 2 }), true);
    assert.equal((await fetchManagedMusicLink(db, "wy", url, signing, fetcher)).credentialId, undefined);
    assert.equal(calls[calls.length - 1], "os=android; appver=9.6.22");
  } finally {
    await db.close();
    if (previous === undefined) delete process.env.MUSIC_CREDENTIALS_KEY;
    else process.env.MUSIC_CREDENTIALS_KEY = previous;
  }
});
