import assert from "node:assert/strict";
import { createHash, randomUUID } from "node:crypto";
import { rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { configManager } from "../../config/configManager";
import {
  UPDATE_DOWNLOAD_PROXY_BASE_URL_KEY,
  UPDATE_DOWNLOAD_PROXY_ENABLED_KEY,
  UPDATE_DOWNLOAD_PROXY_SECRET_KEY,
  UPDATE_DOWNLOAD_PROXY_TTL_SECONDS_KEY,
  normalizeUpdateDownloadProxyBaseUrl,
  normalizeUpdateDownloadProxySecret,
  normalizeUpdateDownloadProxyTtlSeconds,
} from "../../config/updateDownloadProxy";
import { initializeDatabase } from "../../db/appDb";
import {
  UpdateDownloadProxyError,
  buildBackupDesktopFeedUrl,
  extractReleaseFileIdFromUrl,
  getAdminUpdateDownloadProxyConfig,
  isProxySupportedReleaseObject,
  resolveReleaseProxyDownloadUrl,
  saveAdminUpdateDownloadProxyConfig,
  signUpdateProxyUrl,
} from "./updateDownloadProxyService";

const HTTPS = "https" + "://";
const FTP = "ftp" + "://";
const PROXY_HOST = "proxy.example.invalid";
const API_HOST = "api.example.invalid";
const PROXY_ORIGIN = HTTPS + PROXY_HOST;
const API_ORIGIN = HTTPS + API_HOST;

test("加速代理地址、密钥与有效期校验", () => {
  assert.equal(normalizeUpdateDownloadProxyBaseUrl(`  ${PROXY_ORIGIN}/  `), PROXY_ORIGIN);
  assert.equal(normalizeUpdateDownloadProxyBaseUrl(""), "");
  for (const invalidUrl of [
    FTP + PROXY_HOST,
    `${PROXY_ORIGIN}/path`,
    `${PROXY_ORIGIN}/?a=1`,
    `${PROXY_ORIGIN}/#hash`,
    `${HTTPS}user:pass@${PROXY_HOST}`,
    "not-a-url",
  ]) {
    assert.throws(() => normalizeUpdateDownloadProxyBaseUrl(invalidUrl));
  }

  assert.equal(normalizeUpdateDownloadProxySecret("  abc123def456  "), "abc123def456");
  assert.equal(normalizeUpdateDownloadProxySecret(""), "");
  assert.throws(() => normalizeUpdateDownloadProxySecret("******"));
  assert.throws(() => normalizeUpdateDownloadProxySecret("has space"));

  assert.equal(normalizeUpdateDownloadProxyTtlSeconds(900), 900);
  assert.throws(() => normalizeUpdateDownloadProxyTtlSeconds(30));
  assert.throws(() => normalizeUpdateDownloadProxyTtlSeconds(100000));
  assert.throws(() => normalizeUpdateDownloadProxyTtlSeconds(12.5));
});

test("加速代理签名与 Nginx Lua MD5 base64url 算法逐字节一致", () => {
  const secret = "test-shared-secret-0123456789abcdef";
  const objectKey = "pisamusic/releases/android/20261219/a3c64296-2bd1-4550-8492-79dcb59f16ec.apk";
  const nowMs = 1797755364000;
  const ttlSeconds = 900;
  const result = signUpdateProxyUrl(`${PROXY_ORIGIN}/`, objectKey, secret, ttlSeconds, nowMs);

  const expectedExpires = Math.floor(nowMs / 1000) + ttlSeconds;
  const expectedUri = `/${objectKey}`;
  const expectedMd5 = createHash("md5")
    .update(`${expectedExpires}${expectedUri} ${secret}`)
    .digest("base64url");

  assert.equal(result.expiresAt, expectedExpires * 1000);
  assert.equal(
    result.url,
    `${PROXY_ORIGIN}${expectedUri}?md5=${expectedMd5}&expires=${expectedExpires}`,
  );
});

test("PC 备用 feed 地址、文件 ID 提取与 R2 对象范围判定", () => {
  assert.equal(
    buildBackupDesktopFeedUrl(`${API_ORIGIN}/api/config/desktop-updates/win32/x64`),
    `${API_ORIGIN}/api/config/desktop-updates/backup/win32/x64`,
  );
  assert.equal(
    buildBackupDesktopFeedUrl(`${HTTPS}custom.invalid/other`, (p) => `${API_ORIGIN}${p}`),
    `${API_ORIGIN}/api/config/desktop-updates/backup/win32/x64`,
  );
  assert.equal(
    extractReleaseFileIdFromUrl(`${API_ORIGIN}/api/config/release-files/file-123/download`),
    "file-123",
  );
  assert.equal(extractReleaseFileIdFromUrl(`${API_ORIGIN}/app.apk`), null);

  assert.equal(
    isProxySupportedReleaseObject({
      provider: "r2",
      bucket: "cf-r2-public-apac",
      objectKey: "pisamusic/releases/android/20261219/app.apk",
    }),
    true,
  );
  assert.equal(
    isProxySupportedReleaseObject({
      provider: "r2",
      bucket: "cf-r2-public-apac",
      objectKey: "pisamusic/desktop-updates/win32/x64/v3.5.0/setup.exe",
    }),
    true,
  );
  assert.equal(
    isProxySupportedReleaseObject({
      provider: "qiniu",
      bucket: "qiniu-pub",
      objectKey: "pisamusic/releases/android/20261219/app.apk",
    }),
    false,
  );
  assert.equal(
    isProxySupportedReleaseObject({
      provider: "r2",
      bucket: "cf-r2-public-apac",
      objectKey: "pisamusic/account-avatars/u1/a.webp",
    }),
    false,
  );
});

test("加速代理后台读写、脱敏保护、通用配置隔离与签名分发", async () => {
  const dbPath = path.join(os.tmpdir(), `pisa-update-proxy-test-${randomUUID()}.db`);
  process.env.PISA_APP_DB_PATH = dbPath;
  process.env.DB_TYPE = "SQLITE";
  const db = await initializeDatabase();
  try {
    configManager.clearForTest();
    await configManager.initialize();

    // 专属配置不应暴露到通用运行时配置接口
    const genericSnap = configManager.getAdminSnapshot();
    assert.equal(UPDATE_DOWNLOAD_PROXY_ENABLED_KEY in genericSnap, false);
    assert.equal(UPDATE_DOWNLOAD_PROXY_BASE_URL_KEY in genericSnap, false);
    assert.equal(UPDATE_DOWNLOAD_PROXY_SECRET_KEY in genericSnap, false);
    assert.equal(UPDATE_DOWNLOAD_PROXY_TTL_SECONDS_KEY in genericSnap, false);
    await assert.rejects(() =>
      configManager.setManyFromAdmin([{ key: UPDATE_DOWNLOAD_PROXY_ENABLED_KEY, value: true }]),
    );

    const initial = getAdminUpdateDownloadProxyConfig();
    assert.deepEqual(initial, {
      enabled: false,
      baseUrl: "",
      hasSecret: false,
      secretPreview: "",
      ttlSeconds: 900,
      ready: false,
    });

    // 开启时缺少地址或密钥必须拒绝
    await assert.rejects(
      () => saveAdminUpdateDownloadProxyConfig({ enabled: true, baseUrl: "", secret: "" }),
      (err: unknown) => err instanceof UpdateDownloadProxyError && err.status === 400,
    );
    await assert.rejects(
      () =>
        saveAdminUpdateDownloadProxyConfig({
          enabled: true,
          baseUrl: PROXY_ORIGIN,
          secret: "",
        }),
      (err: unknown) => err instanceof UpdateDownloadProxyError && err.status === 400,
    );

    // 正常保存并启用
    const saved = await saveAdminUpdateDownloadProxyConfig({
      enabled: true,
      baseUrl: `${PROXY_ORIGIN}/`,
      secret: "abcd1234567890efgh",
      ttlSeconds: 1200,
    });
    assert.deepEqual(saved, {
      enabled: true,
      baseUrl: PROXY_ORIGIN,
      hasSecret: true,
      secretPreview: "abcd****efgh",
      ttlSeconds: 1200,
      ready: true,
    });

    // 留空密钥保存应保留原密钥
    const updatedTtlOnly = await saveAdminUpdateDownloadProxyConfig({
      enabled: true,
      baseUrl: PROXY_ORIGIN,
      secret: "",
      ttlSeconds: 600,
    });
    assert.equal(updatedTtlOnly.hasSecret, true);
    assert.equal(updatedTtlOnly.secretPreview, "abcd****efgh");
    assert.equal(updatedTtlOnly.ttlSeconds, 600);

    // R2 安装包可签发代理链接
    const resolved = await resolveReleaseProxyDownloadUrl(
      {
        provider: "r2",
        bucket: "cf-r2-public-apac",
        objectKey: "pisamusic/releases/android/20261220/demo.apk",
      },
      1797760000000,
    );
    assert.equal(resolved.proxied, true);
    assert.ok(resolved.url.startsWith(`${PROXY_ORIGIN}/pisamusic/releases/android/20261220/demo.apk?md5=`));
    assert.equal(resolved.expiresAt, 1797760600000);

    // 清空密钥并关闭代理
    const cleared = await saveAdminUpdateDownloadProxyConfig({
      enabled: false,
      baseUrl: PROXY_ORIGIN,
      clearSecret: true,
    });
    assert.equal(cleared.enabled, false);
    assert.equal(cleared.hasSecret, false);
    assert.equal(cleared.ready, false);

    // 关闭后拒绝签发代理链接
    await assert.rejects(
      () =>
        resolveReleaseProxyDownloadUrl({
          provider: "r2",
          bucket: "cf-r2-public-apac",
          objectKey: "pisamusic/releases/android/20261220/demo.apk",
        }),
      (err: unknown) => err instanceof UpdateDownloadProxyError && err.status === 404,
    );
  } finally {
    configManager.clearForTest();
    await db.close();
    await rm(dbPath, { force: true });
    await rm(`${dbPath}-wal`, { force: true });
    await rm(`${dbPath}-shm`, { force: true });
  }
});
