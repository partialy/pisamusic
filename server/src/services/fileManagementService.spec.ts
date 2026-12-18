import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test, { after, before } from "node:test";
import type { DbClient } from "../db/core/types";

const dataDir = path.resolve(__dirname, "../../data");
let dbPath: string;
let db: DbClient;

before(async () => {
  fs.mkdirSync(dataDir, { recursive: true });
  dbPath = path.join(fs.mkdtempSync(path.join(dataDir, "file-management-test-")), "fixture.db");
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = dbPath;
  const { initializeDatabase } = await import("../db/appDb.js");
  db = await initializeDatabase();
});

after(async () => {
  await db?.close();
  if (!dbPath) return;
  for (const suffix of ["", "-wal", "-shm"]) fs.rmSync(dbPath + suffix, { force: true });
  fs.rmdirSync(path.dirname(dbPath));
});

function makeUpdate(version: string, downloadUrl = "") {
  return {
    latestVersion: version,
    updateTime: "2026-06-15 12:00:00",
    forceUpdate: false,
    downloadUrl,
    officialUrl: "https://pisamusic.partialy.cn",
    updateContent: `${version} test`,
  };
}

test("完整删除版本记录及关联文件", async () => {
  const store = await import("../db/configStore.js");
  const service = await import("./fileManagementService.js");

  const androidOldFile = (await store.createReleaseUploadRecord({
    id: "android-old-installer",
    platform: "android",
    version: "v1.0.0",
    provider: "qiniu",
    bucket: "release",
    objectKey: "android/v1.apk",
    hash: "android-v1",
    fileName: "pisa-v1.apk",
    mimeType: "application/vnd.android.package-archive",
    fileSize: 100,
  }));
  (await store.publishUpdate(makeUpdate("v1.0.0"), "android-v1", "android", androidOldFile.id));
  (await store.publishUpdate(makeUpdate("v2.0.0", "https://example.com/v2.apk"), "android-v2", "android"));

  const androidPreview = (await service.previewManagedUpdateHistoryDeletion("android-v1"));
  assert.equal(androidPreview.history.id, "android-v1");
  assert.deepEqual(androidPreview.files.map((file) => file.id), [androidOldFile.id]);

  const androidDeletedObjects: string[] = [];
  const androidResult = await service.deleteManagedUpdateHistory("android-v1", async (_bucket, key) => {
    androidDeletedObjects.push(key);
  });
  assert.deepEqual(androidDeletedObjects, ["android/v1.apk"]);
  assert.equal(androidResult.deletedFiles.length, 1);
  assert.equal((await store.readFileRecordById(androidOldFile.id))?.status, "deleted");
  assert.equal((await store.readUpdateHistory()).some((item) => item.id === "android-v1"), false);

  const desktopInstaller = (await store.createDesktopUpdateUploadRecord({
    id: "desktop-v1-installer",
    version: "v1.0.0",
    platform: "win32",
    arch: "x64",
    fileType: "installer",
    provider: "qiniu",
    bucket: "release",
    objectKey: "desktop/v1.exe",
    hash: "desktop-v1-exe",
    fileName: "PisaMusic-v1.exe",
    mimeType: "application/octet-stream",
    fileSize: 200,
  }));
  const desktopLatest = (await store.createDesktopUpdateUploadRecord({
    id: "desktop-v1-yml",
    version: "v1.0.0",
    platform: "win32",
    arch: "x64",
    fileType: "latest-yml",
    provider: "qiniu",
    bucket: "release",
    objectKey: "desktop/latest.yml",
    hash: "desktop-v1-yml",
    fileName: "latest.yml",
    mimeType: "text/yaml",
    fileSize: 20,
  }));
  const desktopBlockmap = (await store.createDesktopUpdateUploadRecord({
    id: "desktop-v1-blockmap",
    version: "v1.0.0",
    platform: "win32",
    arch: "x64",
    fileType: "blockmap",
    provider: "qiniu",
    bucket: "release",
    objectKey: "desktop/v1.exe.blockmap",
    hash: "desktop-v1-blockmap",
    fileName: "PisaMusic-v1.exe.blockmap",
    mimeType: "application/octet-stream",
    fileSize: 30,
  }));
  (await store.publishUpdate(makeUpdate("v1.0.0"), "desktop-v1", "desktop", desktopInstaller.id));
  (await store.publishUpdate(makeUpdate("v2.0.0"), "desktop-v2", "desktop"));

  const desktopPreview = (await service.previewManagedUpdateHistoryDeletion("desktop-v1"));
  assert.equal(desktopPreview.history.id, "desktop-v1");
  assert.deepEqual(
    new Set(desktopPreview.files.map((file) => file.id)),
    new Set([desktopInstaller.id, desktopLatest.id, desktopBlockmap.id]),
  );

  let deleteAttempts = 0;
  await assert.rejects(
    (service.deleteManagedUpdateHistory("desktop-v1", async () => {
      deleteAttempts += 1;
      if (deleteAttempts === 2) throw new Error("七牛模拟失败");
    })),
    /七牛模拟失败/,
  );
  assert.equal((await store.readUpdateHistory()).some((item) => item.id === "desktop-v1"), true);
  for (const file of [desktopInstaller, desktopLatest, desktopBlockmap]) {
    assert.equal((await store.readFileRecordById(file.id))?.status, "uploaded");
  }

  const desktopDeletedObjects: string[] = [];
  const desktopResult = await service.deleteManagedUpdateHistory("desktop-v1", async (_bucket, key) => {
    desktopDeletedObjects.push(key);
  });
  assert.deepEqual(
    new Set(desktopDeletedObjects),
    new Set(["desktop/v1.exe", "desktop/latest.yml", "desktop/v1.exe.blockmap"]),
  );
  assert.equal(desktopResult.deletedFiles.length, 3);
  assert.equal((await store.readUpdateHistory()).some((item) => item.id === "desktop-v1"), false);
  for (const file of [desktopInstaller, desktopLatest, desktopBlockmap]) {
    assert.equal((await store.readFileRecordById(file.id))?.status, "deleted");
  }

  (await store.publishUpdate(makeUpdate("v3.0.0", "https://example.com/v3.apk"), "android-v3", "android"));
  (await store.publishUpdate(makeUpdate("v4.0.0", "https://example.com/v4.apk"), "android-v4", "android"));
  const noFileResult = await service.deleteManagedUpdateHistory("android-v3", async () => {
    throw new Error("无关联文件时不应调用七牛删除");
  });
  assert.equal(noFileResult.deletedFiles.length, 0);
  assert.equal((await store.readUpdateHistory()).some((item) => item.id === "android-v3"), false);

  const deletedBeforeHistory = (await store.createReleaseUploadRecord({
    id: "android-v5-installer",
    platform: "android",
    version: "v5.0.0",
    provider: "qiniu",
    bucket: "release",
    objectKey: "android/v5.apk",
    hash: "android-v5",
    fileName: "pisa-v5.apk",
    mimeType: "application/vnd.android.package-archive",
    fileSize: 100,
  }));
  (await store.publishUpdate(makeUpdate("v5.0.0"), "android-v5", "android", deletedBeforeHistory.id));
  (await store.deleteFileRecordAndCleanupReferences(deletedBeforeHistory.id));
  (await store.publishUpdate(makeUpdate("v6.0.0", "https://example.com/v6.apk"), "android-v6", "android"));
  const alreadyDeletedFilePreview = (await service.previewManagedUpdateHistoryDeletion("android-v5"));
  assert.equal(alreadyDeletedFilePreview.files.length, 0);
  const alreadyDeletedFileResult = await service.deleteManagedUpdateHistory("android-v5", async () => {
    throw new Error("已删除文件不应再次调用七牛删除");
  });
  assert.equal(alreadyDeletedFileResult.deletedFiles.length, 0);
  assert.equal((await store.readUpdateHistory()).some((item) => item.id === "android-v5"), false);

  (await assert.rejects(
    async () => (await service.previewManagedUpdateHistoryDeletion("android-v6")),
    /当前最新版本不可删除/,
  ));
  await assert.rejects(
    (service.deleteManagedUpdateHistory("android-v6", async () => undefined)),
    /当前最新版本不可删除/,
  );
  await assert.rejects(
    (service.deleteManagedUpdateHistory("desktop-v2", async () => undefined)),
    /当前最新版本不可删除/,
  );
});

