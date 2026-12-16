import { randomUUID } from "node:crypto";
import type { DbTransaction } from "./core/types";
import { getAppDb } from "./appDb";
import {
  authorConversationKey,
  type ImConversationType,
  type ImLastMessageSummary,
  type ImMessageType,
  type ImMessageVisibility,
  type ImSenderOrigin,
} from "../services/im/imTypes";

export interface ImConversationRow {
  id: string;
  type: ImConversationType;
  conversation_key: string;
  author_epoch: number | null;
  owner_user_id: string | null;
  author_user_id: string | null;
  last_seq: number;
  last_message_id: string | null;
  last_message_preview: string;
  last_message_type: ImMessageType;
  last_message_at: number;
  created_at: number;
  updated_at: number;
}

export interface ImConversationMemberRow {
  conversation_id: string;
  user_id: string;
  last_read_seq: number;
  unread_count: number;
  unread_version: number;
  joined_at: number;
  updated_at: number;
}

export interface ImMessageRow {
  id: string;
  conversation_id: string;
  seq: number;
  sender_user_id: string;
  client_message_id: string;
  message_type: ImMessageType;
  content: string;
  payload_json: string | null;
  visibility: ImMessageVisibility;
  moderated_by: string | null;
  moderated_at: number;
  sender_origin: ImSenderOrigin;
  admin_operator_id: string | null;
  admin_operator_username: string | null;
  created_at: number;
}

export interface ImUserMuteRow {
  user_id: string;
  muted_until: number | null;
  reason: string;
  updated_by: string;
  created_at: number;
  updated_at: number;
}

function forUpdate(tx: DbTransaction): string {
  return tx.dialect === "mysql" ? " FOR UPDATE" : "";
}

function isUniqueConstraintError(error: unknown): boolean {
  const err = error as { code?: string; errno?: number; message?: string } | null;
  const code = String(err?.code ?? "");
  const msg = String(err?.message ?? "");
  return (
    code === "ER_DUP_ENTRY" ||
    err?.errno === 1062 ||
    code === "SQLITE_CONSTRAINT_UNIQUE" ||
    code === "SQLITE_CONSTRAINT_PRIMARYKEY" ||
    /UNIQUE constraint failed|Duplicate entry/i.test(msg)
  );
}

function mapConversationRow(row: ImConversationRow): ImConversationRow {
  return {
    ...row,
    id: String(row.id),
    type: (row.type || "author") as ImConversationType,
    conversation_key: String(row.conversation_key),
    author_epoch: row.author_epoch == null ? null : Number(row.author_epoch),
    owner_user_id: row.owner_user_id == null ? null : String(row.owner_user_id),
    author_user_id: row.author_user_id == null ? null : String(row.author_user_id),
    last_seq: Number(row.last_seq) || 0,
    last_message_id: row.last_message_id == null ? null : String(row.last_message_id),
    last_message_preview: String(row.last_message_preview ?? ""),
    last_message_type: (row.last_message_type || "text") as ImMessageType,
    last_message_at: Number(row.last_message_at) || 0,
    created_at: Number(row.created_at) || 0,
    updated_at: Number(row.updated_at) || 0,
  };
}

function mapMemberRow(row: ImConversationMemberRow): ImConversationMemberRow {
  return {
    conversation_id: String(row.conversation_id),
    user_id: String(row.user_id),
    last_read_seq: Number(row.last_read_seq) || 0,
    unread_count: Math.max(0, Number(row.unread_count) || 0),
    unread_version: Math.max(1, Number(row.unread_version) || 1),
    joined_at: Number(row.joined_at) || 0,
    updated_at: Number(row.updated_at) || 0,
  };
}

function normalizeVisibility(raw: unknown): ImMessageVisibility {
  if (raw === "hidden" || raw === "deleted") return raw;
  return "visible";
}

function mapMessageRow(row: ImMessageRow): ImMessageRow {
  return {
    id: String(row.id),
    conversation_id: String(row.conversation_id),
    seq: Number(row.seq) || 0,
    sender_user_id: String(row.sender_user_id),
    client_message_id: String(row.client_message_id),
    message_type: (row.message_type || "text") as ImMessageType,
    content: String(row.content ?? ""),
    payload_json: row.payload_json == null ? null : String(row.payload_json),
    visibility: normalizeVisibility(row.visibility),
    moderated_by: row.moderated_by == null ? null : String(row.moderated_by),
    moderated_at: Number(row.moderated_at) || 0,
    sender_origin: (row.sender_origin === "admin" ? "admin" : "pm") as ImSenderOrigin,
    admin_operator_id: row.admin_operator_id == null ? null : String(row.admin_operator_id),
    admin_operator_username: row.admin_operator_username == null ? null : String(row.admin_operator_username),
    created_at: Number(row.created_at) || 0,
  };
}

export async function readConversationById(
  conversationId: string,
  db: DbTransaction = getAppDb(),
): Promise<ImConversationRow | null> {
  const row = await db.queryOne<ImConversationRow>(
    "SELECT * FROM im_conversations WHERE id = ?",
    [conversationId],
  );
  return row ? mapConversationRow(row) : null;
}

export async function lockConversationByIdTx(
  tx: DbTransaction,
  conversationId: string,
): Promise<ImConversationRow | null> {
  const row = await tx.queryOne<ImConversationRow>(
    `SELECT * FROM im_conversations WHERE id = ?${forUpdate(tx)}`,
    [conversationId],
  );
  return row ? mapConversationRow(row) : null;
}

export async function readAuthorConversationByOwner(
  authorEpoch: number,
  ownerUserId: string,
  db: DbTransaction = getAppDb(),
): Promise<ImConversationRow | null> {
  const key = authorConversationKey(authorEpoch, ownerUserId);
  const row = await db.queryOne<ImConversationRow>(
    "SELECT * FROM im_conversations WHERE conversation_key = ?",
    [key],
  );
  return row ? mapConversationRow(row) : null;
}

export async function findOrCreateAuthorConversationTx(
  tx: DbTransaction,
  params: {
    authorEpoch: number;
    ownerUserId: string;
    authorUserId: string;
    now: number;
  },
): Promise<{ conversation: ImConversationRow; created: boolean }> {
  const key = authorConversationKey(params.authorEpoch, params.ownerUserId);
  const existing = await tx.queryOne<ImConversationRow>(
    `SELECT * FROM im_conversations WHERE conversation_key = ?${forUpdate(tx)}`,
    [key],
  );
  if (existing) {
    return { conversation: mapConversationRow(existing), created: false };
  }

  const id = randomUUID().replace(/-/g, "");
  try {
    await tx.execute(
      `INSERT INTO im_conversations
       (id, type, conversation_key, author_epoch, owner_user_id, author_user_id,
        last_seq, last_message_id, last_message_preview, last_message_type, last_message_at, created_at, updated_at)
       VALUES (?, 'author', ?, ?, ?, ?, 0, NULL, '', 'text', 0, ?, ?)`,
      [
        id,
        key,
        params.authorEpoch,
        params.ownerUserId,
        params.authorUserId,
        params.now,
        params.now,
      ],
    );
  } catch (error) {
    if (!isUniqueConstraintError(error)) throw error;
    const raced = await tx.queryOne<ImConversationRow>(
      `SELECT * FROM im_conversations WHERE conversation_key = ?${forUpdate(tx)}`,
      [key],
    );
    if (!raced) throw error;
    return { conversation: mapConversationRow(raced), created: false };
  }

  const memberIds = [params.ownerUserId, params.authorUserId].sort();
  const insertMemberSql = tx.dialect === "mysql"
    ? `INSERT IGNORE INTO im_conversation_members
       (conversation_id, user_id, last_read_seq, unread_count, unread_version, joined_at, updated_at)
       VALUES (?, ?, 0, 0, 1, ?, ?)`
    : `INSERT OR IGNORE INTO im_conversation_members
       (conversation_id, user_id, last_read_seq, unread_count, unread_version, joined_at, updated_at)
       VALUES (?, ?, 0, 0, 1, ?, ?)`;

  for (const uid of memberIds) {
    await tx.execute(insertMemberSql, [id, uid, params.now, params.now]);
  }

  const created = await tx.queryOne<ImConversationRow>(
    "SELECT * FROM im_conversations WHERE id = ?",
    [id],
  );
  if (!created) throw new Error("创建会话失败");
  return { conversation: mapConversationRow(created), created: true };
}

export async function readConversationMembers(
  conversationId: string,
  db: DbTransaction = getAppDb(),
): Promise<ImConversationMemberRow[]> {
  const rows = await db.query<ImConversationMemberRow>(
    "SELECT * FROM im_conversation_members WHERE conversation_id = ? ORDER BY user_id ASC",
    [conversationId],
  );
  return rows.map(mapMemberRow);
}

export async function lockConversationMembersTx(
  tx: DbTransaction,
  conversationId: string,
): Promise<ImConversationMemberRow[]> {
  const rows = await tx.query<ImConversationMemberRow>(
    `SELECT * FROM im_conversation_members WHERE conversation_id = ? ORDER BY user_id ASC${forUpdate(tx)}`,
    [conversationId],
  );
  return rows.map(mapMemberRow);
}

export async function readMembersByConversationIds(
  conversationIds: readonly string[],
  db: DbTransaction = getAppDb(),
): Promise<Map<string, ImConversationMemberRow[]>> {
  const unique = [...new Set(conversationIds.filter(Boolean))];
  const map = new Map<string, ImConversationMemberRow[]>();
  if (!unique.length) return map;
  const rows = await db.query<ImConversationMemberRow>(
    `SELECT * FROM im_conversation_members
     WHERE conversation_id IN (${unique.map(() => "?").join(",")})
     ORDER BY conversation_id ASC, user_id ASC`,
    unique,
  );
  for (const row of rows) {
    const mapped = mapMemberRow(row);
    const list = map.get(mapped.conversation_id) ?? [];
    list.push(mapped);
    map.set(mapped.conversation_id, list);
  }
  return map;
}

export async function listUserArchivedConversationsPage(
  params: {
    userId: string;
    currentAuthorEpoch: number;
    currentAuthorUserId: string | null;
    offset: number;
    limit: number;
  },
  db: DbTransaction = getAppDb(),
): Promise<{ rows: ImConversationRow[]; total: number }> {
  const where = `
    c.type = 'author'
    AND m.user_id = ?
    AND (c.owner_user_id = ? OR (c.author_user_id = ? AND c.last_seq > 0))
    AND (c.author_epoch <> ? OR c.author_user_id <> ?)
  `;
  const bind: (string | number)[] = [
    params.userId,
    params.userId,
    params.userId,
    params.currentAuthorEpoch,
    params.currentAuthorUserId ?? "",
  ];
  const countRow = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total
     FROM im_conversations c
     JOIN im_conversation_members m ON m.conversation_id = c.id
     WHERE ${where}`,
    bind,
  );
  const rows = await db.query<ImConversationRow>(
    `SELECT c.*
     FROM im_conversations c
     JOIN im_conversation_members m ON m.conversation_id = c.id
     WHERE ${where}
     ORDER BY c.last_message_at DESC, c.id DESC
     LIMIT ? OFFSET ?`,
    [...bind, params.limit, params.offset],
  );
  return {
    rows: rows.map(mapConversationRow),
    total: Number(countRow?.total) || 0,
  };
}

export async function listAuthorConversationsPage(
  params: {
    authorUserId: string;
    authorEpoch: number;
    archived: boolean;
    keyword?: string;
    onlyUnread?: boolean;
    onlyMuted?: boolean;
    onlyOnlineUserIds?: readonly string[] | null;
    now?: number;
    offset: number;
    limit: number;
  },
  db: DbTransaction = getAppDb(),
): Promise<{ rows: ImConversationRow[]; total: number }> {
  const conditions: string[] = [
    "c.type = 'author'",
    "m.user_id = ?",
    "c.author_user_id = ?",
    "c.last_seq > 0",
  ];
  const bind: (string | number)[] = [params.authorUserId, params.authorUserId];

  if (params.archived) {
    conditions.push("c.author_epoch <> ?");
    bind.push(params.authorEpoch);
  } else {
    conditions.push("c.author_epoch = ?");
    bind.push(params.authorEpoch);
  }

  if (params.onlyUnread) {
    conditions.push("m.unread_count > 0");
  }

  if (params.onlyMuted) {
    const now = params.now ?? Date.now();
    conditions.push(
      "EXISTS (SELECT 1 FROM im_user_mutes mu WHERE mu.user_id = c.owner_user_id AND (mu.muted_until IS NULL OR mu.muted_until > ?))",
    );
    bind.push(now);
  }

  if (params.onlyOnlineUserIds !== undefined && params.onlyOnlineUserIds !== null) {
    if (params.onlyOnlineUserIds.length === 0) {
      return { rows: [], total: 0 };
    }
    conditions.push(`c.owner_user_id IN (${params.onlyOnlineUserIds.map(() => "?").join(",")})`);
    bind.push(...params.onlyOnlineUserIds);
  }

  const kw = params.keyword?.trim();
  if (kw) {
    const like = `%${kw}%`;
    conditions.push("(c.owner_user_id LIKE ? OR u.username LIKE ? OR u.display_name LIKE ?)");
    bind.push(like, like, like);
  }

  const joinUsers = kw ? "LEFT JOIN users u ON u.id = c.owner_user_id" : "";
  const whereSql = conditions.join(" AND ");

  const countRow = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total
     FROM im_conversations c
     JOIN im_conversation_members m ON m.conversation_id = c.id
     ${joinUsers}
     WHERE ${whereSql}`,
    bind,
  );

  const rows = await db.query<ImConversationRow>(
    `SELECT c.*
     FROM im_conversations c
     JOIN im_conversation_members m ON m.conversation_id = c.id
     ${joinUsers}
     WHERE ${whereSql}
     ORDER BY c.last_message_at DESC, c.id DESC
     LIMIT ? OFFSET ?`,
    [...bind, params.limit, params.offset],
  );

  return {
    rows: rows.map(mapConversationRow),
    total: Number(countRow?.total) || 0,
  };
}

export async function findMessageByIdempotencyTx(
  tx: DbTransaction,
  conversationId: string,
  senderUserId: string,
  clientMessageId: string,
): Promise<ImMessageRow | null> {
  const row = await tx.queryOne<ImMessageRow>(
    `SELECT * FROM im_messages
     WHERE conversation_id = ? AND sender_user_id = ? AND client_message_id = ?`,
    [conversationId, senderUserId, clientMessageId],
  );
  return row ? mapMessageRow(row) : null;
}

export async function countUserMessagesSinceTx(
  tx: DbTransaction,
  senderUserId: string,
  sinceMs: number,
): Promise<number> {
  const row = await tx.queryOne<{ total: number }>(
    "SELECT COUNT(*) AS total FROM im_messages WHERE sender_user_id = ? AND created_at >= ?",
    [senderUserId, sinceMs],
  );
  return Number(row?.total) || 0;
}

export async function insertMessageAndUpdateConversationTx(
  tx: DbTransaction,
  params: {
    conversationId: string;
    nextSeq: number;
    senderUserId: string;
    recipientUserId: string;
    clientMessageId: string;
    messageType: ImMessageType;
    content: string;
    payloadJson: string | null;
    preview: string;
    senderOrigin: ImSenderOrigin;
    adminOperatorId: string | null;
    adminOperatorUsername: string | null;
    now: number;
  },
): Promise<{
  message: ImMessageRow;
  recipientUnreadCount: number;
  recipientUnreadVersion: number;
}> {
  const messageId = randomUUID().replace(/-/g, "");
  await tx.execute(
    `INSERT INTO im_messages
     (id, conversation_id, seq, sender_user_id, client_message_id, message_type,
      content, payload_json, visibility, moderated_by, moderated_at,
      sender_origin, admin_operator_id, admin_operator_username, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'visible', NULL, 0, ?, ?, ?, ?)`,
    [
      messageId,
      params.conversationId,
      params.nextSeq,
      params.senderUserId,
      params.clientMessageId,
      params.messageType,
      params.content,
      params.payloadJson,
      params.senderOrigin,
      params.adminOperatorId,
      params.adminOperatorUsername,
      params.now,
    ],
  );

  await tx.execute(
    `UPDATE im_conversations
     SET last_seq = ?, last_message_id = ?, last_message_preview = ?,
         last_message_type = ?, last_message_at = ?, updated_at = ?
     WHERE id = ?`,
    [
      params.nextSeq,
      messageId,
      params.preview,
      params.messageType,
      params.now,
      params.now,
      params.conversationId,
    ],
  );

  await tx.execute(
    `UPDATE im_conversation_members
     SET unread_count = unread_count + 1, unread_version = unread_version + 1, updated_at = ?
     WHERE conversation_id = ? AND user_id = ?`,
    [params.now, params.conversationId, params.recipientUserId],
  );

  const recipientMember = await tx.queryOne<ImConversationMemberRow>(
    "SELECT * FROM im_conversation_members WHERE conversation_id = ? AND user_id = ?",
    [params.conversationId, params.recipientUserId],
  );

  const inserted: ImMessageRow = {
    id: messageId,
    conversation_id: params.conversationId,
    seq: params.nextSeq,
    sender_user_id: params.senderUserId,
    client_message_id: params.clientMessageId,
    message_type: params.messageType,
    content: params.content,
    payload_json: params.payloadJson,
    visibility: "visible",
    moderated_by: null,
    moderated_at: 0,
    sender_origin: params.senderOrigin,
    admin_operator_id: params.adminOperatorId,
    admin_operator_username: params.adminOperatorUsername,
    created_at: params.now,
  };

  return {
    message: inserted,
    recipientUnreadCount: Number(recipientMember?.unread_count) || 0,
    recipientUnreadVersion: Number(recipientMember?.unread_version) || 1,
  };
}

function visibilitySqlCondition(includeHidden: boolean): string {
  return includeHidden ? "visibility <> 'deleted'" : "visibility = 'visible'";
}

export async function readMessageByIdTx(
  tx: DbTransaction,
  conversationId: string,
  messageId: string,
): Promise<ImMessageRow | null> {
  const row = await tx.queryOne<ImMessageRow>(
    `SELECT * FROM im_messages WHERE id = ? AND conversation_id = ?${forUpdate(tx)}`,
    [messageId, conversationId],
  );
  return row ? mapMessageRow(row) : null;
}

export function buildMessagePreview(messageType: ImMessageType, content: string): string {
  const clean = String(content ?? "").replace(/\s*\n+\s*/g, " ").trim();
  if (clean) return [...clean].slice(0, 120).join("");
  if (messageType === "image") return "[图片]";
  if (messageType === "file") return "[文件]";
  return `[${messageType}]`;
}

export async function readLatestMessageForScopeTx(
  tx: DbTransaction,
  conversationId: string,
  includeHidden: boolean,
): Promise<ImMessageRow | null> {
  const row = await tx.queryOne<ImMessageRow>(
    `SELECT * FROM im_messages
     WHERE conversation_id = ? AND ${visibilitySqlCondition(includeHidden)}
     ORDER BY seq DESC
     LIMIT 1`,
    [conversationId],
  );
  return row ? mapMessageRow(row) : null;
}

export async function readLatestVisibleMessageByConversationIds(
  conversationIds: readonly string[],
  includeHidden: boolean,
  db: DbTransaction = getAppDb(),
): Promise<Map<string, ImLastMessageSummary | null>> {
  const unique = [...new Set(conversationIds.filter(Boolean))];
  const map = new Map<string, ImLastMessageSummary | null>();
  if (!unique.length) return map;
  const vis = visibilitySqlCondition(includeHidden);
  // 逐会话取最新可见消息（分页默认 <= 20 条，索引走 ux_im_messages_conv_seq）
  await Promise.all(
    unique.map(async (cid) => {
      const row = await db.queryOne<ImMessageRow>(
        `SELECT * FROM im_messages
         WHERE conversation_id = ? AND ${vis}
         ORDER BY seq DESC
         LIMIT 1`,
        [cid],
      );
      if (!row) {
        map.set(cid, null);
      } else {
        const mapped = mapMessageRow(row);
        map.set(cid, {
          seq: mapped.seq,
          type: mapped.message_type,
          preview: buildMessagePreview(mapped.message_type, mapped.content),
          createdAt: mapped.created_at,
        });
      }
    }),
  );
  return map;
}

export async function updateMessageVisibilityAndSyncTx(
  tx: DbTransaction,
  params: {
    conversation: ImConversationRow;
    message: ImMessageRow;
    nextVisibility: ImMessageVisibility;
    moderatedBy: string;
    now: number;
  },
): Promise<{
  updatedMessage: ImMessageRow;
  authorLastMessage: ImLastMessageSummary | null;
  ownerLastMessage: ImLastMessageSummary | null;
  unreadChangedUserIds: string[];
}> {
  await tx.execute(
    `UPDATE im_messages
     SET visibility = ?, moderated_by = ?, moderated_at = ?
     WHERE id = ? AND conversation_id = ?`,
    [params.nextVisibility, params.moderatedBy, params.now, params.message.id, params.conversation.id],
  );

  const updatedMessage: ImMessageRow = {
    ...params.message,
    visibility: params.nextVisibility,
    moderated_by: params.moderatedBy,
    moderated_at: params.now,
  };

  // 重算作者/Admin 视角最新非删除消息，并写回 im_conversations 冗余摘要
  const latestForAuthor = await readLatestMessageForScopeTx(tx, params.conversation.id, true);
  const latestForOwner = await readLatestMessageForScopeTx(tx, params.conversation.id, false);

  const authorLastMessage: ImLastMessageSummary | null = latestForAuthor
    ? {
        seq: latestForAuthor.seq,
        type: latestForAuthor.message_type,
        preview: buildMessagePreview(latestForAuthor.message_type, latestForAuthor.content),
        createdAt: latestForAuthor.created_at,
      }
    : null;

  const ownerLastMessage: ImLastMessageSummary | null = latestForOwner
    ? {
        seq: latestForOwner.seq,
        type: latestForOwner.message_type,
        preview: buildMessagePreview(latestForOwner.message_type, latestForOwner.content),
        createdAt: latestForOwner.created_at,
      }
    : null;

  await tx.execute(
    `UPDATE im_conversations
     SET last_message_id = ?, last_message_preview = ?, last_message_type = ?,
         last_message_at = ?, updated_at = ?
     WHERE id = ?`,
    [
      latestForAuthor?.id ?? null,
      authorLastMessage?.preview ?? "",
      latestForAuthor?.message_type ?? "text",
      latestForAuthor?.created_at ?? 0,
      params.now,
      params.conversation.id,
    ],
  );

  // 重算双方成员未读数（普通用户仅计 visible，作者计 visible + hidden）
  const members = await lockConversationMembersTx(tx, params.conversation.id);
  const unreadChangedUserIds: string[] = [];
  for (const member of members) {
    const isAuthorMember = member.user_id === params.conversation.author_user_id;
    const vis = visibilitySqlCondition(isAuthorMember);
    const remainRow = await tx.queryOne<{ total: number }>(
      `SELECT COUNT(*) AS total FROM im_messages
       WHERE conversation_id = ? AND seq > ? AND sender_user_id <> ? AND ${vis}`,
      [params.conversation.id, member.last_read_seq, member.user_id],
    );
    const nextUnread = Math.max(0, Number(remainRow?.total) || 0);
    if (nextUnread !== member.unread_count) {
      await tx.execute(
        `UPDATE im_conversation_members
         SET unread_count = ?, unread_version = unread_version + 1, updated_at = ?
         WHERE conversation_id = ? AND user_id = ?`,
        [nextUnread, params.now, params.conversation.id, member.user_id],
      );
      unreadChangedUserIds.push(member.user_id);
    }
  }

  return {
    updatedMessage,
    authorLastMessage,
    ownerLastMessage,
    unreadChangedUserIds,
  };
}

export async function listMessagesSnapshotPage(
  params: {
    conversationId: string;
    snapshotSeq: number;
    offset: number;
    limit: number;
    includeHidden?: boolean;
  },
  db: DbTransaction = getAppDb(),
): Promise<{ rows: ImMessageRow[]; total: number }> {
  const vis = visibilitySqlCondition(Boolean(params.includeHidden));
  const countRow = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM im_messages WHERE conversation_id = ? AND seq <= ? AND ${vis}`,
    [params.conversationId, params.snapshotSeq],
  );
  const rows = await db.query<ImMessageRow>(
    `SELECT * FROM im_messages
     WHERE conversation_id = ? AND seq <= ? AND ${vis}
     ORDER BY seq DESC
     LIMIT ? OFFSET ?`,
    [params.conversationId, params.snapshotSeq, params.limit, params.offset],
  );
  return {
    rows: rows.map(mapMessageRow),
    total: Number(countRow?.total) || 0,
  };
}

export async function listMessagesAfterSeqPage(
  params: {
    conversationId: string;
    afterSeq: number;
    snapshotSeq: number;
    offset: number;
    limit: number;
    includeHidden?: boolean;
  },
  db: DbTransaction = getAppDb(),
): Promise<{ rows: ImMessageRow[]; total: number }> {
  const vis = visibilitySqlCondition(Boolean(params.includeHidden));
  const countRow = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM im_messages WHERE conversation_id = ? AND seq > ? AND seq <= ? AND ${vis}`,
    [params.conversationId, params.afterSeq, params.snapshotSeq],
  );
  const rows = await db.query<ImMessageRow>(
    `SELECT * FROM im_messages
     WHERE conversation_id = ? AND seq > ? AND seq <= ? AND ${vis}
     ORDER BY seq ASC
     LIMIT ? OFFSET ?`,
    [params.conversationId, params.afterSeq, params.snapshotSeq, params.limit, params.offset],
  );
  return {
    rows: rows.map(mapMessageRow),
    total: Number(countRow?.total) || 0,
  };
}

export async function markMemberReadThroughTx(
  tx: DbTransaction,
  params: {
    conversationId: string;
    userId: string;
    lastSeq: number;
    throughSeq: number;
    includeHidden?: boolean;
    now: number;
  },
): Promise<{
  lastReadSeq: number;
  unreadCount: number;
  unreadVersion: number;
  changed: boolean;
}> {
  const members = await lockConversationMembersTx(tx, params.conversationId);
  const self = members.find((m) => m.user_id === params.userId);
  if (!self) {
    throw new Error("成员不存在");
  }
  const clamped = Math.max(0, Math.min(params.lastSeq, Math.trunc(params.throughSeq)));
  const nextReadSeq = Math.max(self.last_read_seq, clamped);
  if (nextReadSeq === self.last_read_seq) {
    return {
      lastReadSeq: self.last_read_seq,
      unreadCount: self.unread_count,
      unreadVersion: self.unread_version,
      changed: false,
    };
  }

  // 直接按权威消息表重算该用户未读（seq > nextReadSeq 且由对方发送且对该用户可见）
  const vis = visibilitySqlCondition(Boolean(params.includeHidden));
  const remainRow = await tx.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM im_messages
     WHERE conversation_id = ? AND seq > ? AND sender_user_id <> ? AND ${vis}`,
    [params.conversationId, nextReadSeq, params.userId],
  );
  const nextUnread = Math.max(0, Number(remainRow?.total) || 0);
  const nextVersion = self.unread_version + 1;

  await tx.execute(
    `UPDATE im_conversation_members
     SET last_read_seq = ?, unread_count = ?, unread_version = ?, updated_at = ?
     WHERE conversation_id = ? AND user_id = ?`,
    [nextReadSeq, nextUnread, nextVersion, params.now, params.conversationId, params.userId],
  );

  return {
    lastReadSeq: nextReadSeq,
    unreadCount: nextUnread,
    unreadVersion: nextVersion,
    changed: true,
  };
}

export async function readUserUnreadTotals(
  params: {
    userId: string;
    currentAuthorEpoch: number;
    currentAuthorUserId: string | null;
  },
  db: DbTransaction = getAppDb(),
): Promise<{
  unreadCount: number;
  activeUnreadCount: number;
  archivedUnreadCount: number;
  unreadVersion: number;
}> {
  const rows = await db.query<{
    unread_count: number;
    unread_version: number;
    author_epoch: number | null;
    author_user_id: string | null;
    type: string;
  }>(
    `SELECT m.unread_count, m.unread_version, c.author_epoch, c.author_user_id, c.type
     FROM im_conversation_members m
     JOIN im_conversations c ON c.id = m.conversation_id
     WHERE m.user_id = ?`,
    [params.userId],
  );

  let activeUnreadCount = 0;
  let archivedUnreadCount = 0;
  let unreadVersion = 0;

  for (const row of rows) {
    const unread = Math.max(0, Number(row.unread_count) || 0);
    unreadVersion += Math.max(0, Number(row.unread_version) || 0);
    const isActive =
      row.type === "author" &&
      params.currentAuthorEpoch > 0 &&
      params.currentAuthorUserId !== null &&
      Number(row.author_epoch) === params.currentAuthorEpoch &&
      String(row.author_user_id ?? "") === params.currentAuthorUserId;
    if (isActive) {
      activeUnreadCount += unread;
    } else {
      archivedUnreadCount += unread;
    }
  }

  return {
    unreadCount: activeUnreadCount + archivedUnreadCount,
    activeUnreadCount,
    archivedUnreadCount,
    unreadVersion,
  };
}

export async function upsertUserMuteRow(
  params: {
    userId: string;
    mutedUntil: number | null;
    reason: string;
    updatedBy: string;
    now: number;
  },
  db: DbTransaction = getAppDb(),
): Promise<ImUserMuteRow> {
  const existing = await db.queryOne<ImUserMuteRow>(
    "SELECT * FROM im_user_mutes WHERE user_id = ?",
    [params.userId],
  );
  if (existing) {
    await db.execute(
      `UPDATE im_user_mutes
       SET muted_until = ?, reason = ?, updated_by = ?, updated_at = ?
       WHERE user_id = ?`,
      [params.mutedUntil, params.reason, params.updatedBy, params.now, params.userId],
    );
    return {
      user_id: params.userId,
      muted_until: params.mutedUntil,
      reason: params.reason,
      updated_by: params.updatedBy,
      created_at: Number(existing.created_at) || params.now,
      updated_at: params.now,
    };
  }
  await db.execute(
    `INSERT INTO im_user_mutes (user_id, muted_until, reason, updated_by, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?)`,
    [params.userId, params.mutedUntil, params.reason, params.updatedBy, params.now, params.now],
  );
  return {
    user_id: params.userId,
    muted_until: params.mutedUntil,
    reason: params.reason,
    updated_by: params.updatedBy,
    created_at: params.now,
    updated_at: params.now,
  };
}

export async function deleteUserMuteRow(
  userId: string,
  db: DbTransaction = getAppDb(),
): Promise<boolean> {
  const result = await db.execute("DELETE FROM im_user_mutes WHERE user_id = ?", [userId]);
  return result.affectedRows > 0;
}

export async function readActiveMutesByUserIds(
  userIds: readonly string[],
  now = Date.now(),
  db: DbTransaction = getAppDb(),
): Promise<Map<string, ImUserMuteRow>> {
  const unique = [...new Set(userIds.filter(Boolean))];
  const map = new Map<string, ImUserMuteRow>();
  if (!unique.length) return map;
  const rows = await db.query<ImUserMuteRow>(
    `SELECT * FROM im_user_mutes
     WHERE user_id IN (${unique.map(() => "?").join(",")})
       AND (muted_until IS NULL OR muted_until > ?)`,
    [...unique, now],
  );
  for (const row of rows) {
    map.set(String(row.user_id), {
      user_id: String(row.user_id),
      muted_until: row.muted_until == null ? null : Number(row.muted_until),
      reason: String(row.reason ?? ""),
      updated_by: String(row.updated_by ?? ""),
      created_at: Number(row.created_at) || 0,
      updated_at: Number(row.updated_at) || 0,
    });
  }
  return map;
}

export async function listUserMutesPage(
  params: {
    keyword?: string;
    activeOnly?: boolean;
    now?: number;
    offset: number;
    limit: number;
  },
  db: DbTransaction = getAppDb(),
): Promise<{ rows: ImUserMuteRow[]; total: number }> {
  const conditions: string[] = [];
  const bind: (string | number)[] = [];
  if (params.activeOnly !== false) {
    const now = params.now ?? Date.now();
    conditions.push("(m.muted_until IS NULL OR m.muted_until > ?)");
    bind.push(now);
  }
  const kw = params.keyword?.trim();
  if (kw) {
    const like = `%${kw}%`;
    conditions.push("(m.user_id LIKE ? OR u.username LIKE ? OR u.display_name LIKE ?)");
    bind.push(like, like, like);
  }
  const joinUsers = kw ? "LEFT JOIN users u ON u.id = m.user_id" : "";
  const whereSql = conditions.length ? `WHERE ${conditions.join(" AND ")}` : "";

  const countRow = await db.queryOne<{ total: number }>(
    `SELECT COUNT(*) AS total FROM im_user_mutes m ${joinUsers} ${whereSql}`,
    bind,
  );
  const rows = await db.query<ImUserMuteRow>(
    `SELECT m.* FROM im_user_mutes m ${joinUsers} ${whereSql}
     ORDER BY m.updated_at DESC, m.user_id ASC
     LIMIT ? OFFSET ?`,
    [...bind, params.limit, params.offset],
  );
  return {
    rows: rows.map((row) => ({
      user_id: String(row.user_id),
      muted_until: row.muted_until == null ? null : Number(row.muted_until),
      reason: String(row.reason ?? ""),
      updated_by: String(row.updated_by ?? ""),
      created_at: Number(row.created_at) || 0,
      updated_at: Number(row.updated_at) || 0,
    })),
    total: Number(countRow?.total) || 0,
  };
}
