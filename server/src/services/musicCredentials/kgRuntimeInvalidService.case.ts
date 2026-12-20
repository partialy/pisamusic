import assert from "node:assert/strict";
import test from "node:test";
import { DatabaseSync } from "node:sqlite";
import { initSchema } from "../../db/appDb";
import { SqliteClient } from "../../db/core/sqliteClient";
import { initializeSqliteSchemaMetadata } from "../../db/schema/runner";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { credentialCipherContext } from "../../db/musicContributionStore";
import { DAY_MS } from "../../db/system/credentialContributionPolicyStore";
import { writeCredentialSettings } from "../../db/system/musicCredentialSettingsStore";
import { fetchManagedMusicLink } from "./managedLink";
import { persistKgCredentialDevice } from "./kgCredentialDevice";
import { encryptCredential } from "./secret";
import {
  detectKgRuntimeInvalidReason,
  disableKgCredentialForRuntimeInvalid,
  is20017Response,
  isKnownNonAccountKg502,
} from "./kgRuntimeInvalidService";

async function createFixture() {
  process.env.MUSIC_CREDENTIALS_KEY = "b".repeat(64);
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys=ON");
  const db = new SqliteClient(raw);
  initSchema(raw);
  await initializeSqliteSchemaMetadata(db);
  return db;
}

async function seedContributed(db: SqliteClient, userId: string, credId: string, now: number, source: "kg" | "kg-lite", priority = 1) {
  await db.execute(
    "INSERT INTO users(id,email,username,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)",
    [userId, `${userId}@test.local`, userId, "hash", "", "default", now, now],
  );
  const cookie = `token=t-${credId}; userid=1001; dfid=df-${credId}`;
  await db.execute(
    "INSERT INTO music_source_credentials(id,source,name,cookie_encrypted,enabled,status,priority,revision,request_count,success_count,failure_count,created_at,updated_at,submitted_by_user_id,account_fingerprint) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [credId, source, `投稿-${credId}`, encryptCredential(cookie, credentialCipherContext(source, credId)), 1, "healthy", priority, 1, 0, 0, 0, now - DAY_MS, now - DAY_MS, userId, `fp-${credId}`],
  );
  await db.execute(
    "INSERT INTO music_credential_contributions(credential_id,user_id,source,review_status,review_mode,check_status,valid_until,next_check_at,checked_at,check_failures,manual_disabled,withdrawn_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
    [credId, userId, source, "approved", "auto", "passed", now + 30 * DAY_MS, now + DAY_MS, now - DAY_MS, 0, 0, null, now - DAY_MS],
  );
  await db.execute(
    "INSERT INTO music_contributors(user_id,became_at,account_count,active_account_count,total_downloads_earned,updated_at) VALUES(?,?,?,?,?,?)",
    [userId, now - DAY_MS, 1, 1, 0, now - DAY_MS],
  );
  await persistKgCredentialDevice(db, credId, source, cookie, `df-${credId}`);
}

test("KG/KL 取链 20017 与 502 识别规则（方案 A：排除已知非账号业务错误）", () => {
  assert.equal(is20017Response({ error_code: 20017 }), true);
  assert.equal(is20017Response({ errcode: 20017 }), true);
  assert.equal(is20017Response({ data: { error_code: 20017 } }), true);
  assert.equal(is20017Response({ error_code: 0 }), false);

  assert.equal(detectKgRuntimeInvalidReason("kg", 200, { status: 0, error_code: 20017 }), "error_20017");
  assert.equal(detectKgRuntimeInvalidReason("kg-lite", 502, { status: 0, error_code: 20017 }), "error_20017");
  assert.equal(detectKgRuntimeInvalidReason("kg", 502, { message: "Bad Gateway" }), "http_502");
  assert.equal(detectKgRuntimeInvalidReason("kg-lite", 502, null), "http_502");

  // 20028 优先交给 20028 短暂禁用逻辑，不走失效禁用
  assert.equal(detectKgRuntimeInvalidReason("kg", 502, { errcode: 20028, status: 2 }), null);
  assert.equal(detectKgRuntimeInvalidReason("kg-lite", 502, { error_code: 20028 }), null);

  // 已知非账号业务错误 502 不应误杀凭据
  assert.equal(isKnownNonAccountKg502({ status: 0, error_code: 35104 }), true);
  assert.equal(detectKgRuntimeInvalidReason("kg-lite", 502, { status: 0, error_code: 35104 }), null);
  assert.equal(detectKgRuntimeInvalidReason("kg-lite", 502, { status: 0, error_code: 20010 }), null);
  assert.equal(detectKgRuntimeInvalidReason("kg-lite", 502, { status: 3 }), null);
  assert.equal(detectKgRuntimeInvalidReason("kg-lite", 502, { tracker_through: { musicpack_advance: 1 } }), null);

  // 非 KG/KL 音源不触发
  assert.equal(detectKgRuntimeInvalidReason("wy", 502, { error_code: 20017 }), null);
  assert.equal(detectKgRuntimeInvalidReason("qq", 502, null), null);
});

test("KG/KL 取链遇 20017 / HTTP 502 自动切换、异步停用并仅发新版 firefly_credential_disabled 通知，35104 不误杀", async () => {
  const db = await createFixture();
  try {
    const now = Date.now();
    await writeCredentialSettings(db, {
      kgMode: "priority",
      kgLiteMode: "priority",
      wyMode: "round-robin",
      qqMode: "round-robin",
      miguMode: "round-robin",
      fivesingMode: "round-robin",
      qianqianMode: "round-robin",
      wyOs: "android",
      wyAppver: "9.6.22",
    });

    await seedContributed(db, "u-kg-1", "cred-kg-1", now, "kg", 1);
    await seedContributed(db, "u-kg-2", "cred-kg-2", now, "kg", 2);
    await seedContributed(db, "u-kl-1", "cred-kl-1", now, "kg-lite", 1);
    await seedContributed(db, "u-kl-2", "cred-kl-2", now, "kg-lite", 2);
    const store = new MusicCredentialStore(db);
    const adminKlId = await store.create({
      source: "kg-lite",
      name: "自建-KL",
      cookie: "token=t-admin-kl; userid=9001; dfid=df-admin-kl",
      priority: 3,
    });
    await persistKgCredentialDevice(db, adminKlId, "kg-lite", "token=t-admin-kl; userid=9001; dfid=df-admin-kl", "df-admin-kl");

    const signing = { secret: "test-secret", as: "test" };

    // 1) KG 投稿凭据遇 20017 -> 切换至 cred-kg-2 成功，cred-kg-1 异步禁用并仅发新版通知
    const kgRes = await fetchManagedMusicLink(
      db,
      "kg",
      new URL("https://example.test/kg-service/song/url?hash=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&quality=128"),
      signing,
      async (_input, init) => {
        const cookie = new Headers(init?.headers).get("cookie") ?? "";
        if (cookie.includes("t-cred-kg-1")) {
          return Response.json({ status: 0, error_code: 20017, data: { errmsg: "params invalid" } }, { status: 200 });
        }
        return Response.json({ error_code: 0, status: 1, url: ["https://audio.example.test/ok.mp3"] });
      },
    );
    assert.equal(kgRes.credentialId, "cred-kg-2");
    await new Promise(resolve => setTimeout(resolve, 60));

    const kg1 = await store.read("cred-kg-1");
    assert.equal(Number(kg1?.enabled), 0);
    assert.equal(kg1?.status, "invalid");
    assert.equal(kg1?.last_error, "error_20017");
    const kg1Contrib = await db.queryOne<{ check_status: string; next_check_at: number | null }>(
      "SELECT check_status,next_check_at FROM music_credential_contributions WHERE credential_id='cred-kg-1'",
    );
    assert.equal(kg1Contrib?.check_status, "expired");
    assert.equal(kg1Contrib?.next_check_at, null);
    const kg1Notif = await db.queryOne<{ template_code: string }>(
      "SELECT template_code FROM user_notifications WHERE user_id='u-kg-1'",
    );
    assert.equal(kg1Notif?.template_code, "firefly_credential_disabled");
    const kg1Dm = await db.queryOne<{ c: number }>("SELECT COUNT(*) c FROM direct_messages WHERE user_id='u-kg-1'");
    assert.equal(Number(kg1Dm?.c ?? 0), 0);
    const kg1Log = await db.queryOne<{ trigger_type: string; result: string }>(
      "SELECT trigger_type,result FROM music_credential_validation_logs WHERE credential_id='cred-kg-1' AND trigger_type='runtime_invalid'",
    );
    assert.equal(kg1Log?.result, "expired");

    // 2) KL 投稿凭据遇普通 HTTP 502 -> 切换至 cred-kl-2 成功，cred-kl-1 异步禁用并发新版通知
    const klRes = await fetchManagedMusicLink(
      db,
      "kg-lite",
      new URL("https://example.test/kl-service/song/url?hash=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&quality=128"),
      signing,
      async (_input, init) => {
        const cookie = new Headers(init?.headers).get("cookie") ?? "";
        if (cookie.includes("t-cred-kl-1")) {
          return new Response("Bad Gateway", { status: 502 });
        }
        return Response.json({ status: 1, priv_status: 1, url: ["https://audio.example.test/kl-ok.mp3"] });
      },
    );
    assert.equal(klRes.credentialId, "cred-kl-2");
    await new Promise(resolve => setTimeout(resolve, 60));

    const kl1 = await store.read("cred-kl-1");
    assert.equal(Number(kl1?.enabled), 0);
    assert.equal(kl1?.status, "invalid");
    assert.equal(kl1?.last_error, "http_502");
    const kl1Notif = await db.queryOne<{ template_code: string }>(
      "SELECT template_code FROM user_notifications WHERE user_id='u-kl-1'",
    );
    assert.equal(kl1Notif?.template_code, "firefly_credential_disabled");

    // 3) KL 遇 HTTP 502 + 35104（歌曲不存在）-> 不切换、不禁用、不发通知
    let klAttempts = 0;
    const notFoundRes = await fetchManagedMusicLink(
      db,
      "kg-lite",
      new URL("https://example.test/kl-service/song/url?hash=bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb&quality=128"),
      signing,
      async () => {
        klAttempts += 1;
        return Response.json({ status: 0, error_code: 35104 }, { status: 502 });
      },
    );
    assert.equal(notFoundRes.status, 502);
    assert.equal(klAttempts, 1);
    await new Promise(resolve => setTimeout(resolve, 60));
    const kl2 = await store.read("cred-kl-2");
    assert.equal(Number(kl2?.enabled), 1);
    assert.equal(kl2?.status, "healthy");

    // 4) 自建 KL 凭据禁用不发通知且幂等
    const d1 = await disableKgCredentialForRuntimeInvalid(db, adminKlId, { code: "http_502", httpStatus: 502, now: now + 5_000 });
    assert.deepEqual(d1, { disabled: true, alreadyDisabled: false, notified: false });
    const d2 = await disableKgCredentialForRuntimeInvalid(db, adminKlId, { code: "http_502", httpStatus: 502, now: now + 6_000 });
    assert.deepEqual(d2, { disabled: false, alreadyDisabled: true, notified: false });
  } finally {
    await db.close();
  }
});
