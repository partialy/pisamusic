import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import test from "node:test";
import { initSchema } from "../../db/appDb";
import { SqliteClient } from "../../db/core/sqliteClient";
import { createFileRecord } from "../../db/files/fileRecordStore";
import { initializeSqliteSchemaMetadata } from "../../db/schema/runner";
import {
  assertAttachmentPolicyAllowed,
  normalizeAttachmentFilterTypes,
} from "./imAttachmentService";
import { getAdminImConfig, updateAdminImConfig } from "./imConfigService";
import {
  ensureAuthorConversationForUser,
  listAdminConversations,
  listUserConversations,
} from "./imConversationService";
import {
  listConversationMessages,
  moderateImMessage,
  sendImMessage,
} from "./imMessageService";
import { getUserUnreadSummary, markConversationRead } from "./imUnreadService";
import {
  IM_DEFAULT_FILE_MAX_SIZE_BYTES,
  IM_DEFAULT_IMAGE_MAX_SIZE_BYTES,
  ImError,
  type ImImageMessagePayload,
} from "./imTypes";

async function createTestDb() {
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys = ON;");
  const db = new SqliteClient(raw);
  initSchema(raw);
  await initializeSqliteSchemaMetadata(db);
  return db;
}

async function seedUser(db: SqliteClient, id: string, username: string, nickname: string) {
  const now = Date.now();
  await db.execute(
    `INSERT INTO users
     (id, email, phone, username, display_name, password_hash, avatar, avatar_key,
      vip_enabled, vip_expires_at, vip_level, sync_version, created_at, updated_at,
      account_status, ban_expires_at)
     VALUES (?, ?, NULL, ?, ?, 'hash', '', 'default', 0, NULL, 1, 1, ?, ?, 'active', NULL)`,
    [id, `${username}@example.test`, username, nickname, now, now],
  );
}

test("附件策略：默认 10MB/1GB 与空黑名单全允许，支持黑白名单切换及 jpg/jpeg 互认", async () => {
  const db = await createTestDb();
  try {
    await seedUser(db, "author_1", "author_1", "作者");
    const init = await getAdminImConfig(db);
    assert.equal(init.imageMaxSizeBytes, IM_DEFAULT_IMAGE_MAX_SIZE_BYTES);
    assert.equal(init.fileMaxSizeBytes, IM_DEFAULT_FILE_MAX_SIZE_BYTES);
    assert.equal(init.attachmentFilterMode, "blacklist");
    assert.deepEqual(init.attachmentFilterTypes, []);

    assert.doesNotThrow(() =>
      assertAttachmentPolicyAllowed("file", "exe", 1024, init),
    );

    assert.deepEqual(normalizeAttachmentFilterTypes([" .JPG ", "PNG", "jpg", ".pdf"]), ["jpg", "png", "pdf"]);

    const updatedBlack = await updateAdminImConfig(
      {
        expectedRevision: init.configRevision,
        imageMaxSizeBytes: 5 * 1024 * 1024,
        fileMaxSizeBytes: 50 * 1024 * 1024,
        attachmentFilterMode: "blacklist",
        attachmentFilterTypes: [".exe", ".jpg"],
      },
      "admin_1",
      db,
    );

    assert.throws(
      () => assertAttachmentPolicyAllowed("image", "jpeg", 1024, updatedBlack.config),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );
    assert.throws(
      () => assertAttachmentPolicyAllowed("image", "webp", 6 * 1024 * 1024, updatedBlack.config),
      (err: unknown) => err instanceof ImError && err.code === "IM_INVALID_PARAM",
    );
    assert.doesNotThrow(() =>
      assertAttachmentPolicyAllowed("image", "webp", 1024 * 1024, updatedBlack.config),
    );

    const updatedEmptyWhite = await updateAdminImConfig(
      {
        expectedRevision: updatedBlack.config.configRevision,
        attachmentFilterMode: "whitelist",
        attachmentFilterTypes: [],
      },
      "admin_1",
      db,
    );
    assert.throws(
      () => assertAttachmentPolicyAllowed("file", "pdf", 1024, updatedEmptyWhite.config),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );

    const updatedWhite = await updateAdminImConfig(
      {
        expectedRevision: updatedEmptyWhite.config.configRevision,
        attachmentFilterMode: "whitelist",
        attachmentFilterTypes: ["jpg", "pdf"],
      },
      "admin_1",
      db,
    );
    assert.doesNotThrow(() =>
      assertAttachmentPolicyAllowed("image", "jpeg", 1024, updatedWhite.config),
    );
    assert.doesNotThrow(() =>
      assertAttachmentPolicyAllowed("file", "pdf", 1024, updatedWhite.config),
    );
    assert.throws(
      () => assertAttachmentPolicyAllowed("image", "png", 1024, updatedWhite.config),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );
  } finally {
    await db.close();
  }
});

test("富媒体图片/文件消息发送与消息隐藏/取消隐藏/逻辑删除权限、摘要回退与未读重算", async () => {
  const db = await createTestDb();
  try {
    await seedUser(db, "author_1", "author_1", "作者");
    await seedUser(db, "user_1", "user_1", "用户甲");
    await seedUser(db, "user_2", "user_2", "用户乙");

    const init = await getAdminImConfig(db);
    await updateAdminImConfig(
      { expectedRevision: init.configRevision, enabled: true, authorUserId: "author_1" },
      "admin_1",
      db,
    );

    const ensured = await ensureAuthorConversationForUser("user_1", {}, db);
    const convId = ensured.conversation.id;
    assert.ok(convId, "会话 ID 不应为空");

    const m1 = await sendImMessage(
      {
        actorUserId: "user_1",
        conversationId: convId,
        clientMessageId: "c-text-1",
        content: "第一条文本",
        senderOrigin: "pm",
      },
      db,
    );
    assert.equal(m1.message.seq, 1);

    const imgFileId = "11111111-1111-4111-8111-111111111111";
    await createFileRecord(
      {
        id: imgFileId,
        provider: "r2",
        bucket: "public-bucket",
        objectKey: "pisamusic/im-attachments/images/202612/cover.webp",
        usageType: "im-attachment",
        ownerType: "user",
        ownerUserId: "author_1",
        ownerSnapshot: { conversationId: convId, kind: "image", ext: "webp", url: "/uploads/im/cover.webp", width: 1280, height: 720, isOriginal: false },
        platform: "",
        version: "",
        assetType: "im-image",
        hash: "hash_img_1",
        fileName: "cover.webp",
        mimeType: "image/webp",
        fileSize: 204800,
        downloadUrl: "/uploads/im/cover.webp",
      },
      db,
    );
    const m2 = await sendImMessage(
      {
        actorUserId: "author_1",
        conversationId: convId,
        clientMessageId: "c-img-2",
        messageType: "image",
        fileId: imgFileId,
        senderOrigin: "pm",
      },
      db,
    );
    assert.equal(m2.message.messageType, "image");
    assert.equal(m2.message.content, "[图片]");
    const imgPayload = m2.message.payload as ImImageMessagePayload | undefined;
    assert.equal(imgPayload?.fileId, imgFileId);
    assert.equal(imgPayload?.width, 1280);

    const docFileId = "22222222-2222-4222-8222-222222222222";
    await createFileRecord(
      {
        id: docFileId,
        provider: "r2",
        bucket: "public-bucket",
        objectKey: "pisamusic/im-attachments/files/202612/doc.pdf",
        usageType: "im-attachment",
        ownerType: "system",
        ownerUserId: "author_1",
        ownerSnapshot: { conversationId: convId, kind: "file", ext: "pdf", url: "/uploads/im/doc.pdf" },
        platform: "",
        version: "",
        assetType: "im-file",
        hash: "hash_file_1",
        fileName: "说明文档.pdf",
        mimeType: "application/pdf",
        fileSize: 1048576,
        downloadUrl: "/uploads/im/doc.pdf",
      },
      db,
    );
    const m3 = await sendImMessage(
      {
        actorUserId: "author_1",
        conversationId: convId,
        clientMessageId: "c-file-3",
        messageType: "file",
        fileId: docFileId,
        senderOrigin: "admin",
        adminOperatorUsername: "admin_1",
      },
      db,
    );
    assert.equal(m3.message.messageType, "file");
    assert.equal(m3.message.content, "[文件] 说明文档.pdf");
    assert.equal(m3.message.payload?.fileName, "说明文档.pdf");

    await assert.rejects(
      () =>
        sendImMessage(
          {
            actorUserId: "user_1",
            conversationId: convId,
            clientMessageId: "c-steal-file",
            messageType: "image",
            fileId: imgFileId,
            senderOrigin: "pm",
          },
          db,
        ),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );

    assert.equal((await getUserUnreadSummary("user_1", db)).unreadCount, 2);

    await assert.rejects(
      () =>
        moderateImMessage(
          {
            conversationId: convId,
            messageId: m3.message.id,
            action: "hide",
            actorUserId: "user_1",
            isAdmin: false,
            operatorLabel: "user:user_1",
          },
          db,
        ),
      (err: unknown) => err instanceof ImError && err.code === "IM_FORBIDDEN",
    );

    const hideRes = await moderateImMessage(
      {
        conversationId: convId,
        messageId: m3.message.id,
        action: "hide",
        actorUserId: "author_1",
        isAdmin: false,
        operatorLabel: "author:author_1",
      },
      db,
    );
    assert.equal(hideRes.visibility, "hidden");
    assert.equal(hideRes.changed, true);
    assert.equal(hideRes.ownerLastMessage?.seq, 2);
    assert.equal(hideRes.ownerLastMessage?.preview, "[图片]");
    assert.equal(hideRes.authorLastMessage?.seq, 3);

    assert.equal((await getUserUnreadSummary("user_1", db)).unreadCount, 1);
    const userMsgsAfterHide = await listConversationMessages(
      { actorUserId: "user_1", conversationId: convId, includeAdminAudit: false },
      db,
    );
    assert.deepEqual(userMsgsAfterHide.list.map((m) => m.seq), [2, 1]);
    const userConvsAfterHide = await listUserConversations("user_1", {}, db);
    assert.equal(userConvsAfterHide.list[0].lastMessage?.seq, 2);

    const authorMsgsAfterHide = await listConversationMessages(
      { actorUserId: "author_1", conversationId: convId, includeAdminAudit: false },
      db,
    );
    assert.deepEqual(authorMsgsAfterHide.list.map((m) => m.seq), [3, 2, 1]);
    assert.equal(authorMsgsAfterHide.list[0].visibility, "hidden");

    const unhideRes = await moderateImMessage(
      {
        conversationId: convId,
        messageId: m3.message.id,
        action: "unhide",
        actorUserId: null,
        isAdmin: true,
        operatorLabel: "admin:admin_1",
      },
      db,
    );
    assert.equal(unhideRes.visibility, "visible");
    assert.equal((await getUserUnreadSummary("user_1", db)).unreadCount, 2);
    const userConvsAfterUnhide = await listUserConversations("user_1", {}, db);
    assert.equal(userConvsAfterUnhide.list[0].lastMessage?.seq, 3);

    const delRes = await moderateImMessage(
      {
        conversationId: convId,
        messageId: m3.message.id,
        action: "delete",
        actorUserId: null,
        isAdmin: true,
        operatorLabel: "admin:admin_1",
      },
      db,
    );
    assert.equal(delRes.visibility, "deleted");
    assert.equal(delRes.ownerLastMessage?.seq, 2);
    assert.equal(delRes.authorLastMessage?.seq, 2);
    assert.equal((await getUserUnreadSummary("user_1", db)).unreadCount, 1);

    const adminMsgsAfterDel = await listConversationMessages(
      { actorUserId: "author_1", conversationId: convId, includeAdminAudit: true },
      db,
    );
    assert.deepEqual(adminMsgsAfterDel.list.map((m) => m.seq), [2, 1]);
    const adminConvsAfterDel = await listAdminConversations({}, db);
    assert.equal(adminConvsAfterDel.list[0].lastMessage?.seq, 2);

    const rawRow = await db.queryOne<{ visibility: string }>(
      `SELECT visibility FROM im_messages WHERE id = ?`,
      [m3.message.id],
    );
    assert.equal(rawRow?.visibility, "deleted");
    await assert.rejects(
      () =>
        moderateImMessage(
          {
            conversationId: convId,
            messageId: m3.message.id,
            action: "unhide",
            actorUserId: null,
            isAdmin: true,
            operatorLabel: "admin:admin_1",
          },
          db,
        ),
      (err: unknown) => err instanceof ImError && err.code === "IM_NOT_FOUND",
    );

    await markConversationRead({ actorUserId: "user_1", conversationId: convId, throughSeq: 2 }, db);
    assert.equal((await getUserUnreadSummary("user_1", db)).unreadCount, 0);
  } finally {
    await db.close();
  }
});
