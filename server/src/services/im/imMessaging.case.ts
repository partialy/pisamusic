import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { initSchema } from "../../db/appDb";
import { SqliteClient } from "../../db/core/sqliteClient";
import { initializeSqliteSchemaMetadata } from "../../db/schema/runner";
import { updateAdminImConfig } from "./imConfigService";
import {
  assertAdminConversationScope,
  ensureAuthorConversationForUser,
  listAdminConversations,
  listUserConversations,
} from "./imConversationService";
import {
  listConversationMessages,
  sendImMessage,
} from "./imMessageService";
import {
  getAdminUserMute,
  listAdminUserMutes,
  removeAdminUserMute,
  setAdminUserMute,
} from "./imMuteService";
import { imPresenceService } from "./imPresenceService";
import {
  getUserUnreadSummary,
  markConversationRead,
} from "./imUnreadService";
import { ImError } from "./imTypes";

async function createTestDb() {
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys = ON;");
  const db = new SqliteClient(raw);
  initSchema(raw);
  await initializeSqliteSchemaMetadata(db);
  return db;
}

async function seedUser(
  db: SqliteClient,
  id: string,
  username: string,
  displayName: string,
  status: "active" | "banned" = "active",
) {
  const now = Date.now();
  await db.execute(
    `INSERT INTO users
     (id, email, phone, username, display_name, password_hash, avatar, avatar_key,
      vip_enabled, vip_expires_at, vip_level, sync_version, created_at, updated_at,
      account_status, ban_expires_at)
     VALUES (?, ?, NULL, ?, ?, 'hash', '', 'default', 0, NULL, 1, 1, ?, ?, ?, NULL)`,
    [id, `${username}@local.invalid`, username, displayName, now, now, status],
  );
}

test("虚拟官方行、幂等创建会话、单向在线态、双端收发与单调已读/未读", async () => {
  const db = await createTestDb();
  imPresenceService.clearAll();
  try {
    await seedUser(db, "author_1", "author1", "忆昔");
    await seedUser(db, "user_a", "usera", "林间小路");
    await seedUser(db, "user_b", "userb", "晚风");

    await updateAdminImConfig(
      {
        expectedRevision: 1,
        enabled: true,
        authorUserId: "author_1",
        officialNicknameOverride: "Pisa Music 作者",
      },
      "admin_1",
      db,
    );

    // 1. 普通用户未建会话前列表展示虚拟官方置顶行，且用户看作者恒在线
    const virtualPage = await listUserConversations("user_a", { offset: 0, limit: 20 }, db);
    assert.equal(virtualPage.total, 1);
    assert.equal(virtualPage.list.length, 1);
    assert.equal(virtualPage.list[0].isVirtual, true);
    assert.equal(virtualPage.list[0].isPinned, true);
    assert.equal(virtualPage.list[0].rowKey, "official:1");
    assert.equal(virtualPage.list[0].presence.online, true);
    assert.equal(virtualPage.list[0].peerProfile.isOfficial, true);
    assert.equal(virtualPage.list[0].peerProfile.displayName, "Pisa Music 作者");

    // 翻页 offset > 0 不重复返回虚拟官方行
    const page2 = await listUserConversations("user_a", { offset: 20, limit: 20 }, db);
    assert.equal(page2.list.length, 0);

    // 作者列表不展示空会话与自身官方行
    const emptyAuthorList = await listUserConversations("author_1", { offset: 0, limit: 20 }, db);
    assert.equal(emptyAuthorList.total, 0);

    // 2. 幂等创建会话（重复调用返回同一会话 ID，作者本人自聊被拒）
    await assert.rejects(
      () => ensureAuthorConversationForUser("author_1", {}, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );
    await assert.rejects(
      () => ensureAuthorConversationForUser("user_a", { type: "direct_friend" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );

    const created1 = await ensureAuthorConversationForUser("user_a", {}, db);
    const created2 = await ensureAuthorConversationForUser("user_a", {}, db);
    assert.equal(created1.created, true);
    assert.equal(created2.created, false);
    assert.equal(created1.conversation.id, created2.conversation.id);
    const convAId = created1.conversation.id!;

    // 真实会话建立后替换虚拟行，不会出现两行
    const realPage = await listUserConversations("user_a", { offset: 0, limit: 20 }, db);
    assert.equal(realPage.total, 1);
    assert.equal(realPage.list[0].isVirtual, false);
    assert.equal(realPage.list[0].id, convAId);
    assert.equal(realPage.list[0].presence.online, true);

    // 3. 用户 A 与用户 B 同时向作者发消息，互不可见
    const convBId = (await ensureAuthorConversationForUser("user_b", {}, db)).conversation.id!;

    const m1 = await sendImMessage(
      {
        actorUserId: "user_a",
        conversationId: convAId,
        clientMessageId: "cmsg-a-1",
        content: "你好，想反馈歌词问题",
        senderOrigin: "pm",
      },
      db,
    );
    assert.equal(m1.message.seq, 1);
    assert.equal(m1.deduplicated, false);
    assert.equal(m1.recipientUnreadCount, 1);

    await sendImMessage(
      {
        actorUserId: "user_b",
        conversationId: convBId,
        clientMessageId: "cmsg-b-1",
        content: "你好，我想提一个建议",
        senderOrigin: "pm",
      },
      db,
    );

    // 越权读写他人会话被拒
    await assert.rejects(
      () =>
        listConversationMessages(
          { actorUserId: "user_b", conversationId: convAId, includeAdminAudit: false },
          db,
        ),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );

    // 单向在线态：仅 user_a 上线后，作者/Admin 收件箱看到 user_a 在线、user_b 离线
    imPresenceService.markConnected("user_a", "sock-1");
    const authorInbox = await listUserConversations("author_1", { offset: 0, limit: 20 }, db);
    assert.equal(authorInbox.total, 2);
    const rowA = authorInbox.list.find((c) => c.id === convAId)!;
    const rowB = authorInbox.list.find((c) => c.id === convBId)!;
    assert.equal(rowA.presence.online, true);
    assert.equal(rowB.presence.online, false);
    assert.equal(rowA.isPinned, false);
    assert.equal(rowA.unreadCount, 1);

    // Admin 在线筛选仅返回在线用户
    const adminOnline = await listAdminConversations({ filter: "online" }, db);
    assert.equal(adminOnline.total, 1);
    assert.equal(adminOnline.list[0].id, convAId);

    // 4. 作者 PM 与 Admin 交替回复，统一历史且 Admin 审计不暴露给普通用户
    const m2 = await sendImMessage(
      {
        actorUserId: "author_1",
        conversationId: convAId,
        clientMessageId: "cmsg-pm-1",
        content: "作者 PM 端回复：请问具体歌名？",
        senderOrigin: "pm",
      },
      db,
    );
    assert.equal(m2.message.seq, 2);

    const m3 = await sendImMessage(
      {
        actorUserId: "author_1",
        conversationId: convAId,
        clientMessageId: "cmsg-adm-1",
        content: "Admin 代发回复：已经修复！",
        senderOrigin: "admin",
        adminOperatorId: "admin_yixi",
        adminOperatorUsername: "admin_yixi",
      },
      db,
    );
    assert.equal(m3.message.seq, 3);
    assert.equal(m3.message.senderOrigin, "admin");
    assert.equal(m3.message.adminOperatorUsername, "admin_yixi");

    const userHistory = await listConversationMessages(
      { actorUserId: "user_a", conversationId: convAId, includeAdminAudit: false },
      db,
    );
    assert.equal(userHistory.list.length, 3);
    assert.equal(userHistory.list[0].seq, 3);
    assert.equal(userHistory.list[0].adminOperatorUsername, undefined);
    assert.equal(userHistory.list[0].senderOrigin, undefined);

    const adminHistory = await listConversationMessages(
      { actorUserId: "author_1", conversationId: convAId, includeAdminAudit: true },
      db,
    );
    assert.equal(adminHistory.list[0].senderOrigin, "admin");
    assert.equal(adminHistory.list[0].adminOperatorUsername, "admin_yixi");

    // 5. 未读与单调已读游标：普通用户有 2 条未读，先读到 seq=2 剩 1 条，回退读 seq=1 保持幂等，读到 seq=99 夹紧为 3 且未读清零
    assert.equal((await getUserUnreadSummary("user_a", db)).unreadCount, 2);
    const read1 = await markConversationRead({ actorUserId: "user_a", conversationId: convAId, throughSeq: 2 }, db);
    assert.equal(read1.readSeq, 2);
    assert.equal(read1.conversationUnreadCount, 1);
    assert.equal(read1.changed, true);

    const readOld = await markConversationRead({ actorUserId: "user_a", conversationId: convAId, throughSeq: 1 }, db);
    assert.equal(readOld.readSeq, 2);
    assert.equal(readOld.conversationUnreadCount, 1);
    assert.equal(readOld.changed, false);

    const readAll = await markConversationRead({ actorUserId: "user_a", conversationId: convAId, throughSeq: 99 }, db);
    assert.equal(readAll.readSeq, 3);
    assert.equal(readAll.conversationUnreadCount, 0);
    assert.equal(readAll.totalUnread.unreadCount, 0);
  } finally {
    imPresenceService.clearAll();
    await db.close();
  }
});

test("幂等重试不消耗限流、同 UUID 不同内容冲突、长度与限频校验、禁言仅限制用户发送", async () => {
  const db = await createTestDb();
  try {
    await seedUser(db, "author_1", "author1", "作者");
    await seedUser(db, "user_a", "usera", "用户A");

    await updateAdminImConfig(
      {
        expectedRevision: 1,
        enabled: true,
        authorUserId: "author_1",
        maxTextLength: 20,
        sendPerMinute: 2,
      },
      "admin_1",
      db,
    );

    const convId = (await ensureAuthorConversationForUser("user_a", {}, db)).conversation.id!;

    // 空白、控制字符、超长被拒
    await assert.rejects(
      () => sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "c1", content: "   ", senderOrigin: "pm" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_INVALID_PARAM",
    );
    await assert.rejects(
      () => sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "c1", content: "hi\u0000x", senderOrigin: "pm" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_INVALID_PARAM",
    );
    await assert.rejects(
      () => sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "c1", content: "123456789012345678901", senderOrigin: "pm" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_MESSAGE_TOO_LONG",
    );

    // 发 2 条用满每分钟 2 条额度
    const s1 = await sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "dup-1", content: "第一条", senderOrigin: "pm" }, db);
    const s2 = await sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "dup-2", content: "第二条", senderOrigin: "pm" }, db);
    assert.equal(s1.message.seq, 1);
    assert.equal(s2.message.seq, 2);

    // 额度已满时，重发相同 UUID + 相同正文依然幂等成功，且不增加未读与记录数
    const retrySame = await sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "dup-1", content: "第一条", senderOrigin: "pm" }, db);
    assert.equal(retrySame.deduplicated, true);
    assert.equal(retrySame.message.id, s1.message.id);
    assert.equal((await getUserUnreadSummary("author_1", db)).unreadCount, 2);

    // 同 UUID 不同正文抛 409 IM_IDEMPOTENCY_CONFLICT
    await assert.rejects(
      () => sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "dup-1", content: "篡改后的内容", senderOrigin: "pm" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_IDEMPOTENCY_CONFLICT" && err.httpStatus === 409,
    );

    // 第 3 条新消息触发 429 限频
    await assert.rejects(
      () => sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "dup-3", content: "第三条", senderOrigin: "pm" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_RATE_LIMITED" && err.httpStatus === 429,
    );

    // 禁言用户 A：禁止用户发送，但作者/Admin 可正常回复，且用户可查阅历史与标记已读
    await setAdminUserMute("user_a", { mutedUntil: null, reason: "测试永久禁言" }, "admin_1", db);
    const muteStatus = await getAdminUserMute("user_a", db);
    assert.equal(muteStatus.muted, true);
    assert.equal(muteStatus.forever, true);

    const muteList = await listAdminUserMutes({ keyword: "usera" }, db);
    assert.equal(muteList.total, 1);

    await assert.rejects(
      () => sendImMessage({ actorUserId: "user_a", conversationId: convId, clientMessageId: "muted-1", content: "被禁言了", senderOrigin: "pm" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_MUTED" && err.httpStatus === 403,
    );

    const authorReply = await sendImMessage(
      { actorUserId: "author_1", conversationId: convId, clientMessageId: "adm-reply-1", content: "禁言期间作者仍可回复", senderOrigin: "admin", adminOperatorUsername: "admin_1" },
      db,
    );
    assert.equal(authorReply.message.seq, 3);

    const userCanRead = await listConversationMessages(
      { actorUserId: "user_a", conversationId: convId, includeAdminAudit: false },
      db,
    );
    assert.equal(userCanRead.total, 3);

    // 解除禁言
    const unmuted = await removeAdminUserMute("user_a", db);
    assert.equal(unmuted.removed, true);
    assert.equal((await getAdminUserMute("user_a", db)).muted, false);
  } finally {
    await db.close();
  }
});

test("snapshotSeq 稳定分页、afterSeq 断线补偿与作者换绑 A->B->A 归档隔离", async () => {
  const db = await createTestDb();
  try {
    await seedUser(db, "author_a", "authora", "前任作者");
    await seedUser(db, "author_b", "authorb", "新任作者");
    await seedUser(db, "user_1", "user1", "听友一号");

    const cfg1 = await updateAdminImConfig(
      { expectedRevision: 1, enabled: true, authorUserId: "author_a", officialNicknameOverride: "第一代官方" },
      "admin_1",
      db,
    );
    const conv1Id = (await ensureAuthorConversationForUser("user_1", {}, db)).conversation.id!;

    for (let i = 1; i <= 5; i++) {
      await sendImMessage(
        { actorUserId: "user_1", conversationId: conv1Id, clientMessageId: `seq-${i}`, content: `消息${i}`, senderOrigin: "pm" },
        db,
      );
    }

    // 首次分页锁定 snapshotSeq=5，即使随后实时插入 seq=6 也不导致分页错位重复
    const p1 = await listConversationMessages(
      { actorUserId: "user_1", conversationId: conv1Id, offset: 0, limit: 2, includeAdminAudit: false },
      db,
    );
    assert.equal(p1.snapshotSeq, 5);
    assert.deepEqual(p1.list.map((m) => m.seq), [5, 4]);

    await sendImMessage(
      { actorUserId: "author_a", conversationId: conv1Id, clientMessageId: "seq-6", content: "实时插入6", senderOrigin: "pm" },
      db,
    );

    const p2 = await listConversationMessages(
      { actorUserId: "user_1", conversationId: conv1Id, offset: 2, limit: 2, snapshotSeq: p1.snapshotSeq, includeAdminAudit: false },
      db,
    );
    assert.deepEqual(p2.list.map((m) => m.seq), [3, 2]);
    assert.equal(p2.hasMore, true);

    // afterSeq 断线补偿按正序返回 (afterSeq, snapshotSeq]
    const comp = await listConversationMessages(
      { actorUserId: "user_1", conversationId: conv1Id, afterSeq: 3, snapshotSeq: 6, offset: 0, limit: 10, includeAdminAudit: false },
      db,
    );
    assert.equal(comp.mode, "afterSeq");
    assert.deepEqual(comp.list.map((m) => m.seq), [4, 5, 6]);

    // 换绑作者 A -> B：旧会话进入只读归档，新作者和 Admin 收件箱无法访问旧会话
    const cfg2 = await updateAdminImConfig(
      { expectedRevision: cfg1.config.configRevision, authorUserId: "author_b", confirmRebind: true },
      "admin_1",
      db,
    );
    assert.equal(cfg2.config.authorEpoch, 2);

    await assert.rejects(
      () => sendImMessage({ actorUserId: "user_1", conversationId: conv1Id, clientMessageId: "after-rebind", content: "向旧会话发送", senderOrigin: "pm" }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_ARCHIVED" && err.httpStatus === 403,
    );

    // 新作者无法访问前任历史，Admin 当前收件箱也不能访问前任历史
    await assert.rejects(
      () => listConversationMessages({ actorUserId: "author_b", conversationId: conv1Id, includeAdminAudit: false }, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );
    await assert.rejects(
      () => assertAdminConversationScope(conv1Id, db),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );
    assert.equal((await listAdminConversations({}, db)).total, 0);

    // 普通用户归档列表仍可查看旧会话、保留「第一代官方」快照且可清理归档未读
    const archivedList = await listUserConversations("user_1", { archived: true }, db);
    assert.equal(archivedList.total, 1);
    assert.equal(archivedList.list[0].id, conv1Id);
    assert.equal(archivedList.list[0].archived, true);
    assert.equal(archivedList.list[0].isPinned, false);
    assert.equal(archivedList.list[0].peerProfile.displayName, "第一代官方");
    assert.equal(archivedList.list[0].unreadCount, 1);

    const unreadBefore = await getUserUnreadSummary("user_1", db);
    assert.equal(unreadBefore.archivedUnreadCount, 1);
    assert.equal(unreadBefore.unreadCount, 1);

    await markConversationRead({ actorUserId: "user_1", conversationId: conv1Id, throughSeq: 6 }, db);
    assert.equal((await getUserUnreadSummary("user_1", db)).unreadCount, 0);

    // 旧作者仍可从归档查看自己曾参与的历史
    const prevAuthorArchived = await listUserConversations("author_a", { archived: true }, db);
    assert.equal(prevAuthorArchived.total, 1);
    assert.equal(prevAuthorArchived.list[0].id, conv1Id);

    // 再换回作者 A（A -> B -> A），创建 epoch=3 新会话，不复用 epoch=1
    const cfg3 = await updateAdminImConfig(
      { expectedRevision: cfg2.config.configRevision, authorUserId: "author_a", confirmRebind: true },
      "admin_1",
      db,
    );
    assert.equal(cfg3.config.authorEpoch, 3);
    const conv3 = await ensureAuthorConversationForUser("user_1", {}, db);
    assert.notEqual(conv3.conversation.id, conv1Id);
    assert.equal(conv3.conversation.authorEpoch, 3);
  } finally {
    await db.close();
  }
});
