import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdtempSync, rmSync, rmdirSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import express from "express";

type Update = { latestVersion: string; forceUpdate: boolean; minSupportedVersion: string | null };
type Publication = { id: string; update: Update };

test("Android 和 Windows 的最低可用版本按平台独立生效", async (t) => {
  const dir = mkdtempSync(path.resolve("android-update-test-"));
  const dbPath = path.join(dir, "fixture.db");
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = dbPath;
  const { initializeDatabase } = await import("../db/appDb.js");
  const db = await initializeDatabase();
  const { readAppConfig } = await import("../db/configStore.js");
  const { configRouter } = await import("./config.js");
  const { adminUpdatesRouter } = await import("./admin/adminUpdatesRouter.js");

  const app = express();
  app.use(express.json());
  app.use("/api/admin", adminUpdatesRouter);
  app.use("/api/config", (req, res, next) => {
    // 这里从已完成协议处理的路由边界开始验证升级业务。
    if (req.path.startsWith("/v2/")) res.locals.encVersion = 2;
    else if (req.path === "/startup" || req.path === "/desktop-startup") res.locals.encVersion = 1;
    next();
  }, configRouter);
  const server = app.listen(0, "127.0.0.1");
  t.after(async () => {
    await new Promise<void>((resolve, reject) => server.close((error) => error ? reject(error) : resolve()));
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(dbPath + suffix, { force: true });
    rmdirSync(dir);
  });
  await once(server, "listening");
  const address = server.address();
  assert.ok(address && typeof address !== "string");
  const origin = "http://127.0.0.1:" + address.port;

  async function request<T>(url: string, options: { method?: string; body?: unknown; status?: number } = {}): Promise<T> {
    const response = await fetch(origin + url, {
      method: options.method ?? (options.body === undefined ? "GET" : "POST"),
      headers: options.body === undefined ? undefined : { "content-type": "application/json" },
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
    });
    const payload = await response.json() as { code: number; msg: string; data: T };
    assert.equal(response.status, options.status ?? 200, url + " " + payload.msg);
    assert.equal(payload.code, response.ok ? 0 : response.status, payload.msg);
    return payload.data;
  }

  const publishPath = "/api/admin/publish-update";
  const { desktop, ios, mac } = (await readAppConfig()).releases;
  const release = {
    platform: "android",
    latestVersion: "3.9.1",
    updateTime: "2027-01-01",
    downloadUrl: "https://example.test/android.apk",
    officialUrl: "https://example.test",
    updateContent: "修复记录",
    available: true,
    forceUpdate: false,
  };
  const first = await request<Publication>(publishPath, {
    body: { ...release, latestVersion: "3.9", forceUpdate: true },
  });
  assert.equal(first.update.minSupportedVersion, "3.9.0");
  // 模拟只有原强更开关、没有最低版本字段的历史发行记录。
  await db.execute("UPDATE release_info SET min_supported_version=NULL WHERE platform='android'");
  await db.execute("UPDATE update_history SET min_supported_version=NULL WHERE id=?", [first.id]);
  const { invalidateAppConfigCache } = await import("../services/appConfigCache.js");
  invalidateAppConfigCache();
  const patch = await request<Publication>(publishPath, { body: release });
  assert.equal(patch.update.minSupportedVersion, "3.9.0");
  assert.equal(patch.update.forceUpdate, false);

  function assertPatch(update: Update, forceUpdate: boolean) {
    assert.equal(update.latestVersion, "3.9.1");
    assert.equal(update.minSupportedVersion, "3.9.0");
    assert.equal(update.forceUpdate, forceUpdate);
  }

  const legacyCheck = await request<Update>("/api/config/check-update");
  assertPatch(legacyCheck, true);
  assertPatch(await request<Update>("/api/config/v2/check-update?currentVersion=3.8.0"), true);
  assertPatch(await request<Update>("/api/config/v2/check-update?currentVersion=3.9.0"), false);
  assertPatch(await request<Update>("/api/config/v2/check-update?currentVersion=v3.9"), false);
  assertPatch(await request<Update>("/api/config/v2/check-update?currentVersion=3.10.0"), false);
  assertPatch(await request<Update>("/api/config/v2/check-update"), false);

  const device = {
    androidId: "1800000000111111",
    deviceName: "测试设备",
    brand: "测试品牌",
    model: "测试型号",
    osVersion: "15",
    sdkVersion: 35,
    appVersionCode: 380,
    appVersion: "3.8.0",
  };
  const legacyStartup = await request<{ update: Update }>("/api/config/startup", { body: { device } });
  assertPatch(legacyStartup.update, true);
  const currentStartup = await request<{ update: Update }>("/api/config/v2/startup", {
    body: { device: { ...device, appVersionCode: 390, appVersion: "3.9.0" } },
  });
  assertPatch(currentStartup.update, false);

  const { queryUpdateHistoryPage } = await import("../db/updates/updateHistoryQueryStore.js");
  const history = await queryUpdateHistoryPage({ platform: "android", offset: 0, limit: 15 });
  assert.equal(history.items.find((item) => item.id === patch.id)?.minSupportedVersion, "3.9.0");
  await request(publishPath, { body: { ...release, minSupportedVersion: "3.10.0" }, status: 400 });
  const edited = await request<Publication>("/api/admin/update-history/" + patch.id, {
    method: "PUT", body: { ...release, updateContent: "补充修复记录" },
  });
  assertPatch(edited.update, false);
  const cleared = await request<Publication>(publishPath, {
    body: { ...release, latestVersion: "3.9.2", minSupportedVersion: null },
  });
  assert.equal(cleared.update.minSupportedVersion, null);
  assert.equal((await request<Update>("/api/config/check-update")).forceUpdate, false);
  const after = (await readAppConfig()).releases;
  assert.deepEqual([after.desktop, after.ios, after.mac], [desktop, ios, mac]);

  await t.test("Windows 3.9.1 继承 3.9.0，低于门槛强更，已达门槛可跳过", async () => {
    const windowsRelease = {
      ...release,
      platform: "desktop",
      downloadUrl: "https://example.test/windows.exe",
    };
    await request<Publication>(publishPath, {
      body: { ...windowsRelease, latestVersion: "3.9.0", forceUpdate: true },
    });
    const published = await request<Publication>(publishPath, { body: windowsRelease });
    assertPatch(published.update, false);

    for (const [version, force] of [["3.8.0", true], ["3.9.0", false], ["3.9.1", false]] as const) {
      const list = await request<{ desktop: Update }>("/api/config/releases?currentVersion=" + version);
      assertPatch(list.desktop, force);
      const device = {
        clientId: "windows-release-test",
        deviceName: "测试电脑",
        hostname: "release-test",
        osName: "Windows",
        osVersion: "11",
        platform: "win32",
        arch: "x64",
        appVersion: version,
      };
      for (const endpoint of ["/api/config/v2/desktop-startup", "/api/config/desktop-startup"]) {
        const startup = await request<{ update: Update }>(endpoint, { body: { device } });
        assertPatch(startup.update, force);
      }
    }

    const legacyList = await request<{ desktop: Update }>("/api/config/releases");
    assertPatch(legacyList.desktop, false);
    assert.equal((await queryUpdateHistoryPage({ platform: "desktop", offset: 0, limit: 15 }))
      .items.find((item) => item.id === published.id)?.minSupportedVersion, "3.9.0");

    await request<Publication>(publishPath, {
      body: { ...windowsRelease, latestVersion: "3.9.2", minSupportedVersion: "3.9.2" },
    });
    const { activateDesktopUpdateVersion } = await import("../db/configStore.js");
    await assert.rejects(
      activateDesktopUpdateVersion("3.9.1", "win32", "x64", [], { forceUpdate: false }),
      /最低可用版本不能高于发布版本/,
    );
    const detail = "/api/config/releases/detail?platform=pc";
    for (const [version, force] of [["3.8.0", true], ["3.9.0", false]] as const) {
      const historyUpdate = await request<Omit<Update, "latestVersion"> & { version: string }>(
        detail + "&version=3.9.1&currentVersion=" + version,
      );
      assertPatch({ ...historyUpdate, latestVersion: historyUpdate.version }, force);
    }
    const latest = await request<{ version: string; forceUpdate: boolean }>(detail + "&version=latest&currentVersion=3.9.0");
    assert.deepEqual([latest.version, latest.forceUpdate], ["3.9.2", true]);
    const final = (await readAppConfig()).releases;
    assert.deepEqual([final.android, final.ios, final.mac], [after.android, after.ios, after.mac]);
  });
});
