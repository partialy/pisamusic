import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { rmSync } from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import bcrypt from "bcryptjs";
import express from "express";
import jwt from "jsonwebtoken";
import { createServer } from "node:http";
import { SqliteClient } from "../db/core/sqliteClient";
import { upgradeSqliteUserAccount } from "../db/schema/userAccountMigration";

test("旧用户资料迁移保留账号并默认为正常，可安全重复执行", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    raw.exec("CREATE TABLE users (id TEXT PRIMARY KEY); INSERT INTO users VALUES ('legacy')");
    await db.transaction(upgradeSqliteUserAccount);
    await db.transaction(upgradeSqliteUserAccount);
    const row = await db.queryOne<Record<string, unknown>>("SELECT * FROM users WHERE id='legacy'");
    assert.deepEqual({ ...row }, {
      id: "legacy", gender: null, birthday: null, display_name: null, bio: null,
      account_status: "active", ban_expires_at: null,
    });
  } finally {
    await db.close();
  }
});

test("私有资料支持部分更新和清空，封禁覆盖登录、JWT 和启动，到期后恢复", async () => {
  const dbPath = path.resolve("data", `user-account-test-${randomUUID()}.db`);
  process.env.PISA_APP_DB_PATH = dbPath;
  const { initializeDatabase } = await import("../db/appDb.js");
  const { upsertAdminUser } = await import("../db/admin/adminUserStore.js");
  const { createUser } = await import("../db/userStore.js");
  const { readInstallation } = await import("../db/installationStore.js");
  const { saveChallenge } = await import("../db/authVerificationChallengeStore.js");
  const { insertVerificationCodeRecord } = await import("../db/verificationCodeStore.js");
  const { verifyUserToken } = await import("../middleware/requireUserJwt.js");
  const { getAdminJwtSecret, requireAdminJwt } = await import("../middleware/requireAdminJwt.js");
  const { adminUsersRouter } = await import("../routes/adminUsers.js");
  const { authRouter } = await import("../routes/auth.js");
  const { initRealtimeServer } = await import("../realtime/index.js");
  const { reportAndroidDevice } = await import("./deviceReportService.js");
  const { executeAndroidStartup } = await import("./startupService.js");
  const db = await initializeDatabase();
  const app = express();
  app.use(express.json());
  app.use("/auth", authRouter);
  app.use("/users", requireAdminJwt, adminUsersRouter);
  const server = createServer(app);
  const io = initRealtimeServer(server);
  server.listen(0, "127.0.0.1");
  try {
    await once(server, "listening");
    const address = server.address();
    assert.ok(address && typeof address !== "string");
    const origin = `http://127.0.0.1:${address.port}`;
    await db.execute("UPDATE app_installation SET initialized_at=? WHERE id=1", [Date.now()]);
    const installation = await readInstallation(db);
    await upsertAdminUser({ username: "test-admin", passwordHash: "unused" });
    const adminToken = jwt.sign({ sub: "test-admin", installationId: installation?.installation_id }, getAdminJwtSecret());
    const deviceInput = {
      androidId: "account-tests", deviceName: "测试手机", brand: "test", model: "test",
      osVersion: "16", sdkVersion: 36, appVersion: "3.0.0", appVersionCode: 600,
    };
    const device = await reportAndroidDevice(deviceInput, "127.0.0.1");
    const user = await createUser({ username: "profile_test", email: "user@example.test", passwordHash: bcrypt.hashSync("test-password", 4) });
    async function call(method: string, route: string, token?: string, payload?: unknown) {
      const response = await fetch(origin + route, {
        method,
        headers: {
          "content-type": "application/json",
          "x-pm-device-token": device.messageToken,
          ...(token ? { authorization: `Bearer ${token}` } : {}),
        },
        body: payload === undefined ? undefined : JSON.stringify(payload),
      });
      return { status: response.status, body: await response.json() };
    }
    async function connectRealtime(token: string) {
      const socket = new WebSocket(origin.replace("http:", "ws:") + "/socket.io/?EIO=4&transport=websocket");
      const signal = AbortSignal.timeout(5_000);
      try {
        const frame = await new Promise<string>((resolve, reject) => {
          signal.addEventListener("abort", () => reject(signal.reason), { once: true });
          socket.addEventListener("error", reject, { once: true });
          socket.addEventListener("message", (event) => {
            const frame = String(event.data);
            if (frame.startsWith("0")) socket.send("40" + JSON.stringify({ token }));
            if (frame.startsWith("40") || frame.startsWith("44")) resolve(frame);
          });
        });
        return { socket, frame };
      } catch (error) {
        socket.close();
        throw error;
      }
    }
    const credentials = { identifier: user.username, password: "test-password" };
    const login = await call("POST", "/auth/login/password", undefined, credentials);
    assert.equal(login.status, 200, JSON.stringify(login.body));
    const token: string = login.body.data.token;
    const profile = await call("PATCH", "/auth/profile", token, {
      gender: "non_binary", birthday: "2000-02-29", bio: "  听歌\r\n和写代码  ",
    });
    assert.equal(profile.body.data.user.gender, "non_binary");
    assert.equal(profile.body.data.user.birthday, "2000-02-29");
    assert.equal(profile.body.data.user.bio, "听歌\n和写代码");
    assert.ok(!("gender" in (await verifyUserToken(token))!));
    assert.ok(!("bio" in (await verifyUserToken(token))!));
    assert.equal((await call("PATCH", "/auth/profile", token, { birthday: "2001-02-29" })).status, 400);
    assert.equal((await call("PATCH", "/auth/profile", token, { gender: "invalid" })).status, 400);
    assert.equal((await call("PATCH", "/auth/profile", token, { bio: "字".repeat(161) })).status, 400);
    const clear = await call("PATCH", "/auth/profile", token, { gender: null, accountStatus: "banned" });
    assert.equal(clear.body.data.user.gender, null);
    assert.equal(clear.body.data.user.birthday, "2000-02-29");
    assert.equal(clear.body.data.user.bio, "听歌\n和写代码");
    const clearedBio = await call("PATCH", "/auth/profile", token, { bio: null });
    assert.equal(clearedBio.body.data.user.bio, null);
    assert.equal((await call("GET", "/auth/me", token)).status, 200);

    const connected = await connectRealtime(token);
    assert.match(connected.frame, /^40/);
    const disconnected = once(connected.socket, "close", { signal: AbortSignal.timeout(5_000) });
    const adminRoute = `/users/${user.id}/account-status`;
    assert.equal((await call("PUT", adminRoute, token, { accountStatus: "banned", banExpiresAt: null })).status, 401);
    assert.equal((await call("PUT", adminRoute, adminToken, { accountStatus: "banned" })).status, 400);
    const deadline = Date.now() + 60_000;
    assert.equal((await call("PUT", adminRoute, adminToken, { accountStatus: "banned", banExpiresAt: deadline })).status, 200);
    await disconnected;
    const blockedRealtime = await connectRealtime(token);
    try {
      assert.match(blockedRealtime.frame, /^44/);
      assert.deepEqual(JSON.parse(blockedRealtime.frame.slice(2)), {
        message: "ACCOUNT_BANNED", data: { banExpiresAt: deadline },
      });
    } finally {
      blockedRealtime.socket.close();
    }
    for (const blocked of [
      await call("GET", "/auth/me", token),
      await call("POST", "/auth/refresh", token),
      await call("POST", "/auth/login/password", undefined, credentials),
    ]) {
      assert.equal(blocked.status, 403);
      assert.deepEqual(blocked.body.data, { reason: "ACCOUNT_BANNED", banExpiresAt: deadline });
    }
    const code = "123456";
    const challenge = { channel: "email", purpose: "login", code, expiresAt: deadline } as const;
    const recordId = await insertVerificationCodeRecord({ ...challenge, target: user.email, status: "sent" });
    await saveChallenge({ ...challenge, recordId, contact: user.email, deviceKey: "" });
    assert.equal((await call("POST", "/auth/login/code", undefined, { email: user.email, code })).status, 403);
    const startup = await executeAndroidStartup({
      rawBody: { device: deviceInput }, clientIp: "127.0.0.1", bearerToken: token, absolutizeUrl: value => value,
    });
    assert.deepEqual(startup.account, {
      status: "expired", session: null, restriction: { reason: "ACCOUNT_BANNED", banExpiresAt: deadline },
    });

    await db.execute("UPDATE users SET ban_expires_at=? WHERE id=?", [Date.now() - 1000, user.id]);
    assert.equal((await call("GET", "/auth/me", token)).status, 200);
    const permanent = await call("PUT", adminRoute, adminToken, { accountStatus: "banned", banExpiresAt: null });
    assert.equal(permanent.body.data.accountStatus, "banned");
    assert.equal((await call("GET", "/auth/me", token)).body.data.banExpiresAt, null);
    const active = await call("PUT", adminRoute, adminToken, { accountStatus: "active" });
    assert.equal(active.body.data.accountStatus, "active");
    assert.equal((await call("GET", "/auth/me", token)).status, 200);
    const newPassword = "new-test-password";
    assert.equal((await call("POST", "/auth/password/change", token, { currentPassword: "incorrect", newPassword })).status, 400);
    assert.equal((await call("POST", "/auth/password/change", token, {
      currentPassword: credentials.password, newPassword: credentials.password,
    })).status, 400);
    assert.equal((await call("POST", "/auth/password/change", token, { currentPassword: credentials.password, newPassword })).status, 200);
    assert.equal((await call("POST", "/auth/login/password", undefined, credentials)).status, 401);
    assert.equal((await call("POST", "/auth/login/password", undefined, { ...credentials, password: newPassword })).status, 200);
  } finally {
    await io.close();
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(dbPath + suffix, { force: true });
  }
});
