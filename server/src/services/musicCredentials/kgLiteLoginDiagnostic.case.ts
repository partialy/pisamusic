import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import { initializeDatabase } from "../../db/appDb";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { createAdminCredential, replaceAdminCredentialCookie } from "./adminService";
import { parseCookie } from "./cookie";
import {
  cancelKgLiteLogin, checkKgLiteLogin, commitKgLiteLogin, saveKgLiteLoginSettings, startKgLiteLogin, verifyKgLiteLogin,
} from "./kgLiteLoginDiagnostic";
import { cancelLogin, commitLogin, getLogin, saveLoginConfig, startLogin } from "./loginSession";

function response(body: unknown, cookies: string[] = []) {
  const headers = new Headers();
  for (const cookie of cookies) headers.append("Set-Cookie", cookie);
  return Response.json(body, { headers });
}

test("概念版扫码和短信保存完整 Cookie，同源去重并隔离普通酷狗", async () => {
  const filename = path.resolve("data", `kg-lite-login-${randomUUID()}.db`);
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = filename;
  process.env.MUSIC_CREDENTIALS_KEY = "8".repeat(64);
  const db = await initializeDatabase();
  const store = new MusicCredentialStore(db);
  const oldFetch = globalThis.fetch;
  const userid = "14681";
  globalThis.fetch = async (target, init) => {
    const { pathname } = new URL(String(target));
    const inbound = new Headers(init?.headers).get("Cookie");
    const platform = pathname.startsWith("/kg-lite/") ? "lite" : "android";
    if (pathname.endsWith("/qr/key")) return response({ status: 1, data: { qrcode: "fixture-qr-key" } }, [
      `KUGOU_API_PLATFORM=${platform}; Path=/`, "device_id=device-fixture; HttpOnly", "blank=; Path=/",
    ]);
    if (pathname.endsWith("/qr/create")) {
      assert.match(inbound ?? "", /device_id=device-fixture/);
      return response({ code: 200, data: { base64: "data:image/png;base64,AA==", cookie: "json_device=json-fixture" } }, ["step_cookie=create-fixture"]);
    }
    if (pathname.endsWith("/qr/check")) {
      assert.match(inbound ?? "", /step_cookie=create-fixture/);
      return response({ status: 1, error_code: 0, data: { status: 4, userid: Number(userid), token: "auth-fixture", nickname: "测试账号" } }, [
        "token=auth-fixture; Path=/kg-lite/", `userid=${userid}; Path=/kg-lite/`, "extra_key=future=value; Secure",
      ]);
    }
    if (pathname.endsWith("/user/vip/detail")) {
      return response({ status: 1, data: { userid: Number(userid) } }, ["verify_key=verify-fixture"]);
    }
    if (pathname.endsWith("/captcha/sent")) return response({ status: 1 }, ["KUGOU_API_PLATFORM=lite", "challenge=sms-fixture"]);
    assert.match(inbound ?? "", /challenge=sms-fixture/);
    if (JSON.parse(String(init?.body)).code === "000000") return response({ status: 1, data: { userid: 14682 } });
    return response({ status: 1, data: { userid: 14682, token: "sms-token-fixture" } }, ["another_key=another-fixture"]);
  };
  try {
    await saveKgLiteLoginSettings({ baseUrl: "http://localhost:31002/kg-lite/", sms: true });
    const input = { name: "扫码测试", priority: 3 };
    const first = await startKgLiteLogin("owner", { method: "qr" });
    await assert.rejects(commitKgLiteLogin("owner", first.sessionId, input), /请先完成/);
    const authorized = await checkKgLiteLogin("owner", first.sessionId);
    assert.equal(authorized.canSave, true);
    const { id } = await commitKgLiteLogin("owner", first.sessionId, input);
    assert.deepEqual(await commitKgLiteLogin("owner", first.sessionId, input), { id });
    await assert.rejects(commitKgLiteLogin("other-owner", first.sessionId, input), /不存在/);
    const saved = await store.readSecret(id);
    assert.equal(saved?.cookie, authorized.cookie);
    assert.equal(saved?.row.enabled, 0);
    assert.equal(saved?.row.priority, 3);
    assert.deepEqual(Object.fromEntries(parseCookie(saved!.cookie).map(pair => [pair.name, pair.value])), {
      KUGOU_API_PLATFORM: "lite", device_id: "device-fixture", blank: "",
      step_cookie: "create-fixture", json_device: "json-fixture", token: "auth-fixture", userid: "14681", extra_key: "future=value",
    });
    const raw = await db.queryOne<{ cookie_encrypted: string }>("SELECT cookie_encrypted FROM music_source_credentials WHERE id=?", [id]);
    assert.doesNotMatch(raw!.cookie_encrypted, /auth-fixture|device-fixture/);

    const repeated = await startKgLiteLogin("owner", { method: "qr" });
    await checkKgLiteLogin("owner", repeated.sessionId);
    await assert.rejects(commitKgLiteLogin("owner", repeated.sessionId, input), { status: 409 });
    cancelKgLiteLogin("owner", repeated.sessionId);

    await saveLoginConfig("kg", { baseUrl: "http://localhost:31001/kg/", sms: false });
    const kg = await startLogin("owner", { source: "kg", method: "qr" });
    assert.equal((await getLogin("owner", kg.sessionId)).state, "AUTHORIZED");
    const normal = await commitLogin("owner", kg.sessionId, { name: "普通酷狗" });
    const normalSecret = await store.readSecret(normal.id);
    assert.equal(normalSecret?.row.source, "kg");
    assert.match(normalSecret!.cookie, /KUGOU_API_PLATFORM=android/);
    assert.match(normalSecret!.cookie, /extra_key=future=value; verify_key=verify-fixture/);
    cancelLogin("owner", kg.sessionId);
    await assert.rejects(createAdminCredential({ source: "kg-lite", name: "相同账号", cookie: saved!.cookie }), { status: 409 });
    await assert.rejects(replaceAdminCredentialCookie(id, { revision: 1, cookie: "KUGOU_API_PLATFORM=lite; token=fixture; userid=999" }), { status: 409 });

    const sms = await startKgLiteLogin("owner", { method: "sms", phone: "13800000000" });
    assert.equal((await verifyKgLiteLogin("owner", sms.sessionId, { code: "000000" })).canSave, undefined);
    await assert.rejects(commitKgLiteLogin("owner", sms.sessionId, input), /请先完成/);
    assert.equal((await verifyKgLiteLogin("owner", sms.sessionId, { code: "000123" })).canSave, true);
    const second = await commitKgLiteLogin("owner", sms.sessionId, { name: "短信测试" });
    assert.match((await store.readSecret(second.id))!.cookie, /challenge=sms-fixture/);
    assert.equal((await store.list("kg-lite")).length, 2);
    assert.equal((await store.list("kg")).length, 1);
  } finally {
    globalThis.fetch = oldFetch;
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(filename + suffix, { force: true });
  }
});
