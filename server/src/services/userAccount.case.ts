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
import { upgradeSqliteUserProfileV29 } from "../db/schema/userAccountV29Migration";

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

test("v29 迁移幂等回填存量昵称、建不区分大小写唯一索引，并拦截大小写冲突", async () => {
  const raw = new DatabaseSync(":memory:");
  const db = new SqliteClient(raw);
  try {
    raw.exec(
      "CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT NOT NULL UNIQUE); INSERT INTO users VALUES ('u1', 'Alice'), ('u2', 'Bob');",
    );
    await db.transaction(upgradeSqliteUserAccount);
    await db.transaction(upgradeSqliteUserProfileV29);
    await db.transaction(upgradeSqliteUserProfileV29);
    const u1 = await db.queryOne<{ display_name: string; username_change_count: number }>(
      "SELECT display_name, username_change_count FROM users WHERE id='u1'",
    );
    assert.equal(u1?.display_name, "Alice");
    assert.equal(Number(u1?.username_change_count), 0);
    await assert.rejects(
      () => db.execute("INSERT INTO users (id, username) VALUES ('u3', 'alice')"),
    );
  } finally {
    await db.close();
  }

  const conflictRaw = new DatabaseSync(":memory:");
  const conflictDb = new SqliteClient(conflictRaw);
  try {
    conflictRaw.exec(
      "CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT NOT NULL UNIQUE); INSERT INTO users VALUES ('u1', 'Alice'), ('u2', 'alice');",
    );
    await conflictDb.transaction(upgradeSqliteUserAccount);
    await assert.rejects(
      () => conflictDb.transaction(upgradeSqliteUserProfileV29),
      /重复登录名/,
    );
  } finally {
    await conflictDb.close();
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
  const { insertVerificationCodeRecord, listVerificationCodeRecords } = await import("../db/verificationCodeStore.js");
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
      osVersion: "16", sdkVersion: 36, appVersion: "3.0.0", appVersionCode: 600, installationId:"http-install-test",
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

    // 验证码实际消费后，原发送流水必须精确关联用户和设备。
    const seedCode = async (channel: "email" | "phone", contact: string, purpose: "register" | "login" | "reset_password" | "profile_email" | "profile_phone") => {
      const expiresAt = Date.now() + 300_000;
      const recordId = await insertVerificationCodeRecord({channel,target:contact,purpose,code:"",expiresAt});
      await saveChallenge({channel,contact,purpose,code:"654321",recordId,expiresAt,deviceKey:""});
      return recordId;
    };
    const checkCodeLog = async (id:string,userId:string) => {
      const row = await db.queryOne<{user_id:string;device_id:string;status:string;verified_at:number}>("SELECT user_id,device_id,status,verified_at FROM verification_code_records WHERE id=?",[id]);
      assert.equal(row?.user_id,userId);
      assert.equal(row?.device_id,device.id);
      assert.equal(row?.status,"verified");
      assert.ok(row?.verified_at);
    };
    const phone = "13900000001";
    const oldId = await seedCode("phone",phone,"register");
    const phoneId = await seedCode("phone",phone,"register");
    const registration = await call("POST","/auth/register",undefined,{phone,username:"phone_fixture",password:"test-password",code:"654321"});
    assert.equal(registration.status,200,JSON.stringify(registration.body));
    const phoneUser = registration.body.data.user.id;
    await checkCodeLog(phoneId,phoneUser);
    const adminPage = await listVerificationCodeRecords({keyword:phone,status:"verified"});
    assert.equal(adminPage.total,1);
    assert.equal(adminPage.list[0].id,phoneId);
    assert.equal(adminPage.list[0].user?.id,phoneUser);
    assert.equal(adminPage.list[0].deviceId,device.id);
    assert.equal(adminPage.list[0].code,"");
    const oldLog = await db.queryOne<{user_id:string|null;status:string}>("SELECT user_id,status FROM verification_code_records WHERE id=?",[oldId]);
    assert.equal(oldLog?.user_id,null);
    assert.equal(oldLog?.status,"expired");
    const autoId = await seedCode("email","auto-code@example.test","login");
    const autoLogin = await call("POST","/auth/login/code",undefined,{email:"auto-code@example.test",code:"654321"});
    assert.equal(autoLogin.status,200,JSON.stringify(autoLogin.body));
    await checkCodeLog(autoId,autoLogin.body.data.user.id);
    const loginId = await seedCode("phone",phone,"login");
    const codeLogin = await call("POST","/auth/login/code",undefined,{phone,code:"654321"});
    assert.equal(codeLogin.status,200,JSON.stringify(codeLogin.body));
    await checkCodeLog(loginId,phoneUser);
    const authLogs = await call("GET","/users/"+phoneUser+"/auth-logs",adminToken);
    assert.equal(authLogs.status,200);
    assert.equal(authLogs.body.data.total,2);
    assert.ok(authLogs.body.data.list.every((r:any)=>r.deviceId===device.id&&r.installationId==="http-install-test"));
    assert.ok(authLogs.body.data.list.some((r:any)=>r.eventType==="login"&&r.authMethod==="phone"));
    assert.equal((await call("GET","/users/"+phoneUser+"/auth-logs",registration.body.data.token)).status,401);
    const resetId = await seedCode("phone",phone,"reset_password");
    assert.equal((await call("POST","/auth/password/reset",undefined,{phone,code:"654321",newPassword:"reset-test-password"})).status,200);
    await checkCodeLog(resetId,phoneUser);
    const bindPhone = "13900000002";
    const bindId = await seedCode("phone",bindPhone,"profile_phone");
    assert.equal((await call("PATCH","/auth/profile",registration.body.data.token,{phone:bindPhone,code:"654321"})).status,200);
    await checkCodeLog(bindId,phoneUser);
    const bindEmail = "phone-fixture@example.test";
    const emailId = await seedCode("email",bindEmail,"profile_email");
    assert.equal((await call("PATCH","/auth/profile",registration.body.data.token,{email:bindEmail,code:"654321"})).status,200);
    await checkCodeLog(emailId,phoneUser);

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

    // 登录名与昵称分离、大小写唯一性、每日 5 次限流与管理员豁免
    const meBefore = await call("GET", "/auth/me", token);
    assert.equal(meBefore.body.data.username, "profile_test");
    assert.equal(meBefore.body.data.nickname, "profile_test");
    assert.equal(meBefore.body.data.usernameChangesRemainingToday, 5);

    // 1. 修改昵称不影响登录名且不扣减登录名修改次数，允许与他人重名
    const otherUser = await createUser({ username: "OtherOne", email: "other@example.test", passwordHash: bcrypt.hashSync("test-password", 4) });
    const nickUpdate = await call("PATCH", "/auth/profile", token, { nickname: otherUser.nickname });
    assert.equal(nickUpdate.status, 200);
    assert.equal(nickUpdate.body.data.user.nickname, "OtherOne");
    assert.equal(nickUpdate.body.data.user.username, "profile_test");
    assert.equal(nickUpdate.body.data.user.usernameChangesRemainingToday, 5);

    // 2. 登录名校验：禁止 @ 与纯 11 位数字，不区分大小写判重
    assert.equal((await call("PATCH", "/auth/profile", token, { username: "bad@name" })).status, 400);
    assert.equal((await call("PATCH", "/auth/profile", token, { username: "13800138000" })).status, 400);
    assert.equal((await call("PATCH", "/auth/profile", token, { username: "otherone" })).status, 400);

    // 3. 登录名与当前完全一致（区分大小写）不计次
    const sameUsername = await call("PATCH", "/auth/profile", token, { username: "profile_test" });
    assert.equal(sameUsername.status, 200);
    assert.equal(sameUsername.body.data.user.usernameChangesRemainingToday, 5);

    // 4. 仅修改大小写允许修改且计 1 次
    const caseChange = await call("PATCH", "/auth/profile", token, { username: "Profile_Test" });
    assert.equal(caseChange.status, 200);
    assert.equal(caseChange.body.data.user.username, "Profile_Test");
    assert.equal(caseChange.body.data.user.nickname, "OtherOne");
    assert.equal(caseChange.body.data.user.usernameChangesRemainingToday, 4);

    // 5. 大小写不敏感登录
    assert.equal((await call("POST", "/auth/login/password", undefined, { identifier: "PROFILE_TEST", password: newPassword })).status, 200);

    // 6. 用完剩余 4 次后第 6 次返回 429
    for (let idx = 1; idx <= 4; idx += 1) {
      const next = await call("PATCH", "/auth/profile", token, { username: `profile_v${idx}` });
      assert.equal(next.status, 200);
      assert.equal(next.body.data.user.usernameChangesRemainingToday, 4 - idx);
    }
    const sixth = await call("PATCH", "/auth/profile", token, { username: "profile_v5" });
    assert.equal(sixth.status, 429);

    // 7. 跨北京时间自然日重置额度
    await db.execute("UPDATE users SET username_change_day='2000-01-01' WHERE id=?", [user.id]);
    const nextDayMe = await call("GET", "/auth/me", token);
    assert.equal(nextDayMe.body.data.usernameChangesRemainingToday, 5);
    assert.ok(!("usernameChangesRemainingToday" in (await verifyUserToken(token))!));

    // 8. 管理员修改豁免 5 次限制，仍强制唯一性与格式校验
    await db.execute("UPDATE users SET username_change_day=?, username_change_count=5 WHERE id=?", [nextDayMe.body.data.usernameChangesRemainingToday === 5 ? "2099-01-01" : "2099-01-01", user.id]);
    const adminInvalid = await call("PUT", `/users/${user.id}`, adminToken, { username: "otherone" });
    assert.equal(adminInvalid.status, 400);
    const adminEdit = await call("PUT", `/users/${user.id}`, adminToken, { username: "Admin_Renamed", nickname: "新管理员昵称" });
    assert.equal(adminEdit.status, 200);
    assert.equal(adminEdit.body.data.username, "Admin_Renamed");
    assert.equal(adminEdit.body.data.nickname, "新管理员昵称");
  } finally {
    await io.close();
    await db.close();
    for (const suffix of ["", "-wal", "-shm"]) rmSync(dbPath + suffix, { force: true });
  }
});
