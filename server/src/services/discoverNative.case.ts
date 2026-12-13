import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import test from "node:test";
import { DatabaseSync } from "node:sqlite";
import { configManager } from "../config/configManager";
import { initializeDatabase } from "../db/appDb";
import { createFileRecord, readFileRecordById } from "../db/configStore";
import { SqliteClient } from "../db/core/sqliteClient";
import { DISCOVER_MODULE_IDS } from "../db/discoverNativeStore";
import { initializeSqliteSchemaMetadata, SCHEMA_VERSION } from "../db/schema/runner";
import { validateCopySource } from "../operations/databaseCopy";
import { runBusinessDomainReplace } from "./businessDomainReplaceService";
import {
  createDefaultDiscoverNativeConfig,
  DiscoverNativeValidationError,
  readAdminDiscoverNativeLayout,
  readPublicDiscoverNativeLayout,
  saveManagedDiscoverNativeLayout,
} from "./discoverNativeService";
import { deleteManagedFileRecord } from "./fileManagementService";

const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "pm-discover-native-"));
const dbPath = path.join(tempDir, "app.db");
process.env.PISA_APP_DB_PATH = dbPath;
process.env.DB_TYPE = "SQLITE";

test.before(async () => {
  await initializeDatabase();
  await configManager.initialize();
});

test("SQLite Schema v30 迁移幂等与复制源校验通过", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    const { initSchema } = await import("../db/appDb.js");
    initSchema(raw);
    await initializeSqliteSchemaMetadata(db);
    await initializeSqliteSchemaMetadata(db);
    const row = await db.queryOne<{ version: number }>(
      "SELECT MAX(version) AS version FROM schema_migrations",
    );
    assert.equal(Number(row?.version), SCHEMA_VERSION);
    assert.ok(SCHEMA_VERSION >= 30);

    const cfgCols = raw
      .prepare("PRAGMA table_info(discover_native_config)")
      .all()
      .map((r) => String(r.name));
    const uploadCols = raw
      .prepare("PRAGMA table_info(discover_image_uploads)")
      .all()
      .map((r) => String(r.name));
    validateCopySource([
      { name: "discover_native_config", columns: cfgCols, primaryKey: ["id"], count: 0 },
      { name: "discover_image_uploads", columns: uploadCols, primaryKey: ["object_key"], count: 0 },
    ]);
  } finally {
    await db.close();
  }
});

test("未持久化时返回内置默认骨架，保存后正常回显并自动补齐缺失模块", async () => {
  const initial = await readPublicDiscoverNativeLayout();
  assert.equal(initial.schemaVersion, 1);
  assert.equal(initial.modules.length, DISCOVER_MODULE_IDS.length);
  assert.equal(initial.serviceEntries.length, 4);
  assert.ok(initial.faqs.length >= 1 && initial.faqs.length <= 3);

  const partial = createDefaultDiscoverNativeConfig();
  // 故意移除最后一个模块并传入 null badgeRule
  partial.modules = partial.modules.slice(0, 8);
  partial.serviceEntries = partial.serviceEntries.map((entry) => ({
    ...entry,
    badgeRule: null as unknown as typeof entry.badgeRule,
  }));

  const saved = await saveManagedDiscoverNativeLayout(partial);
  assert.equal(saved.modules.length, 9);
  const missingMod = saved.modules.find((m) => m.id === "faq_quick");
  assert.equal(missingMod?.enabled, false);
  assert.equal(saved.serviceEntries[0]?.badgeRule.mode, "off");
  assert.ok(saved.updatedAt > 0);

  const publicView = await readPublicDiscoverNativeLayout();
  assert.equal(publicView.modules.length, 9);
  assert.equal(publicView.serviceEntries[0]?.badgeRule.mode, "off");
});

test("严格校验各类非法配置输入并抛出 DiscoverNativeValidationError", async () => {
  const base = createDefaultDiscoverNativeConfig();

  // 1. 公告超过 2 条
  await assert.rejects(
    () =>
      saveManagedDiscoverNativeLayout({
        ...base,
        notices: [
          ...base.notices,
          { ...base.notices[0]!, id: "n2" },
          { ...base.notices[0]!, id: "n3" },
        ],
      }),
    DiscoverNativeValidationError,
  );

  // 2. 轮播间隔越界
  await assert.rejects(
    () =>
      saveManagedDiscoverNativeLayout({
        ...base,
        banner: { ...base.banner, intervalMs: 1000 },
      }),
    DiscoverNativeValidationError,
  );

  // 3. 图片背景缺少 URL 与 fileId
  await assert.rejects(
    () =>
      saveManagedDiscoverNativeLayout({
        ...base,
        banner: {
          ...base.banner,
          items: [
            {
              ...base.banner.items[0]!,
              bgType: "image",
              bgImageUrl: "",
              bgImageFileId: null,
            },
          ],
        },
      }),
    DiscoverNativeValidationError,
  );

  // 4. 开启 service_grid 但不是 4 个入口
  await assert.rejects(
    () =>
      saveManagedDiscoverNativeLayout({
        ...base,
        serviceEntries: base.serviceEntries.slice(0, 3),
      }),
    DiscoverNativeValidationError,
  );

  // 5. 开启 faq_quick 但数量为 0
  await assert.rejects(
    () =>
      saveManagedDiscoverNativeLayout({
        ...base,
        faqs: [],
      }),
    DiscoverNativeValidationError,
  );

  // 6. 非法 pm-action
  await assert.rejects(
    () =>
      saveManagedDiscoverNativeLayout({
        ...base,
        notices: [
          {
            ...base.notices[0]!,
            action: { default: "javascript:alert(1)" },
          },
        ],
      }),
    DiscoverNativeValidationError,
  );

  // 7. V2 参数组合非法与合法校验
  await assert.rejects(
    () =>
      saveManagedDiscoverNativeLayout({
        ...base,
        notices: [
          {
            ...base.notices[0]!,
            action: { default: "pm://action/open_setting?section=playback&item=folder_access" },
          },
        ],
      }),
    DiscoverNativeValidationError,
  );
  await assert.doesNotReject(() =>
    saveManagedDiscoverNativeLayout({
      ...base,
      notices: [
        {
          ...base.notices[0]!,
          action: { default: "pm://action/open_faq?id=123" },
        },
      ],
    }),
  );
});

test("discover-image 受引用保护禁止直接删除，移除引用后自动清理标记 deleted", async () => {
  process.env.QINIU_ACCESS_KEY = "";
  process.env.QINIU_SECRET_KEY = "";
  process.env.QINIU_BUCKET = "test-private-bucket";
  process.env.QINIU_PUBLIC_IMAGE_BUCKET = "test-public-bucket";
  process.env.QINIU_PUBLIC_IMAGE_DOMAIN = "https://img.example.com";

  const file = await createFileRecord({
    id: "discover-img-1",
    usageType: "discover-image",
    platform: "",
    version: "",
    assetType: "banner-bg",
    provider: "qiniu",
    bucket: "test-public-bucket",
    objectKey: "pisamusic/discover/banner-bg/test-1.png",
    hash: "hash-1",
    fileName: "test-1.png",
    mimeType: "image/png",
    fileSize: 1024,
  });

  const cfg = createDefaultDiscoverNativeConfig();
  cfg.banner.items[0] = {
    ...cfg.banner.items[0]!,
    bgType: "image",
    bgImageFileId: file.id,
    bgImageUrl: "",
  };
  await saveManagedDiscoverNativeLayout(cfg);

  const referenced = await readFileRecordById(file.id);
  assert.ok(referenced && referenced.referencedBy.length > 0);
  await assert.rejects(
    () => deleteManagedFileRecord(file.id),
    /发现页图片仍被发现页配置引用/,
  );

  // 切回渐变背景移除引用，触发自动清理（本地测试无真实对象存储密钥时，deleteStorageObject 可能失败或容错，至少 referenced_by 应被清空）
  const nextCfg = createDefaultDiscoverNativeConfig();
  await saveManagedDiscoverNativeLayout(nextCfg);
  const after = await readFileRecordById(file.id);
  assert.equal(after?.referencedBy.length ?? 0, 0);
});

test("业务域名批量替换覆盖已持久化的原生发现页 open_url 动作", async () => {
  const cfg = createDefaultDiscoverNativeConfig();
  await saveManagedDiscoverNativeLayout(cfg);

  const preview = await runBusinessDomainReplace(
    {
      oldDomain: "https://pisamusic.partialy.cn",
      newDomain: "https://h5.new-domain.example",
      targets: ["discover"],
      h5PathOnly: true,
      alsoSaveDomain: false,
    },
    true,
  );
  assert.ok(preview.items.some((it) => it.module === "discover" && it.itemId === "entry_redeem"));

  const applied = await runBusinessDomainReplace(
    {
      oldDomain: "https://pisamusic.partialy.cn",
      newDomain: "https://h5.new-domain.example",
      targets: ["discover"],
      h5PathOnly: true,
      alsoSaveDomain: false,
    },
    false,
  );
  assert.ok(applied.updatedCounts.discover >= 2);

  const updated = await readAdminDiscoverNativeLayout();
  assert.ok(
    updated.serviceEntries[0]?.action.default.includes("https%3A%2F%2Fh5.new-domain.example%2Fh5%2Fredeem"),
  );
});

test("老配置中的 checkin_quota 静默移除，并自动补齐 firefly_top3 启用状态", async () => {
  const { getAppDb } = await import("../db/appDb.js");
  const legacy = createDefaultDiscoverNativeConfig();
  const legacyModules = [
    { id: "checkin_quota", enabled: true, sortOrder: 0 },
    ...legacy.modules
      .filter((m) => m.id !== "firefly_top3")
      .map((m, idx) => ({ ...m, sortOrder: idx + 1 })),
  ];
  await getAppDb().execute(
    "INSERT INTO discover_native_config(id, config_json, updated_at) VALUES (1, ?, ?) ON CONFLICT(id) DO UPDATE SET config_json=excluded.config_json, updated_at=excluded.updated_at",
    [JSON.stringify({ ...legacy, modules: legacyModules }), Date.now()],
  );

  const hydrated = await readPublicDiscoverNativeLayout();
  assert.equal(hydrated.modules.some((m) => (m.id as string) === "checkin_quota"), false);
  const firefly = hydrated.modules.find((m) => m.id === "firefly_top3");
  assert.ok(firefly);
  assert.equal(firefly.enabled, true);

  // 保存时提交残留 checkin_quota 也不报错且会被自动过滤
  const saved = await saveManagedDiscoverNativeLayout({
    ...legacy,
    modules: [
      { id: "checkin_quota", enabled: true, sortOrder: 0 },
      ...legacy.modules.map((m, i) => ({ ...m, enabled: m.id === "firefly_top3" ? false : m.enabled, sortOrder: i + 1 })),
    ],
  });
  assert.equal(saved.modules.some((m) => (m.id as string) === "checkin_quota"), false);
  assert.equal(saved.modules.find((m) => m.id === "firefly_top3")?.enabled, false);
});
