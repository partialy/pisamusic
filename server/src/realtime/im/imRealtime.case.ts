import assert from "node:assert/strict";
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import { createServer } from "node:http";
import path from "node:path";
import test from "node:test";
import jwt from "jsonwebtoken";

interface RawSocketEvent {
  event: string;
  data: unknown;
}

class MiniSocketIoClient {
  private readonly ws: WebSocket;
  private readonly nsp: string;
  private nextAckId = 1;
  private readonly ackResolvers = new Map<number, (payload: unknown) => void>();
  private readonly eventQueue: RawSocketEvent[] = [];
  private readonly eventWaiters: Array<() => void> = [];
  private connectedResolve?: () => void;
  private connectedReject?: (err: Error) => void;
  private closedResolve?: () => void;
  public closed = false;

  private constructor(ws: WebSocket, nsp: string) {
    this.ws = ws;
    this.nsp = nsp;
  }

  static async connect(
    originWs: string,
    nsp: string,
    auth: Record<string, unknown>,
  ): Promise<MiniSocketIoClient> {
    const ws = new WebSocket(`${originWs}/socket.io/?EIO=4&transport=websocket`);
    const client = new MiniSocketIoClient(ws, nsp);
    const connected = new Promise<void>((resolve, reject) => {
      client.connectedResolve = resolve;
      client.connectedReject = reject;
    });

    ws.addEventListener("message", (ev) => {
      const raw = String(ev.data ?? "");
      if (raw === "2") {
        ws.send("3");
        return;
      }
      if (raw.startsWith("0")) {
        ws.send(`40${nsp},${JSON.stringify(auth)}`);
        return;
      }
      if (raw.startsWith(`40${nsp}`)) {
        client.connectedResolve?.();
        client.connectedResolve = undefined;
        client.connectedReject = undefined;
        return;
      }
      if (raw.startsWith(`44${nsp}`)) {
        const idx = raw.indexOf(",");
        const body = idx >= 0 ? raw.slice(idx + 1) : "{}";
        let msg = body;
        try {
          const parsed = JSON.parse(body) as { message?: string };
          if (parsed?.message) msg = parsed.message;
        } catch {
          // keep raw
        }
        client.connectedReject?.(new Error(msg));
        client.connectedResolve = undefined;
        client.connectedReject = undefined;
        return;
      }
      if (raw.startsWith(`43${nsp},`)) {
        const rest = raw.slice(`43${nsp},`.length);
        const bracketIdx = rest.indexOf("[");
        if (bracketIdx > 0) {
          const id = Number(rest.slice(0, bracketIdx));
          const args = JSON.parse(rest.slice(bracketIdx)) as unknown[];
          const resolver = client.ackResolvers.get(id);
          if (resolver) {
            client.ackResolvers.delete(id);
            resolver(args[0]);
          }
        }
        return;
      }
      if (raw.startsWith(`42${nsp},`)) {
        const rest = raw.slice(`42${nsp},`.length);
        const bracketIdx = rest.indexOf("[");
        if (bracketIdx >= 0) {
          const args = JSON.parse(rest.slice(bracketIdx)) as [string, unknown];
          client.eventQueue.push({ event: args[0], data: args[1] });
          while (client.eventWaiters.length) {
            client.eventWaiters.shift()?.();
          }
        }
      }
    });

    ws.addEventListener("close", () => {
      client.closed = true;
      client.connectedReject?.(new Error("WS_CLOSED"));
      client.closedResolve?.();
      client.closedResolve = undefined;
    });

    ws.addEventListener("error", () => {
      client.connectedReject?.(new Error("WS_ERROR"));
    });

    await connected;
    return client;
  }

  emitAck<T = unknown>(event: string, payload: unknown, timeoutMs = 4000): Promise<T> {
    const id = this.nextAckId++;
    return new Promise<T>((resolve, reject) => {
      const timer = setTimeout(() => {
        this.ackResolvers.delete(id);
        reject(new Error(`ACK timeout for ${event}`));
      }, timeoutMs);
      this.ackResolvers.set(id, (resp) => {
        clearTimeout(timer);
        resolve(resp as T);
      });
      this.ws.send(`42${this.nsp},${id}${JSON.stringify([event, payload])}`);
    });
  }

  async waitForEvent<T = unknown>(
    event: string,
    predicate: (data: T) => boolean = () => true,
    timeoutMs = 4000,
  ): Promise<T> {
    const deadline = Date.now() + timeoutMs;
    while (true) {
      const idx = this.eventQueue.findIndex(
        (item) => item.event === event && predicate(item.data as T),
      );
      if (idx >= 0) {
        const [found] = this.eventQueue.splice(idx, 1);
        return found.data as T;
      }
      const remaining = deadline - Date.now();
      if (remaining <= 0) {
        throw new Error(`Timeout waiting for event ${event} (queue=${JSON.stringify(this.eventQueue)})`);
      }
      await new Promise<void>((resolve) => {
        const timer = setTimeout(resolve, Math.min(remaining, 150));
        this.eventWaiters.push(() => {
          clearTimeout(timer);
          resolve();
        });
      });
    }
  }

  hasQueuedEvent(event: string, predicate: (data: unknown) => boolean = () => true): boolean {
    return this.eventQueue.some((item) => item.event === event && predicate(item.data));
  }

  waitForClose(timeoutMs = 4000): Promise<void> {
    if (this.closed) return Promise.resolve();
    return new Promise<void>((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error("Timeout waiting for WS close")), timeoutMs);
      this.closedResolve = () => {
        clearTimeout(timer);
        resolve();
      };
    });
  }

  close(): void {
    try {
      this.ws.close();
    } catch {
      // ignore
    }
  }
}

test("IM 实时事件（/im & /im-admin）、单向在线态、启动私有未读与 contact_author 内置项", async () => {
  const dir = mkdtempSync(path.resolve("im-realtime-test-"));
  process.env.DB_TYPE = "SQLITE";
  process.env.PISA_APP_DB_PATH = path.join(dir, "fixture.db");

  const { initializeDatabase } = await import("../../db/appDb.js");
  const { readInstallation } = await import("../../db/installationStore.js");
  const { readSidebarMenuConfig } = await import("../../db/sidebarMenuStore.js");
  const { getUserJwtSecret } = await import("../../middleware/requireUserJwt.js");
  const { getAdminJwtSecret } = await import("../../middleware/requireAdminJwt.js");
  const { initRealtimeServer } = await import("../index.js");
  const { updateAdminImConfig } = await import("../../services/im/imConfigService.js");
  const { ensureAuthorConversationForUser } = await import("../../services/im/imConversationService.js");
  const { sendImMessage } = await import("../../services/im/imMessageService.js");
  const { buildStartupImSummary } = await import("../../services/im/imUnreadService.js");
  const { imPresenceService } = await import("../../services/im/imPresenceService.js");
  const { updateAdminUserRestriction } = await import("../../services/adminUserRestrictionService.js");
  const { configManager } = await import("../../config/configManager.js");
  const { getAccessPolicyDefaults } = await import("../../config/accessPolicy.js");
  const { saveAdminPermissionDefaults } = await import("../../services/userPermissionService.js");
  const { publishImConfigChanged, publishImMessage, resetImPublisher } = await import("./imPublisher.js");

  const db = await initializeDatabase();
  await configManager.initialize();
  const httpServer = createServer();
  const io = initRealtimeServer(httpServer);
  httpServer.listen(0, "127.0.0.1");
  await once(httpServer, "listening");
  const address = httpServer.address();
  assert.ok(address && typeof address !== "string");
  const wsOrigin = `ws://127.0.0.1:${address.port}`;

  const socketsToClose: MiniSocketIoClient[] = [];

  try {
    await db.execute("UPDATE app_installation SET initialized_at=?,transfer_status='ready' WHERE id=1", [Date.now()]);
    const installation = await readInstallation();
    assert.ok(installation);
    await db.execute("INSERT INTO admin_users(username,password_hash,updated_at) VALUES(?,?,?)", ["rt-admin", "fixture", 1]);
    const adminToken = jwt.sign(
      { sub: "rt-admin", installationId: installation.installation_id },
      getAdminJwtSecret(),
    );

    async function makeUser(id: string, nickname: string) {
      await db.execute(
        "INSERT INTO users(id,email,username,display_name,password_hash,avatar,avatar_key,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
        [id, `${id}@example.test`, id, nickname, "fixture", "", "default", 1, 1],
      );
      return jwt.sign({ sub: id, installationId: installation!.installation_id }, getUserJwtSecret());
    }

    const authorToken = await makeUser("rt-author", "作者一号");
    const userAToken = await makeUser("rt-user-a", "听友A");
    const userBToken = await makeUser("rt-user-b", "听友B");

    // 1. 侧栏内置项 contact_author 默认关闭
    const sidebarCfg = await readSidebarMenuConfig();
    const contactBuiltin = sidebarCfg.builtinItems.find((item) => item.key === "contact_author");
    assert.ok(contactBuiltin);
    assert.equal(contactBuiltin.enabled, false);

    // 2. 未开启 IM 时，/im 拒绝连接；访客/跨端 token 均被拒
    await assert.rejects(() => MiniSocketIoClient.connect(wsOrigin, "/im", {}), /IM_UNAUTHORIZED/);
    await assert.rejects(() => MiniSocketIoClient.connect(wsOrigin, "/im", { token: adminToken }), /IM_UNAUTHORIZED/);
    await assert.rejects(() => MiniSocketIoClient.connect(wsOrigin, "/im-admin", { token: userAToken }), /IM_UNAUTHORIZED/);
    await assert.rejects(() => MiniSocketIoClient.connect(wsOrigin, "/im", { token: userAToken }), /IM_DISABLED/);

    // 3. 开启 IM
    const cfg1 = await updateAdminImConfig(
      {
        expectedRevision: 1,
        enabled: true,
        authorUserId: "rt-author",
        officialNicknameOverride: "Pisa Music 官方作者",
      },
      "rt-admin",
      db,
    );

    // 4. 建立 Admin /im-admin、作者 /im、普通用户 A & B /im 连接，验证单向在线态
    const adminClient = await MiniSocketIoClient.connect(wsOrigin, "/im-admin", { token: adminToken });
    const authorClient = await MiniSocketIoClient.connect(wsOrigin, "/im", { token: authorToken });
    socketsToClose.push(adminClient, authorClient);

    const userAClient = await MiniSocketIoClient.connect(wsOrigin, "/im", { token: userAToken });
    socketsToClose.push(userAClient);

    // 仅作者与 Admin 收到 user_a 上线通知
    const pAuthorOn = await authorClient.waitForEvent<{ userId: string; online: boolean }>(
      "im:presence",
      (p) => p.userId === "rt-user-a" && p.online === true,
    );
    const pAdminOn = await adminClient.waitForEvent<{ userId: string; online: boolean }>(
      "im:presence",
      (p) => p.userId === "rt-user-a" && p.online === true,
    );
    assert.equal(pAuthorOn.online, true);
    assert.equal(pAdminOn.online, true);

    // user_b 上线：作者收到 user_b 上线，user_a 不得收到任何他人或作者的 im:presence
    const userBClient = await MiniSocketIoClient.connect(wsOrigin, "/im", { token: userBToken });
    socketsToClose.push(userBClient);
    await authorClient.waitForEvent<{ userId: string; online: boolean }>(
      "im:presence",
      (p) => p.userId === "rt-user-b" && p.online === true,
    );
    assert.equal(userAClient.hasQueuedEvent("im:presence"), false);

    // 5. /im-admin 同步快照包含在线列表，且禁止通过 WS 写消息或标已读
    const adminSync = await adminClient.emitAck<{ success: boolean; data: { onlineUserIds: string[] } }>("im:sync", {});
    assert.equal(adminSync.success, true);
    assert.ok(adminSync.data.onlineUserIds.includes("rt-user-a"));
    assert.ok(!adminSync.data.onlineUserIds.includes("rt-author"));

    const adminSendDenied = await adminClient.emitAck<{ success: boolean; errorCode: string }>("im:send", {
      conversationId: "any",
      clientMessageId: "x",
      content: "hi",
    });
    assert.equal(adminSendDenied.success, false);
    assert.equal(adminSendDenied.errorCode, "IM_FORBIDDEN");

    // 6. 普通用户 A 建会话并通过 /im 发送消息 -> 作者端与 Admin 端实时收到消息与未读更新
    const convA = (await ensureAuthorConversationForUser("rt-user-a", {}, db)).conversation.id!;
    const sendAck = await userAClient.emitAck<{
      success: boolean;
      data: { message: { seq: number; id: string } };
    }>("im:send", {
      conversationId: convA,
      clientMessageId: "ws-msg-1",
      content: "WS 实时消息测试",
    });
    assert.equal(sendAck.success, true);
    assert.equal(sendAck.data.message.seq, 1);

    const authorRecv = await authorClient.waitForEvent<{
      conversationId: string;
      message: { seq: number; content: string; adminOperatorUsername?: string };
    }>("im:message", (e) => e.conversationId === convA && e.message.seq === 1);
    assert.equal(authorRecv.message.content, "WS 实时消息测试");

    const adminRecv = await adminClient.waitForEvent<{
      conversationId: string;
      message: { seq: number; content: string };
    }>("im:message", (e) => e.conversationId === convA && e.message.seq === 1);
    assert.equal(adminRecv.message.content, "WS 实时消息测试");

    const authorUnread = await authorClient.waitForEvent<{ unreadCount: number }>(
      "im:unread_updated",
      (e) => e.unreadCount === 1,
    );
    assert.equal(authorUnread.unreadCount, 1);

    // 7. Admin 通过服务层代发回复并广播 -> 用户 A 收到不含审计字段的消息，Admin 收到含审计字段的消息
    const adminReply = await sendImMessage(
      {
        actorUserId: "rt-author",
        conversationId: convA,
        clientMessageId: "adm-ws-1",
        content: "后台已收到并回复",
        senderOrigin: "admin",
        adminOperatorId: "rt-admin",
        adminOperatorUsername: "rt-admin",
      },
      db,
    );
    await publishImMessage(adminReply);

    const userRecv = await userAClient.waitForEvent<{
      conversationId: string;
      message: { seq: number; adminOperatorUsername?: string; senderOrigin?: string };
    }>("im:message", (e) => e.conversationId === convA && e.message.seq === 2);
    assert.equal(userRecv.message.adminOperatorUsername, undefined);
    assert.equal(userRecv.message.senderOrigin, undefined);

    const adminSelfRecv = await adminClient.waitForEvent<{
      conversationId: string;
      message: { seq: number; adminOperatorUsername?: string; senderOrigin?: string };
    }>("im:message", (e) => e.conversationId === convA && e.message.seq === 2);
    assert.equal(adminSelfRecv.message.senderOrigin, "admin");
    assert.equal(adminSelfRecv.message.adminOperatorUsername, "rt-admin");

    // 8. 启动私有 IM 摘要：访客 / 普通用户 / 作者 / DB 异常容错
    const guestStartup = await buildStartupImSummary(null, (u) => `https://api.test${u}`, db);
    assert.equal(guestStartup.available, true);
    assert.equal(guestStartup.role, "guest");
    assert.equal(guestStartup.enabled, false);
    assert.equal(guestStartup.unreadCount, 0);

    const userAStartup = await buildStartupImSummary("rt-user-a", (u) => `https://api.test${u}`, db);
    assert.equal(userAStartup.available, true);
    assert.equal(userAStartup.enabled, true);
    assert.equal(userAStartup.role, "user");
    assert.equal(userAStartup.unreadCount, 1);
    assert.equal(userAStartup.author?.nickname, "Pisa Music 官方作者");
    assert.equal(userAStartup.author?.official, true);
    assert.ok(userAStartup.author?.avatar.startsWith("https://api.test/"));

    const authorStartup = await buildStartupImSummary("rt-author", (u) => `https://api.test${u}`, db);
    assert.equal(authorStartup.role, "author");
    assert.equal(authorStartup.unreadCount, 1);

    // 模拟 DB 故障：绝不伪装成 0 条未读
    const brokenDb = {
      dialect: "sqlite",
      query: async () => {
        throw new Error("DB_DOWN");
      },
      queryOne: async () => {
        throw new Error("DB_DOWN");
      },
      execute: async () => {
        throw new Error("DB_DOWN");
      },
    } as unknown as typeof db;
    const degradedStartup = await buildStartupImSummary("rt-user-a", (u) => u, brokenDb);
    assert.equal(degradedStartup.available, false);
    assert.equal(degradedStartup.unreadCount, null);
    assert.equal(degradedStartup.unreadVersion, null);

    // 9. 用户 A 标已读 -> 作者端与 Admin 端实时收到 im:read_updated
    const readAck = await userAClient.emitAck<{ success: boolean; data: { readSeq: number; unreadCount: number } }>(
      "im:read",
      { conversationId: convA, throughSeq: 2 },
    );
    assert.equal(readAck.success, true);
    assert.equal(readAck.data.readSeq, 2);
    assert.equal(readAck.data.unreadCount, 0);

    const authorReadEvt = await authorClient.waitForEvent<{ conversationId: string; userId: string; readSeq: number }>(
      "im:read_updated",
      (e) => e.conversationId === convA && e.userId === "rt-user-a" && e.readSeq === 2,
    );
    assert.equal(authorReadEvt.readSeq, 2);

    // 10. 封禁用户 B -> 立即断开 /im 连接并向作者广播下线
    const userBClosed = userBClient.waitForClose();
    await updateAdminUserRestriction("rt-user-b", { accountStatus: "banned", banExpiresAt: null });
    await userBClosed;
    const pUserBOff = await authorClient.waitForEvent<{ userId: string; online: boolean }>(
      "im:presence",
      (p) => p.userId === "rt-user-b" && p.online === false,
    );
    assert.equal(pUserBOff.online, false);

    // 11. 关闭 IM 功能 -> 广播 config_changed 并立即断开 /im 连接，启动摘要返回 enabled=false
    const userAClosed = userAClient.waitForClose();
    const cfgDisabled = await updateAdminImConfig(
      { expectedRevision: cfg1.config.configRevision, enabled: false },
      "rt-admin",
      db,
    );
    publishImConfigChanged(cfgDisabled);
    await userAClosed;

    const afterDisableStartup = await buildStartupImSummary("rt-user-a", (u) => u, db);
    assert.equal(afterDisableStartup.enabled, false);
    assert.equal(afterDisableStartup.unreadCount, 0);

    const defaults = getAccessPolicyDefaults();
    await saveAdminPermissionDefaults({ core: defaults.core, modules: { ...defaults.modules, contact_author: true } });
    const reconnected = await MiniSocketIoClient.connect(wsOrigin, "/im", { token: userAToken });
    socketsToClose.push(reconnected);
    publishImConfigChanged(cfgDisabled);
    const configChanged = await reconnected.waitForEvent<{ enabled: boolean }>("im:config_changed");
    assert.equal(configChanged.enabled, true);
  } finally {
    for (const c of socketsToClose) c.close();
    imPresenceService.clearAll();
    resetImPublisher();
    io.close();
    httpServer.close();
    await db.close();
    rmSync(dir, { recursive: true, force: true });
  }
});
