import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import express from "express";
import jwt from "jsonwebtoken";

test("IM HTTP：鉴权隔离、no-store、防伪造字段、双端收发审计与禁言闭环", async () => {
  const dir = mkdtempSync(path.resolve("im-http-test-"));
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = path.join(dir, "fixture.db");

  const { initializeDatabase } = await import("../db/appDb.js");
  const { readInstallation } = await import("../db/installationStore.js");
  const { getUserJwtSecret } = await import("../middleware/requireUserJwt.js");
  const { getAdminJwtSecret, requireAdminJwt } = await import("../middleware/requireAdminJwt.js");
  const { encryptionMiddleware, setPlaintextPaths } = await import("../middleware/encryption.js");
  const { randomFullKey } = await import("../crypto/aesGcm.js");
  const {
    buildV2RequestAad,
    buildV2ResponseAad,
    computeV2Signature,
    DEFAULT_DEV_ANDROID_PEPPER_HEX,
    DEFAULT_LOCAL_DEBUG_CERT_SHA256,
    decryptV2,
    deriveAndroidMasterKey,
    EMPTY_SHA256_HEX,
    encryptV2,
    extractRawPathAndQuery,
    sha256Hex,
  } = await import("../crypto/encryptionV2.js");
  const masterKey = deriveAndroidMasterKey(
    DEFAULT_DEV_ANDROID_PEPPER_HEX,
    DEFAULT_LOCAL_DEBUG_CERT_SHA256,
    "cn.partialy.pm.debug",
  );
  const { imRouter } = await import("./im.js");
  const { adminImRouter } = await import("./adminIm.js");

  const db = await initializeDatabase();
  const app = express();
  app.use(express.json());
  setPlaintextPaths([]);
  app.use(encryptionMiddleware());
  app.use("/api/im", imRouter);
  app.use("/api/admin/im", requireAdminJwt, adminImRouter);

  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  const address = server.address();
  assert.ok(address && typeof address !== "string");
  const origin = `http://127.0.0.1:${address.port}`;

  async function req(
    url: string,
    options: { auth?: string; method?: string; body?: unknown; expected?: number } = {},
  ) {
    const method = (options.method ?? "GET").toUpperCase();
    const encryptionKey = randomFullKey();
    const ts = String(Date.now());
    const nonce = randomUUID().replace(/-/g, "");
    const { encodedPath, sortedEncodedQuery } = extractRawPathAndQuery(url);
    const encData =
      options.body === undefined
        ? ""
        : encryptV2(
            masterKey,
            encryptionKey,
            JSON.stringify({ ts: Number(ts), nonce, p: options.body }),
            buildV2RequestAad({ method, encodedPath, ts, nonce, platform: "android" }),
          );
    const sign = computeV2Signature(masterKey, {
      method,
      encodedPath,
      sortedEncodedQuery,
      bodyHashHex: encData ? sha256Hex(encData) : EMPTY_SHA256_HEX,
      ts,
      nonce,
      platform: "android",
      fullKeyHex: encryptionKey,
    });
    const headers: Record<string, string> = {
      "x-pm-random": encryptionKey,
      "x-pm-enc-ver": "2",
      "x-pm-enc-platform": "android",
      "x-pm-ts": ts,
      "x-pm-nonce": nonce,
      "x-pm-sign": sign,
    };
    if (options.auth) headers.Authorization = `Bearer ${options.auth}`;
    if (options.body !== undefined) headers["content-type"] = "application/json";

    const response = await fetch(origin + url, {
      method,
      headers,
      body: options.body === undefined ? undefined : JSON.stringify({ isEnc: true, encData }),
    });
    const envelope = (await response.json()) as { encData: string; isEnc: boolean };
    assert.equal(envelope.isEnc, true);
    const respKey = response.headers.get("x-pm-random")!;
    const decoded = JSON.parse(
      decryptV2(masterKey, respKey, envelope.encData, buildV2ResponseAad(respKey, "android")),
    );
    assert.equal(response.status, options.expected ?? 200, `${url} ${JSON.stringify(decoded)}`);
    return { response, body: decoded };
  }

  try {
    await db.execute("UPDATE app_installation SET initialized_at=?,transfer_status='ready' WHERE id=1", [Date.now()]);
    const installation = await readInstallation();
    assert.ok(installation);
    await db.execute("INSERT INTO admin_users(username,password_hash,updated_at) VALUES(?,?,?)", ["im-admin", "fixture", 1]);
    const adminToken = jwt.sign(
      { sub: "im-admin", installationId: installation.installation_id },
      getAdminJwtSecret(),
    );

    async function makeUser(id: string, nickname: string) {
      await db.execute(
        "INSERT INTO users(id,email,username,display_name,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
        [id, `${id}@example.test`, id, nickname, "fixture", "", "default", 1, 1],
      );
      return jwt.sign({ sub: id, installationId: installation!.installation_id }, getUserJwtSecret());
    }

    const authorToken = await makeUser("im-author", "作者本人");
    const userToken = await makeUser("im-user", "普通用户");

    // 1. 游客无 token 拒绝、用户 token 不可调 Admin、Admin token 不可调用户路由
    await req("/api/im/config", { expected: 401 });
    await req("/api/admin/im/config", { auth: userToken, expected: 401 });
    await req("/api/im/config", { auth: adminToken, expected: 401 });

    // 2. Admin 配置开启 IM，校验 no-store
    const cfgRes = await req("/api/admin/im/config", {
      auth: adminToken,
      method: "PUT",
      body: {
        expectedRevision: 1,
        enabled: true,
        authorUserId: "im-author",
        officialNicknameOverride: "官方作者",
      },
    });
    assert.equal(cfgRes.response.headers.get("cache-control"), "no-store");
    assert.equal(cfgRes.body.data.enabled, true);

    // 3. 拦截伪造 direct_friend 与受保护字段
    await req("/api/im/conversations", {
      auth: userToken,
      method: "POST",
      body: { type: "direct_friend", recipientUserId: "im-author" },
      expected: 403,
    });
    await req("/api/im/conversations/author", {
      auth: userToken,
      method: "POST",
      body: { isPinned: true },
      expected: 403,
    });

    // 4. 普通用户创建会话、发消息，防伪造 senderUserId
    const convRes = await req("/api/im/conversations/author", {
      auth: userToken,
      method: "POST",
      body: {},
    });
    const convId = convRes.body.data.conversation.id as string;
    assert.ok(convId);

    await req(`/api/im/conversations/${convId}/messages`, {
      auth: userToken,
      method: "POST",
      body: { clientMessageId: "forged-1", content: "hi", senderUserId: "im-author" },
      expected: 403,
    });

    const sentRes = await req(`/api/im/conversations/${convId}/messages`, {
      auth: userToken,
      method: "POST",
      body: { clientMessageId: "http-u-1", content: "你好作者" },
    });
    assert.equal(sentRes.body.data.message.seq, 1);

    // 5. Admin 收件箱查看与回复（禁止指定 senderUserId），普通用户侧不泄露 adminOperatorUsername
    await req(`/api/admin/im/conversations/${convId}/messages`, {
      auth: adminToken,
      method: "POST",
      body: { clientMessageId: "adm-forged", content: "hi", senderUserId: "im-user" },
      expected: 403,
    });

    const adminReply = await req(`/api/admin/im/conversations/${convId}/messages`, {
      auth: adminToken,
      method: "POST",
      body: { clientMessageId: "http-adm-1", content: "收到，马上处理" },
    });
    assert.equal(adminReply.body.data.message.senderUserId, "im-author");
    assert.equal(adminReply.body.data.message.senderOrigin, "admin");
    assert.equal(adminReply.body.data.message.adminOperatorUsername, "im-admin");

    const userMsgs = await req(`/api/im/conversations/${convId}/messages`, { auth: userToken });
    assert.equal(userMsgs.response.headers.get("cache-control"), "no-store");
    assert.equal(userMsgs.body.data.list[0].adminOperatorUsername, undefined);

    // 作者本人端也可拉取同一份消息并标已读
    const authorRead = await req(`/api/im/conversations/${convId}/read`, {
      auth: authorToken,
      method: "POST",
      body: { throughSeq: 2 },
    });
    assert.equal(authorRead.body.data.readSeq, 2);
    assert.equal(authorRead.body.data.unreadCount, 0);

    // 6. Admin 禁言用户后用户发送被 403 拒绝，解除后恢复
    await req("/api/admin/im/mutes/im-user", {
      auth: adminToken,
      method: "PUT",
      body: { mutedUntil: null, reason: "测试HTTP禁言" },
    });
    await req(`/api/im/conversations/${convId}/messages`, {
      auth: userToken,
      method: "POST",
      body: { clientMessageId: "http-u-2", content: "禁言中尝试发送" },
      expected: 403,
    });
    await req("/api/admin/im/mutes/im-user", { auth: adminToken, method: "DELETE" });
    const afterUnmute = await req(`/api/im/conversations/${convId}/messages`, {
      auth: userToken,
      method: "POST",
      body: { clientMessageId: "http-u-3", content: "解禁后发送成功" },
    });
    assert.equal(afterUnmute.body.data.message.seq, 3);

    // 7. 作者与 Admin 查看用户详情；普通用户调用应返回 403；占位邮箱 @phone.invalid 应归一化为空串
    await db.execute("UPDATE users SET phone = ? WHERE id = ?", ["13800138000", "im-user"]);
    await req("/api/im/users/im-user/detail", { auth: userToken, expected: 403 });
    const authorDetail = await req("/api/im/users/im-user/detail", { auth: authorToken });
    assert.equal(authorDetail.body.data.userId, "im-user");
    assert.equal(authorDetail.body.data.phone, "13800138000");
    assert.ok(authorDetail.body.data.username);
    assert.ok(authorDetail.body.data.email);

    await db.execute("UPDATE users SET email = ? WHERE id = ?", ["13800138000@phone.invalid", "im-user"]);
    const adminDetail = await req("/api/admin/im/users/im-user/detail", { auth: adminToken });
    assert.equal(adminDetail.body.data.userId, "im-user");
    assert.equal(adminDetail.body.data.phone, "13800138000");
    assert.equal(adminDetail.body.data.email, "");

    await req("/api/im/users/not-exists-uid/detail", { auth: authorToken, expected: 404 });
  } finally {
    server.close();
    await db.close();
    rmSync(dir, { recursive: true, force: true });
  }
});
