
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtempSync, rmSync, rmdirSync } from "node:fs";
import path from "node:path";
import test from "node:test";
import express from "express";
import jwt from "jsonwebtoken";

test("FAQ V2 HTTP：加密、游客阅读、私有答复、公开、幂等、审核、撤下及只读权限", async () => {
  const dir = mkdtempSync(path.resolve("qa-v2-http-"));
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
  const { clientQaRouter } = await import("./clientQa.js");
  const { adminFaqRouter } = await import("./adminFaq.js");
  const { businessApiRouter } = await import("./businessApi.js");
  const { buildAction } = await import("../shared/pmAction/protocol.js");
  const db = await initializeDatabase();

  const app = express();
  app.use(express.json());
  setPlaintextPaths([]);
  app.use(encryptionMiddleware());
  app.use("/api/client/qa", clientQaRouter);
  app.use("/api/admin/faqs", requireAdminJwt, adminFaqRouter);
  app.use("/api/v1/biss", businessApiRouter);
  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  const address = server.address();
  assert.ok(address && typeof address !== "string");
  const origin = "http://127.0.0.1:" + address.port;
  const qa = "/api/client/qa";
  const admin = "/api/admin/faqs";

  async function request(url: string, options: { auth?: string; method?: string; body?: unknown; expected?: number } = {}) {
    const method = (options.method ?? "GET").toUpperCase();
    const encryptionKey = randomFullKey();
    const ts = String(Date.now());
    const nonce = randomUUID().replace(/-/g, "");
    const { encodedPath, sortedEncodedQuery } = extractRawPathAndQuery(url);
    const encData = options.body === undefined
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
    if (options.auth) headers.Authorization = "Bearer " + options.auth;
    if (options.body !== undefined) headers["content-type"] = "application/json";
    const response = await fetch(origin + url, {
      method, headers,
      body: options.body === undefined ? undefined : JSON.stringify({ isEnc: true, encData }),
    });
    const envelope = await response.json() as { encData: string; isEnc: boolean };
    assert.equal(envelope.isEnc, true);
    const respKey = response.headers.get("x-pm-random")!;
    const decoded = JSON.parse(decryptV2(masterKey, respKey, envelope.encData, buildV2ResponseAad(respKey, "android")));
    assert.equal(response.status, options.expected ?? 200, url + " " + JSON.stringify(decoded));
    return decoded.data;
  }

  try {
    await db.execute("UPDATE app_installation SET initialized_at=?,transfer_status='ready' WHERE id=1", [Date.now()]);
    const installation = await readInstallation();
    assert.ok(installation);
    await db.execute("INSERT INTO admin_users(username,password_hash,updated_at) VALUES(?,?,?)", ["qa-admin", "fixture", 1]);
    const adminToken = jwt.sign({ sub: "qa-admin", installationId: installation.installation_id }, getAdminJwtSecret());
    async function userToken(id: string, nickname: string) {
      await db.execute("INSERT INTO users(id,email,username,display_name,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
        [id, id + "@example.test", id, nickname, "fixture", "", "default", 1, 1]);
      return jwt.sign({ sub: id, installationId: installation!.installation_id }, getUserJwtSecret());
    }
    const user = await userToken("qa-owner", "提问人");
    const peer = await userToken("qa-peer", "另一位用户");
    const asAdmin = (url: string, method = "GET", body?: unknown, expected?: number) =>
      request(admin + url, { auth: adminToken, method, body, expected });
    const action = { default: buildAction("open_page", { page: "redemption" }) };
    const faqBody = {
      id: randomUUID(), title: "官方问题 100%_", status: "published", permission: "commentable", sortOrder: 0,
      content: {
        schemaVersion: 1,
        blocks: [
          {
            type: "paragraph",
            inlines: [
              { type: "link", text: "点击这里兑换", tone: "brand", bold: true, target: { kind: "action", binding: action } },
            ],
          },
        ],
      },
    };
    const official = await asAdmin("", "POST", faqBody);
    assert.equal((await fetch(origin + qa + "/list")).status, 401);
    assert.equal((await request(qa + "/list?keyword=100%25_")).list[0].id, official.id);
    assert.deepEqual(Object.keys((await request(qa + "/list")).list[0]).sort(),
      ["id", "title", "isOfficial", "askerName", "commentCount", "permission", "sortOrder", "askedAt", "answeredAt", "updatedAt"].sort());
    assert.deepEqual((await request(qa + "/items/" + official.id)).content.blocks[0].inlines[0].target.binding, action);
    assert.deepEqual((await request(qa + "/items/" + official.id + "/comments")).list, []);
    await request(qa + "/my-questions", { expected: 401 });
    await request(qa + "/my-questions/" + randomUUID(), { expected: 401 });
    const questionInput = { requestId: "question-1", title: "敏感原始标题", description: "敏感原始描述" };
    await request(qa + "/questions", { method: "POST", body: questionInput, expected: 401 });
    await request(qa + "/items/" + official.id + "/comments", { method: "POST", body: { requestId: "c1", content: "游客" }, expected: 401 });
    await request(admin + "/questions", { auth: user, expected: 401 });
    const submitted = await Promise.all([1, 2].map(() => request(qa + "/questions", { auth: user, method: "POST", body: questionInput })));
    const question = submitted[0];
    assert.equal(question.id, submitted[1].id);
    assert.equal((await request(qa + "/my-questions", { auth: user })).total, 1);
    assert.equal((await request(qa + "/my-questions", { auth: peer })).total, 0);
    await request(qa + "/my-questions/" + question.id, { auth: peer, expected: 404 });

    const reply = await asAdmin("/questions/" + question.id + "/reply", "POST", {
      privateReply: "仅提问人可读", expectedUpdatedAt: question.updatedAt,
    });
    assert.equal(reply.status, "replied");
    assert.equal(reply.publicFaq, null);
    assert.equal((await request(qa + "/my-questions/" + question.id, { auth: user })).privateReply, "仅提问人可读");
    await request(qa + "/items/" + question.id, { expected: 404 });

    const publicDraft = { ...faqBody, title: "审核后的公开问题", sortOrder: 1 };
    const saved = await asAdmin("/questions/" + question.id + "/publish", "POST", {
      publicFaq: publicDraft, expectedUpdatedAt: reply.updatedAt,
    });
    const publicId = saved.publicFaqId;
    assert.equal(saved.status, "published");
    const visible = await request(qa + "/items/" + publicId);
    assert.equal(visible.title, publicDraft.title);
    assert.equal(visible.isOfficial, false);
    assert.equal(visible.askerName, "提问人");
    assert.doesNotMatch(JSON.stringify(visible), /敏感原始|仅提问人可读|qa-owner/);
    const legacy = await request("/api/v1/biss/faq/list");
    assert.deepEqual(legacy.list.map((item: { id: string }) => item.id), [official.id]);
    await request("/api/v1/biss/faq/detail?id=" + publicId, { expected: 404 });

    const path = qa + "/items/" + publicId + "/comments";
    const post = (requestId: string, content: string, extra = {}, auth = user) =>
      request(path, { method: "POST", auth, body: { requestId, content, authorNickname: "伪造昵称", ...extra } });
    const roots = await Promise.all([1, 2].map(() => post("c1", "主评论原文")));
    const root = roots[0];
    assert.equal(roots[1].id, root.id);
    assert.equal(root.authorNickname, "提问人");
    const child = await post("c2", "楼内回复1", { replyToCommentId: root.id }, peer);
    const nested = await post("c3", "楼内回复2", { replyToCommentId: child.id });
    await post("c4", "楼内回复3", { rootCommentId: root.id }, peer);
    assert.equal(nested.rootCommentId, root.id);
    assert.equal(nested.replyToCommentId, child.id);
    assert.equal(nested.replyToNickname, "另一位用户");
    const publicComments = await request(path);
    assert.equal(publicComments.total, 1);
    assert.equal(publicComments.list[0].replies.length, 2);
    assert.equal(publicComments.list[0].replyCount, 3);
    assert.equal(publicComments.list[0].hasMoreReplies, true);
    const replies = qa + "/comments/" + root.id + "/replies";
    assert.equal((await request(replies + "?offset=2&limit=2")).list.length, 1);
    assert.equal((await request(qa + "/items/" + publicId)).commentCount, 4);

    await asAdmin("/comments/" + child.id + "/status", "PATCH", { status: "hidden" });
    const moderated = await request(replies);
    assert.equal(moderated.list.find((item: { id: string }) => item.id === child.id).content, "该评论已隐藏");
    assert.equal(moderated.list.find((item: { id: string }) => item.id === child.id).hidden, true);
    assert.equal((await request(qa + "/items/" + publicId)).commentCount, 3);
    const review = await asAdmin("/" + publicId + "/comments?rootCommentId=" + root.id);
    assert.equal(review.list.find((item: { id: string }) => item.id === child.id).content, "楼内回复1");
    await asAdmin("/comments/" + child.id + "/status", "PATCH", { status: "visible" });
    assert.equal((await request(qa + "/items/" + publicId)).commentCount, 4);

    const version = saved.publicFaq.updatedAt;
    const editing = { publicFaq: { ...publicDraft, expectedUpdatedAt: version, permission: "readonly" }, expectedUpdatedAt: saved.updatedAt };
    const edited = await asAdmin("/questions/" + question.id + "/publish", "POST", { ...editing, privateReply: "不会覆盖原答复" });
    await asAdmin("/questions/" + question.id + "/publish", "POST", editing, 409);
    assert.equal(edited.privateReply, "仅提问人可读");
    assert.equal((await request(path)).total, 0);
    assert.equal((await request(replies)).total, 0);
    await request(path, { auth: user, method: "POST", body: { requestId: "readonly", content: "只读" }, expected: 403 });
    await asAdmin("/" + publicId, "DELETE", { expectedUpdatedAt: edited.publicFaq.updatedAt }, 409);
    await asAdmin("/questions/" + question.id + "/unpublish", "POST", {
      expectedUpdatedAt: edited.updatedAt, expectedFaqUpdatedAt: edited.publicFaq.updatedAt,
    });
    for (const url of [qa + "/items/" + publicId, path, replies]) await request(url, { expected: 404 });
    await request(path, { auth: user, method: "POST", body: { requestId: "c1", content: "重试" }, expected: 404 });
    const mine = await request(qa + "/my-questions/" + question.id, { auth: user });
    assert.equal(mine.status, "unpublished");
    assert.equal(mine.privateReply, "仅提问人可读");
    assert.equal(mine.publicAvailable, false);

    const republished = await asAdmin("/questions/" + question.id + "/publish", "POST", {
      expectedUpdatedAt: mine.updatedAt,
      publicFaq: { ...publicDraft, expectedUpdatedAt: (await asAdmin("/" + publicId)).updatedAt },
    });
    assert.equal(republished.publicFaqId, publicId);
    assert.equal((await request(qa + "/items/" + publicId)).commentCount, 4);
    const hidden = await asAdmin("/" + publicId + "/status", "PATCH", { status: "hidden", expectedUpdatedAt: republished.publicFaq.updatedAt });
    assert.equal(hidden.status, "hidden");
    assert.equal((await request(qa + "/my-questions/" + question.id, { auth: user })).status, "unpublished");
    for (let attempt = 0; attempt < 3; attempt++) {
      await request(qa + "/questions", { method: "POST", auth: user, body: {}, expected: 400 });
    }
    await request(qa + "/questions", { method: "POST", auth: user, body: questionInput, expected: 429 });
  } finally {
    await new Promise<void>(resolve => server.close(() => resolve()));
    await db.close();
    for (const file of ["fixture.db", "fixture.db-wal", "fixture.db-shm"]) rmSync(path.join(dir, file), { force: true });
    rmdirSync(dir);
  }
});
