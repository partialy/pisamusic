import assert from "node:assert/strict";
import { createHash, randomUUID } from "node:crypto";
import { rm } from "node:fs/promises";
import path from "node:path";
import test from "node:test";
import { once } from "node:events";
import express from "express";
import jwt from "jsonwebtoken";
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
import { upsertAdminUser } from "../../db/admin/adminUserStore";
import { readInstallation } from "../../db/installationStore";
import { createFileRecord } from "../../db/files/fileRecordStore";
import { DEFAULT_APP_CONFIG } from "../../db/system/systemConfigStore";
import { AppShareTrackingError, resolveTrackedDownloadTarget } from "../appShareTrackingService";
import { getPublicReleases } from "../releaseHistoryService";
import { getAdminJwtSecret, requireAdminJwt } from "../../middleware/requireAdminJwt";
import { adminUpdatesRouter } from "../../routes/admin/adminUpdatesRouter";
import { configRouter } from "../../routes/config";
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
  const dbPath = path.resolve(__dirname, `../../../data/pisa-update-proxy-test-${randomUUID()}.db`);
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

    const installer = await createFileRecord({
      id: randomUUID(), usageType: "release-package", platform: "android", version: "1.0.0", assetType: "installer",
      provider: "r2", bucket: "cf-r2-public-apac", objectKey: "pisamusic/releases/android/20261220/demo.apk",
      hash: "", fileName: "demo.apk", mimeType: "application/vnd.android.package-archive", fileSize: 1024,
    }, db);
    const externalDownloadUrl = `${API_ORIGIN}/pisa.exe`;
    const publicReleases = await getPublicReleases({
      ...DEFAULT_APP_CONFIG.releases,
      android: { ...DEFAULT_APP_CONFIG.releases.android, available: true, downloadUrl: installer.downloadUrl },
      desktop: { ...DEFAULT_APP_CONFIG.releases.desktop, available: true, downloadUrl: externalDownloadUrl },
    }, (url) => url.startsWith("/") ? API_ORIGIN + url : url);
    assert.equal(publicReleases.android.downloadUrl, API_ORIGIN + installer.downloadUrl);
    assert.equal(publicReleases.android.backupDownloadAvailable, true);
    assert.equal(publicReleases.desktop.downloadUrl, externalDownloadUrl);
    assert.equal(publicReleases.desktop.backupDownloadAvailable, false);
    for (const platform of ["ios", "mac"] as const) {
      assert.equal(publicReleases[platform].available, false);
      assert.equal(publicReleases[platform].backupDownloadAvailable, false);
      assert.equal(publicReleases[platform].downloadUrl, "");
    }
    const trackedBackup = await resolveTrackedDownloadTarget(installer.downloadUrl, installer.id, { useBackupProxy: true });
    assert.equal(new URL(trackedBackup).origin, PROXY_ORIGIN);
    assert.equal(await resolveTrackedDownloadTarget(externalDownloadUrl, null), externalDownloadUrl);
    await assert.rejects(
      () => resolveTrackedDownloadTarget(externalDownloadUrl, null, { useBackupProxy: true }),
      (err: unknown) => err instanceof AppShareTrackingError && err.status === 404,
    );

    const macInstaller = await createFileRecord({
      id: randomUUID(), usageType: "release-package", platform: "mac", version: "1.0.0", assetType: "installer",
      provider: "r2", bucket: "cf-r2-public-apac", objectKey: "pisamusic/releases/mac/20261230/demo.dmg",
      hash: "", fileName: "demo.dmg", mimeType: "application/x-apple-diskimage", fileSize: 1024,
    }, db);
    const app = express();
    app.use(express.json());
    app.use("/api/config", configRouter);
    app.use("/api/admin", requireAdminJwt, adminUpdatesRouter);
    const server = app.listen(0, "127.0.0.1");
    await once(server, "listening");
    try {
      const address = server.address();
      assert.ok(address && typeof address !== "string");
      const origin = `http://127.0.0.1:${address.port}`;
      await db.execute("UPDATE app_installation SET initialized_at=? WHERE id=1", [Date.now()]);
      await upsertAdminUser({ username: "release-test", passwordHash: "unused" });
      const installation = await readInstallation(db);
      assert.ok(installation?.installation_id);
      const token = jwt.sign({ sub: "release-test", installationId: installation.installation_id }, getAdminJwtSecret(), { expiresIn: "1h" });
      const release = { latestVersion: "1.0.0", updateTime: "2026-12-30", officialUrl: API_ORIGIN, updateContent: "测试发布", available: true };
      const readReleases = async () => {
        const response = await fetch(`${origin}/api/config/releases`);
        assert.equal(response.status, 200);
        assert.equal(response.headers.get("cache-control"), "no-store");
        return (await response.json()).data as Awaited<ReturnType<typeof getPublicReleases>>;
      };
      const before = await readReleases();
      assert.equal(before.ios.available, false);
      assert.equal(before.mac.available, false);
      const publish = async (body: object) => fetch(`${origin}/api/admin/publish-update`, {
        method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": "application/json" },
        body: JSON.stringify({ ...release, ...body }),
      });
      const iosUrl = `${API_ORIGIN}/pisa.ipa`;
      const published = await Promise.all([
        publish({ platform: "ios", downloadUrl: iosUrl }),
        publish({ platform: "mac", downloadUrl: macInstaller.downloadUrl, releaseFileId: macInstaller.id }),
      ]);
      for (const response of published) assert.equal(response.status, 200, await response.text());
      const after = await readReleases();
      assert.equal(after.ios.available, true);
      assert.equal(after.ios.downloadUrl, iosUrl);
      assert.equal(after.mac.available, true);
      assert.equal(after.mac.backupDownloadAvailable, true);
      assert.equal(after.android.latestVersion, before.android.latestVersion);
      assert.equal(after.desktop.latestVersion, before.desktop.latestVersion);
      const iosDownload = await fetch(`${origin}/api/config/download/ios`, { redirect: "manual" });
      assert.equal(iosDownload.status, 302);
      assert.equal(iosDownload.headers.get("location"), iosUrl);
      const macDownload = await fetch(`${origin}/api/config/download/mac?route=backup`, { redirect: "manual" });
      assert.equal(macDownload.status, 302);
      assert.equal(new URL(macDownload.headers.get("location")!).origin, PROXY_ORIGIN);
      const macBackupApi = await fetch(`${origin}/api/config/releases/backup-download?platform=mac`);
      assert.equal(macBackupApi.status, 200);
      const macBackupBody = (await macBackupApi.json()) as { success: boolean; data: { platform: string; proxied: boolean; url: string } };
      assert.equal(macBackupBody.success, true);
      assert.equal(macBackupBody.data.platform, "mac");
      assert.equal(macBackupBody.data.proxied, true);
      assert.equal(new URL(macBackupBody.data.url).origin, PROXY_ORIGIN);
      const iosBackupApi = await fetch(`${origin}/api/config/releases/backup-download?platform=ios`);
      assert.equal(iosBackupApi.status, 404);
      for (const loopPath of ["/api/config/download/ios", "/api/config/download/mac"]) {
        await assert.rejects(
          () => resolveTrackedDownloadTarget(loopPath, null),
          (err: unknown) => err instanceof AppShareTrackingError && err.status === 500,
        );
      }
      const platforms = await db.query<{ platform: string }>("SELECT platform FROM download_records ORDER BY platform");
      assert.deepEqual(platforms.map(({ platform }) => platform), ["ios", "mac"]);
    } finally {
      await new Promise<void>((resolve, reject) => server.close((error) => error ? reject(error) : resolve()));
    }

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
