import assert from "node:assert/strict";
import { createHash, createHmac, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import express from "express";
import { randomFullKey, encrypt as encryptV1, decrypt as decryptV1 } from "./aesGcm";
import {
  buildV2RequestAad,
  buildV2ResponseAad,
  canonicalizeEncodedQuery,
  computeV2Signature,
  DEFAULT_DEV_ANDROID_PEPPER_HEX,
  DEFAULT_DEV_DESKTOP_PEPPER_HEX,
  DEFAULT_LOCAL_DEBUG_CERT_SHA256,
  decryptV2,
  deriveAndroidMasterKey,
  deriveDesktopMasterKey,
  EMPTY_SHA256_HEX,
  encryptV2,
  extractRawPathAndQuery,
  sha256Hex,
} from "./encryptionV2";

test("V2 crypto vectors match Node crypto primitives", () => {
  // RFC / NIST SHA-256 empty & "abc"
  assert.equal(sha256Hex(""), EMPTY_SHA256_HEX);
  assert.equal(sha256Hex("abc"), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");

  // Query canonicalization preserves encoding and sorts segments
  assert.equal(canonicalizeEncodedQuery("z=1&a=%E4%B8%AD&&b=2"), "a=%E4%B8%AD&b=2&z=1");
  assert.deepEqual(extractRawPathAndQuery("/api/search/v2?b=2&a=1#frag"), {
    encodedPath: "/api/search/v2",
    sortedEncodedQuery: "a=1&b=2",
  });

  // Master key derivation matches explicit HMAC-SHA256(rawPepper, cert|pkg|android|v2)
  const expectedMaster = createHmac("sha256", Buffer.from(DEFAULT_DEV_ANDROID_PEPPER_HEX, "hex"))
    .update(`${DEFAULT_LOCAL_DEBUG_CERT_SHA256}|cn.partialy.pm.debug|android|v2`)
    .digest();
  assert.deepEqual(
    deriveAndroidMasterKey(DEFAULT_DEV_ANDROID_PEPPER_HEX, DEFAULT_LOCAL_DEBUG_CERT_SHA256, "cn.partialy.pm.debug"),
    expectedMaster,
  );
  // Different cert yields completely different master key
  const wrongCert = "0".repeat(64);
  assert.notEqual(
    deriveAndroidMasterKey(DEFAULT_DEV_ANDROID_PEPPER_HEX, wrongCert, "cn.partialy.pm.debug").toString("hex"),
    expectedMaster.toString("hex"),
  );

  // Desktop master key is isolated from Android
  assert.notEqual(
    deriveDesktopMasterKey(DEFAULT_DEV_ANDROID_PEPPER_HEX, "cn.partialy.yixi").toString("hex"),
    expectedMaster.toString("hex"),
  );

  // Encrypt/decrypt roundtrip with AAD & UTF-8 emoji
  const randKey = randomFullKey();
  const aad = buildV2RequestAad({
    method: "POST",
    encodedPath: "/api/test",
    ts: "1735300000000",
    nonce: "abcdef0123456789abcdef0123456789",
    platform: "android",
  });
  const plain = JSON.stringify({ ts: 1735300000000, nonce: "abcdef0123456789abcdef0123456789", p: { msg: "你好🎵" } });
  const enc = encryptV2(expectedMaster, randKey, plain, aad);
  assert.equal(decryptV2(expectedMaster, randKey, enc, aad), plain);
  // Tampered AAD must fail decryption
  const wrongAad = buildV2RequestAad({
    method: "POST",
    encodedPath: "/api/other",
    ts: "1735300000000",
    nonce: "abcdef0123456789abcdef0123456789",
    platform: "android",
  });
  assert.throws(() => decryptV2(expectedMaster, randKey, enc, wrongAad));
  assert.equal(createHash("sha256").update(enc).digest("hex"), sha256Hex(enc));
});

test("V2 encryptionMiddleware: Android V2, tamper/replay/DoS protection, V1 lockdown & update compatibility", async () => {
  const dir = mkdtempSync(path.join(tmpdir(), "pisa-enc-v2-"));
  const origEnv = {
    DB_TYPE: process.env.DB_TYPE,
    PISA_APP_DB_PATH: process.env.PISA_APP_DB_PATH,
    NODE_ENV: process.env.NODE_ENV,
    ENC_V2_ANDROID_PEPPER: process.env.ENC_V2_ANDROID_PEPPER,
    ENC_V2_ANDROID_CERT_SHA256: process.env.ENC_V2_ANDROID_CERT_SHA256,
    ENC_V2_DESKTOP_PEPPER: process.env.ENC_V2_DESKTOP_PEPPER,
    ENC_ALLOW_LEGACY_V1_ALL: process.env.ENC_ALLOW_LEGACY_V1_ALL,
  };

  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = path.join(dir, "enc-v2.db");
  delete process.env.NODE_ENV;
  delete process.env.ENC_V2_ANDROID_PEPPER;
  delete process.env.ENC_V2_ANDROID_CERT_SHA256;
  delete process.env.ENC_V2_DESKTOP_PEPPER;
  delete process.env.ENC_ALLOW_LEGACY_V1_ALL;

  const { initializeDatabase } = await import("../db/appDb.js");
  const { encryptionMiddleware, setPlaintextPaths } = await import("../middleware/encryption.js");
  const { configRouter } = await import("../routes/config.js");

  const db = await initializeDatabase();
  const app = express();
  app.use(express.json());
  setPlaintextPaths(["/api/health"]);
  app.use(encryptionMiddleware());
  app.use("/api/config", configRouter);
  app.get("/api/test/echo", (req, res) => {
    res.json({ ok: true, query: req.query, encVersion: res.locals.encVersion, platform: res.locals.encPlatform });
  });
  app.post("/api/test/echo", (req, res) => {
    res.json({ ok: true, body: req.body, encVersion: res.locals.encVersion, platform: res.locals.encPlatform });
  });
  app.get("/api/admin/ping", (_req, res) => {
    res.json({ ok: true, admin: true });
  });

  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  const addr = server.address();
  assert.ok(addr && typeof addr !== "string");
  const origin = `http://127.0.0.1:${addr.port}`;

  const androidKey = deriveAndroidMasterKey(
    DEFAULT_DEV_ANDROID_PEPPER_HEX,
    DEFAULT_LOCAL_DEBUG_CERT_SHA256,
    "cn.partialy.pm.debug",
  );
  const desktopPepper = "11".repeat(32);
  const desktopKey = deriveDesktopMasterKey(desktopPepper, "cn.partialy.yixi");

  async function sendV2(params: {
    url: string;
    method?: string;
    body?: unknown;
    platform?: "android" | "desktop";
    masterKey?: Buffer;
    ts?: string;
    nonce?: string;
    randomHex?: string;
    overrideSign?: string;
    signUrl?: string;
  }) {
    const method = (params.method ?? "GET").toUpperCase();
    const platform = params.platform ?? "android";
    const key = params.masterKey ?? androidKey;
    const ts = params.ts ?? String(Date.now());
    const nonce = params.nonce ?? randomUUID().replace(/-/g, "");
    const randomHex = params.randomHex ?? randomFullKey();
    const { encodedPath, sortedEncodedQuery } = extractRawPathAndQuery(params.url);
    const signTarget = extractRawPathAndQuery(params.signUrl ?? params.url);

    const encData =
      params.body === undefined
        ? ""
        : encryptV2(
            key,
            randomHex,
            JSON.stringify({ ts: Number(ts), nonce, p: params.body }),
            buildV2RequestAad({ method, encodedPath, ts, nonce, platform }),
          );
    const sign =
      params.overrideSign ??
      computeV2Signature(key, {
        method,
        encodedPath: signTarget.encodedPath,
        sortedEncodedQuery: signTarget.sortedEncodedQuery,
        bodyHashHex: encData ? sha256Hex(encData) : EMPTY_SHA256_HEX,
        ts,
        nonce,
        platform,
        fullKeyHex: randomHex,
      });
    const headers: Record<string, string> = {
      "x-pm-enc-ver": "2",
      "x-pm-enc-platform": platform,
      "x-pm-random": randomHex,
      "x-pm-ts": ts,
      "x-pm-nonce": nonce,
      "x-pm-sign": sign,
    };
    if (params.body !== undefined) headers["content-type"] = "application/json";
    const res = await fetch(origin + params.url, {
      method,
      headers,
      body: params.body === undefined ? undefined : JSON.stringify({ isEnc: true, encData }),
    });
    const raw = (await res.json()) as Record<string, unknown>;
    let decoded: Record<string, unknown> = raw;
    if (raw.isEnc === true && typeof raw.encData === "string") {
      const respKey = res.headers.get("x-pm-random")!;
      decoded = JSON.parse(decryptV2(key, respKey, raw.encData, buildV2ResponseAad(respKey, platform)));
    }
    return { res, decoded, ts, nonce, randomHex };
  }

  async function sendV1(url: string, method = "GET", body?: unknown) {
    const reqKey = randomFullKey();
    const headers: Record<string, string> = { "x-pm-random": reqKey, "x-pm-enc-ver": "1" };
    if (body !== undefined) headers["content-type"] = "application/json";
    const res = await fetch(origin + url, {
      method,
      headers,
      body:
        body === undefined
          ? undefined
          : JSON.stringify({
              isEnc: true,
              encData: encryptV1(reqKey, JSON.stringify({ ts: Date.now(), nonce: randomUUID(), p: body })),
            }),
    });
    const raw = (await res.json()) as Record<string, unknown>;
    let decoded: Record<string, unknown> = raw;
    if (raw.isEnc === true && typeof raw.encData === "string") {
      decoded = JSON.parse(decryptV1(res.headers.get("x-pm-random")!, raw.encData));
    }
    return { res, decoded };
  }

  try {
    // 1. Valid Android V2 GET with unsorted query params & UTF-8
    const getOk = await sendV2({ url: "/api/test/echo?z=2&a=%E4%B8%AD" });
    assert.equal(getOk.res.status, 200);
    assert.equal(getOk.res.headers.get("x-pm-enc-ver"), "2");
    assert.equal(getOk.res.headers.get("x-pm-enc-platform"), "android");
    assert.ok(Number(getOk.res.headers.get("x-pm-server-time")) > 0);
    assert.equal(getOk.decoded.encVersion, 2);
    assert.equal((getOk.decoded.query as Record<string, string>).a, "中");

    // 2. Valid Android V2 POST with emoji payload
    const postOk = await sendV2({ url: "/api/test/echo", method: "POST", body: { title: "夜曲🎵" } });
    assert.equal(postOk.res.status, 200);
    assert.deepEqual(postOk.decoded.body, { title: "夜曲🎵" });

    // 3. Tampered query / path fails
    const tamperedQuery = await sendV2({
      url: "/api/test/echo?a=hacked",
      signUrl: "/api/test/echo?a=safe",
    });
    assert.equal(tamperedQuery.res.status, 401);

    // 4. Fake signature must NOT poison nonce cache
    const sharedNonce = randomUUID().replace(/-/g, "");
    const badSig = await sendV2({
      url: "/api/test/echo?k=1",
      nonce: sharedNonce,
      overrideSign: "0".repeat(64),
    });
    assert.equal(badSig.res.status, 401);
    const afterBadSig = await sendV2({ url: "/api/test/echo?k=1", nonce: sharedNonce });
    assert.equal(afterBadSig.res.status, 200);

    // 5. Replaying same valid nonce fails
    const replay = await sendV2({ url: "/api/test/echo?k=1", nonce: sharedNonce });
    assert.equal(replay.res.status, 401);

    // 6. Expired timestamp fails
    const expired = await sendV2({
      url: "/api/test/echo",
      ts: String(Date.now() - 6 * 60 * 1000),
    });
    assert.equal(expired.res.status, 401);

    // 7. Wrong APK cert derived key fails silently with 401
    const repackKey = deriveAndroidMasterKey(DEFAULT_DEV_ANDROID_PEPPER_HEX, "a".repeat(64), "cn.partialy.pm.debug");
    const repack = await sendV2({ url: "/api/test/echo", masterKey: repackKey });
    assert.equal(repack.res.status, 401);

    // 8. V1 blocked on regular business APIs with ENCRYPTION_UPGRADE_REQUIRED
    const v1Blocked = await sendV1("/api/test/echo");
    assert.equal(v1Blocked.res.status, 401);
    assert.equal(v1Blocked.decoded.errorKey, "ENCRYPTION_UPGRADE_REQUIRED");

    // 9. V1 still works for /api/admin/*
    const v1Admin = await sendV1("/api/admin/ping");
    assert.equal(v1Admin.res.status, 200);
    assert.equal(v1Admin.decoded.admin, true);

    // 10. V1 still works for /api/config/check-update
    const v1CheckUpdate = await sendV1("/api/config/check-update");
    assert.equal(v1CheckUpdate.res.status, 200);
    assert.equal(v1CheckUpdate.decoded.success, true);

    // 11. V1 POST /api/config/startup returns minimal update skeleton with NO sensitive endpoints/gatewaySign
    const v1Startup = await sendV1("/api/config/startup", "POST", { device: { deviceName: "old" } });
    assert.equal(v1Startup.res.status, 200);
    const startupData = v1Startup.decoded.data as {
      bootstrap: { endpoints: Record<string, string>; gatewaySign: { secret: string; as: string }; musicSources?: unknown };
      device: { id: string; locked: boolean };
      update: unknown;
      agreement: { acceptedUpToDate: boolean };
    };
    assert.equal(startupData.device.id, "legacy-update-only");
    assert.equal(startupData.device.locked, false);
    assert.equal(startupData.agreement.acceptedUpToDate, true);
    const placeholderUrl = "https://music-runtime.invalid/";
    for (const field of [
      "kgBaseUrl",
      "wyBaseUrl",
      "proxyBaseUrl",
      "kwBaseUrl",
      "kgSongUrl",
      "wySongUrl",
      "wySongUrlV1",
    ] as const) {
      assert.equal(startupData.bootstrap.endpoints[field], placeholderUrl);
    }
    assert.equal(startupData.bootstrap.endpoints.msBaseUrl, "");
    assert.equal(startupData.bootstrap.gatewaySign.secret, "");
    assert.equal(startupData.bootstrap.musicSources, undefined);
    assert.ok(startupData.update);

    // 12. V1 GET /api/config/bootstrap returns stripped placeholder endpoints + updater.desktop
    const v1Bootstrap = await sendV1("/api/config/bootstrap");
    assert.equal(v1Bootstrap.res.status, 200);
    const v1BootData = v1Bootstrap.decoded.data as {
      endpoints: Record<string, string>;
      gatewaySign: { secret: string };
      updater?: { desktop?: unknown };
    };
    assert.equal(v1BootData.endpoints.kgBaseUrl, placeholderUrl);
    assert.equal(v1BootData.endpoints.wySongUrlV1, placeholderUrl);
    assert.equal(v1BootData.gatewaySign.secret, "");
    assert.ok(v1BootData.updater?.desktop, "V1 bootstrap must keep updater.desktop for 3.8 manual update check");

    // 13. V1 POST /api/config/desktop-startup returns minimal update skeleton with placeholder endpoints & NO sensitive config
    const v1DesktopStartup = await sendV1("/api/config/desktop-startup", "POST", { device: { clientId: "old-pc" } });
    assert.equal(v1DesktopStartup.res.status, 200);
    const desktopStartupData = v1DesktopStartup.decoded.data as {
      bootstrap: { endpoints: Record<string, string>; gatewaySign: { secret: string; as: string }; musicSources?: unknown; updater?: { desktop?: unknown } };
      device: { id: string; locked: boolean };
      update: unknown;
      agreement: { acceptedUpToDate: boolean };
    };
    assert.equal(desktopStartupData.device.id, "legacy-update-only");
    assert.equal(desktopStartupData.device.locked, false);
    assert.equal(desktopStartupData.agreement.acceptedUpToDate, true);
    assert.equal(desktopStartupData.bootstrap.endpoints.kgBaseUrl, placeholderUrl);
    assert.equal(desktopStartupData.bootstrap.gatewaySign.secret, "");
    assert.equal(desktopStartupData.bootstrap.musicSources, undefined);
    assert.ok(desktopStartupData.bootstrap.updater?.desktop);
    assert.ok(desktopStartupData.update);

    // 14. Bare GET /api/config/bootstrap stays stripped even if legacy DB whitelist still lists it
    setPlaintextPaths(["/api/health", "/api/config/bootstrap"]);
    const bareBootstrap = await fetch(origin + "/api/config/bootstrap");
    assert.equal(bareBootstrap.status, 200);
    const bareBootstrapJson = (await bareBootstrap.json()) as {
      data: { endpoints: Record<string, string>; gatewaySign: { secret: string; as: string } };
    };
    assert.equal(bareBootstrapJson.data.endpoints.kgBaseUrl, placeholderUrl);
    assert.equal(bareBootstrapJson.data.gatewaySign.secret, "");
    setPlaintextPaths(["/api/health"]);

    // 14b. Pure V2 config endpoints (/api/config/v2/*) reject V1 unconditionally
    for (const [method, url, body] of [
      ["POST", "/api/config/v2/startup", { device: { deviceName: "old" } }],
      ["POST", "/api/config/v2/desktop-startup", { device: { clientId: "old-pc" } }],
      ["GET", "/api/config/v2/bootstrap", undefined],
      ["GET", "/api/config/v2/check-update", undefined],
    ] as const) {
      const res = await sendV1(url, method, body);
      assert.equal(res.res.status, 401, `${method} ${url} must reject V1`);
      assert.equal(res.decoded.errorKey, "ENCRYPTION_UPGRADE_REQUIRED");
    }

    // 14c. Pure V2 config endpoints stay blocked even if accidentally added to plaintext whitelist
    setPlaintextPaths(["/api/health", "/api/config/v2/bootstrap", "/api/config/v2/check-update"]);
    for (const url of ["/api/config/v2/bootstrap", "/api/config/v2/check-update"]) {
      const bareRes = await fetch(origin + url);
      assert.equal(bareRes.status, 401, `bare GET ${url} must still be rejected`);
      const bareBody = (await bareRes.json()) as { errorKey?: string };
      assert.equal(bareBody.errorKey, "ENCRYPTION_UPGRADE_REQUIRED");
      const v1PlainRes = await sendV1(url);
      assert.equal(v1PlainRes.res.status, 401, `V1 GET ${url} under plaintext whitelist must still be rejected`);
      assert.equal(v1PlainRes.decoded.errorKey, "ENCRYPTION_UPGRADE_REQUIRED");
    }
    setPlaintextPaths(["/api/health"]);

    // 14d. Valid Android V2 & Desktop V2 succeed on /api/config/v2/*
    const v2AndroidBoot = await sendV2({ url: "/api/config/v2/bootstrap", platform: "android" });
    assert.equal(v2AndroidBoot.res.status, 200);
    assert.equal(v2AndroidBoot.decoded.success, true);
    assert.notEqual((v2AndroidBoot.decoded.data as { version?: string }).version, "legacy-update-only");

    const v2AndroidCheckUpdate = await sendV2({ url: "/api/config/v2/check-update", platform: "android" });
    assert.equal(v2AndroidCheckUpdate.res.status, 200);
    assert.equal(v2AndroidCheckUpdate.decoded.success, true);

    const v2AndroidStartup = await sendV2({
      url: "/api/config/v2/startup",
      method: "POST",
      platform: "android",
      body: {
        device: {
          androidId: "abcdef0123456789",
          deviceName: "TestPhone",
          brand: "TestBrand",
          model: "TestModel",
          osVersion: "15",
          sdkVersion: 35,
          appVersion: "3.9.0",
          appVersionCode: 390,
        },
      },
    });
    assert.equal(v2AndroidStartup.res.status, 200);
    assert.equal(v2AndroidStartup.decoded.success, true);
    assert.notEqual((v2AndroidStartup.decoded.data as { device: { id: string } }).device.id, "legacy-update-only");

    // 15. Desktop V2 uses dev fallback in non-production when unset, disables dev default as soon as explicit pepper is set (even without NODE_ENV=production)
    const devDesktopKey = deriveDesktopMasterKey(DEFAULT_DEV_DESKTOP_PEPPER_HEX, "cn.partialy.yixi");
    const v2DesktopStartup = await sendV2({
      url: "/api/config/v2/desktop-startup",
      method: "POST",
      platform: "desktop",
      masterKey: devDesktopKey,
      body: {
        device: {
          clientId: "pc-v2-test",
          deviceName: "TestPC",
          hostname: "TEST-HOST",
          osName: "Windows_NT",
          osVersion: "10.0.22631",
          platform: "win32",
          arch: "x64",
          appVersion: "3.9.0",
        },
      },
    });
    assert.equal(v2DesktopStartup.res.status, 200);
    assert.equal(v2DesktopStartup.decoded.success, true);
    assert.notEqual((v2DesktopStartup.decoded.data as { device: { id: string } }).device.id, "legacy-update-only");

    const v2DesktopBoot = await sendV2({
      url: "/api/config/v2/bootstrap",
      platform: "desktop",
      masterKey: devDesktopKey,
    });
    assert.equal(v2DesktopBoot.res.status, 200);
    assert.notEqual((v2DesktopBoot.decoded.data as { version?: string }).version, "legacy-update-only");

    const desktopDevOk = await sendV2({ url: "/api/test/echo", platform: "desktop", masterKey: devDesktopKey });
    assert.equal(desktopDevOk.res.status, 200);
    assert.equal(desktopDevOk.res.headers.get("x-pm-enc-platform"), "desktop");
    assert.equal(desktopDevOk.decoded.platform, "desktop");

    // Explicit desktop pepper without NODE_ENV=production MUST reject dev key
    process.env.ENC_V2_DESKTOP_PEPPER = desktopPepper;
    const desktopDevRejected = await sendV2({ url: "/api/test/echo", platform: "desktop", masterKey: devDesktopKey });
    assert.equal(desktopDevRejected.res.status, 401);
    const desktopOk = await sendV2({ url: "/api/test/echo", platform: "desktop", masterKey: desktopKey });
    assert.equal(desktopOk.res.status, 200);
    assert.equal(desktopOk.res.headers.get("x-pm-enc-platform"), "desktop");
    assert.equal(desktopOk.decoded.platform, "desktop");

    // Explicit android pepper/cert without NODE_ENV=production MUST reject default debug key
    const prodAndroidPepper = "22".repeat(32);
    const prodAndroidCert = "33".repeat(32);
    process.env.ENC_V2_ANDROID_PEPPER = prodAndroidPepper;
    process.env.ENC_V2_ANDROID_CERT_SHA256 = prodAndroidCert;
    const androidDevRejected = await sendV2({ url: "/api/test/echo", platform: "android", masterKey: androidKey });
    assert.equal(androidDevRejected.res.status, 401);
    const prodAndroidKey = deriveAndroidMasterKey(prodAndroidPepper, prodAndroidCert, "cn.partialy.pm");
    const androidProdOk = await sendV2({ url: "/api/test/echo", platform: "android", masterKey: prodAndroidKey });
    assert.equal(androidProdOk.res.status, 200);
    delete process.env.ENC_V2_ANDROID_PEPPER;
    delete process.env.ENC_V2_ANDROID_CERT_SHA256;

    // Production mode with unset desktop pepper must reject
    delete process.env.ENC_V2_DESKTOP_PEPPER;
    process.env.NODE_ENV = "production";
    const desktopProdDisabled = await sendV2({ url: "/api/test/echo", platform: "desktop", masterKey: desktopKey });
    assert.equal(desktopProdDisabled.res.status, 401);

    // 16. Emergency rollback ENC_ALLOW_LEGACY_V1_ALL=true restores full response on legacy /bootstrap only; /v2/* stays strictly V2
    process.env.ENC_ALLOW_LEGACY_V1_ALL = "true";
    const rollbackLegacyBoot = await sendV1("/api/config/bootstrap");
    assert.equal(rollbackLegacyBoot.res.status, 200);
    assert.notEqual(
      (rollbackLegacyBoot.decoded.data as { version?: string }).version,
      "legacy-update-only",
    );
    for (const url of ["/api/config/v2/bootstrap", "/api/config/v2/check-update"]) {
      const rollbackV2Rejected = await sendV1(url);
      assert.equal(rollbackV2Rejected.res.status, 401, `V1 GET ${url} must remain rejected even with ENC_ALLOW_LEGACY_V1_ALL=true`);
      assert.equal(rollbackV2Rejected.decoded.errorKey, "ENCRYPTION_UPGRADE_REQUIRED");
    }
    delete process.env.ENC_ALLOW_LEGACY_V1_ALL;
  } finally {
    await new Promise<void>((resolve) => server.close(() => resolve()));
    await db.close();
    rmSync(dir, { recursive: true, force: true });
    for (const [k, v] of Object.entries(origEnv)) {
      if (v === undefined) delete process.env[k];
      else process.env[k] = v;
    }
  }
});
