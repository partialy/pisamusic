import type { SchemaColumn, SchemaTable } from "./types";

const q = (name: string) => "`" + name + "`";

const varchar = (
  name: string,
  length: number,
  options: { nullable?: boolean; default?: string } = {},
): SchemaColumn => ({
  name,
  type: `VARCHAR(${length})`,
  sqliteType: "TEXT",
  nullable: Boolean(options.nullable),
  ...(options.default !== undefined ? { default: options.default } : {}),
});

const longtext = (name: string, options: { nullable?: boolean; default?: string } = {}): SchemaColumn => ({
  name,
  type: "LONGTEXT",
  sqliteType: "TEXT",
  nullable: Boolean(options.nullable),
  ...(options.default !== undefined ? { default: options.default } : {}),
});

const bigint = (
  name: string,
  options: { nullable?: boolean; default?: string } = {},
): SchemaColumn => ({
  name,
  type: "BIGINT",
  sqliteType: "INTEGER",
  nullable: Boolean(options.nullable),
  ...(options.default !== undefined ? { default: options.default } : {}),
});

function mysqlColDef(col: SchemaColumn): string {
  const parts = [q(col.name), col.type, col.nullable ? "NULL" : "NOT NULL"];
  if (col.default !== undefined) parts.push(`DEFAULT ${col.default}`);
  return parts.join(" ");
}

function sqliteColDef(col: SchemaColumn): string {
  const parts = [col.name, col.sqliteType ?? "TEXT", col.nullable ? "" : "NOT NULL"].filter(Boolean);
  if (col.default !== undefined) parts.push(`DEFAULT ${col.default}`);
  return parts.join(" ");
}

function buildMysqlCreate(
  name: string,
  columns: readonly SchemaColumn[],
  primaryKey: readonly string[],
  extraKeys: readonly string[],
): string {
  return (
    `CREATE TABLE ${q(name)} (` +
    [
      ...columns.map(mysqlColDef),
      `PRIMARY KEY (${primaryKey.map(q).join(", ")})`,
      ...extraKeys,
    ].join(", ") +
    `) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC`
  );
}

function buildSqliteCreate(
  name: string,
  columns: readonly SchemaColumn[],
  primaryKey: readonly string[],
  indexes: readonly string[],
): string {
  const createTable =
    `CREATE TABLE IF NOT EXISTS ${name} (` +
    [...columns.map(sqliteColDef), `PRIMARY KEY (${primaryKey.join(", ")})`].join(", ") +
    `);`;
  return [createTable, ...indexes].join("\n");
}

// 1. im_settings（权威单行配置，支持事务串行锁与并发版本校验）
const imSettingsColsV45: readonly SchemaColumn[] = [
  bigint("id"),
  bigint("enabled", { default: "0" }),
  varchar("author_user_id", 191, { nullable: true, default: "NULL" }),
  bigint("config_revision", { default: "1" }),
  bigint("author_epoch", { default: "0" }),
  bigint("profile_revision", { default: "1" }),
  varchar("official_nickname_override", 191, { nullable: true, default: "NULL" }),
  varchar("official_avatar_file_id", 191, { nullable: true, default: "NULL" }),
  bigint("auto_release_enabled", { default: "1" }),
  bigint("release_delay_seconds", { default: "120" }),
  bigint("max_text_length", { default: "2000" }),
  bigint("send_per_minute", { default: "20" }),
  varchar("updated_by", 191, { default: "''" }),
  bigint("updated_at", { default: "0" }),
];

export const imSettingsV46ExtraCols: readonly SchemaColumn[] = [
  bigint("author_persistent_ws_enabled", { default: "0" }),
  bigint("system_notification_enabled", { default: "1" }),
  varchar("system_notification_style", 32, { default: "'heads_up'" }),
  bigint("system_notification_badge_enabled", { default: "1" }),
  bigint("system_notification_hide_content", { default: "0" }),
];

export const imSettingsV47ExtraCols: readonly SchemaColumn[] = [
  bigint("image_max_size_bytes", { default: "10485760" }),
  bigint("file_max_size_bytes", { default: "1073741824" }),
  varchar("attachment_filter_mode", 16, { default: "'blacklist'" }),
  longtext("attachment_filter_types_json", { nullable: true, default: "NULL" }),
];

const imSettingsColsV46: readonly SchemaColumn[] = [
  ...imSettingsColsV45,
  ...imSettingsV46ExtraCols,
];

const imSettingsCols: readonly SchemaColumn[] = [
  ...imSettingsColsV46,
  ...imSettingsV47ExtraCols,
];

export const imSettingsTableV45: SchemaTable = {
  name: "im_settings",
  columns: imSettingsColsV45,
  primaryKey: ["id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_settings", imSettingsColsV45, ["id"], []),
};

export const imSettingsTableV46: SchemaTable = {
  name: "im_settings",
  columns: imSettingsColsV46,
  primaryKey: ["id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_settings", imSettingsColsV46, ["id"], []),
};

export const imSettingsTable: SchemaTable = {
  name: "im_settings",
  columns: imSettingsCols,
  primaryKey: ["id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_settings", imSettingsCols, ["id"], []),
};

// 2. im_author_channel_profiles（按 epoch 持久化官方资料快照，供作者换绑后的只读归档展示）
const imAuthorChannelProfilesCols: readonly SchemaColumn[] = [
  bigint("author_epoch"),
  varchar("author_user_id", 191),
  varchar("display_name", 191),
  varchar("avatar_file_id", 191, { nullable: true, default: "NULL" }),
  varchar("avatar_url", 512, { default: "''" }),
  bigint("profile_revision", { default: "1" }),
  bigint("archived_at", { default: "0" }),
  bigint("created_at"),
  bigint("updated_at"),
];

export const imAuthorChannelProfilesTable: SchemaTable = {
  name: "im_author_channel_profiles",
  columns: imAuthorChannelProfilesCols,
  primaryKey: ["author_epoch"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_author_channel_profiles", imAuthorChannelProfilesCols, ["author_epoch"], [
    `KEY ${q("idx_im_channel_profile_author")} (${q("author_user_id")})`,
  ]),
};

// 3. im_conversations（通用会话模型：V1 仅开放 author，预留 direct_friend/system/ai）
const imConversationsCols: readonly SchemaColumn[] = [
  varchar("id", 64),
  varchar("type", 32, { default: "'author'" }),
  varchar("conversation_key", 191),
  bigint("author_epoch", { nullable: true, default: "NULL" }),
  varchar("owner_user_id", 191, { nullable: true, default: "NULL" }),
  varchar("author_user_id", 191, { nullable: true, default: "NULL" }),
  bigint("last_seq", { default: "0" }),
  varchar("last_message_id", 64, { nullable: true, default: "NULL" }),
  varchar("last_message_preview", 512, { default: "''" }),
  varchar("last_message_type", 32, { default: "'text'" }),
  bigint("last_message_at", { default: "0" }),
  bigint("created_at"),
  bigint("updated_at"),
];

export const imConversationsTable: SchemaTable = {
  name: "im_conversations",
  columns: imConversationsCols,
  primaryKey: ["id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_conversations", imConversationsCols, ["id"], [
    `UNIQUE KEY ${q("ux_im_conversations_key")} (${q("conversation_key")})`,
    `UNIQUE KEY ${q("ux_im_conversations_author_owner")} (${q("type")}, ${q("author_epoch")}, ${q("owner_user_id")})`,
    `KEY ${q("idx_im_conversations_author_sort")} (${q("type")}, ${q("author_epoch")}, ${q("author_user_id")}, ${q("last_message_at")}, ${q("id")})`,
    `KEY ${q("idx_im_conversations_owner_sort")} (${q("type")}, ${q("owner_user_id")}, ${q("last_message_at")}, ${q("id")})`,
  ]),
};

// 4. im_conversation_members（成员与读游标/派生未读）
const imConversationMembersCols: readonly SchemaColumn[] = [
  varchar("conversation_id", 64),
  varchar("user_id", 191),
  bigint("last_read_seq", { default: "0" }),
  bigint("unread_count", { default: "0" }),
  bigint("unread_version", { default: "1" }),
  bigint("joined_at"),
  bigint("updated_at"),
];

export const imConversationMembersTable: SchemaTable = {
  name: "im_conversation_members",
  columns: imConversationMembersCols,
  primaryKey: ["conversation_id", "user_id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_conversation_members", imConversationMembersCols, ["conversation_id", "user_id"], [
    `KEY ${q("idx_im_members_user_conv")} (${q("user_id")}, ${q("conversation_id")})`,
    `KEY ${q("idx_im_members_user_unread")} (${q("user_id")}, ${q("unread_count")})`,
  ]),
};

// 5. im_messages（每会话单调 seq + client_message_id 幂等 + 可扩展结构化载荷 + 隐藏/逻辑删除）
const imMessagesColsV46: readonly SchemaColumn[] = [
  varchar("id", 64),
  varchar("conversation_id", 64),
  bigint("seq"),
  varchar("sender_user_id", 191),
  varchar("client_message_id", 64),
  varchar("message_type", 32, { default: "'text'" }),
  longtext("content"),
  varchar("sender_origin", 16, { default: "'pm'" }),
  varchar("admin_operator_id", 191, { nullable: true, default: "NULL" }),
  varchar("admin_operator_username", 191, { nullable: true, default: "NULL" }),
  bigint("created_at"),
];

export const imMessagesV47ExtraCols: readonly SchemaColumn[] = [
  longtext("payload_json", { nullable: true, default: "NULL" }),
  varchar("visibility", 16, { default: "'visible'" }),
  varchar("moderated_by", 191, { nullable: true, default: "NULL" }),
  bigint("moderated_at", { default: "0" }),
];

const imMessagesCols: readonly SchemaColumn[] = [
  ...imMessagesColsV46,
  ...imMessagesV47ExtraCols,
];

const imMessagesKeys: readonly string[] = [
  `UNIQUE KEY ${q("ux_im_messages_conv_seq")} (${q("conversation_id")}, ${q("seq")})`,
  `UNIQUE KEY ${q("ux_im_messages_idempotency")} (${q("conversation_id")}, ${q("sender_user_id")}, ${q("client_message_id")})`,
  `KEY ${q("idx_im_messages_sender_created")} (${q("sender_user_id")}, ${q("created_at")})`,
];

export const imMessagesTableV46: SchemaTable = {
  name: "im_messages",
  columns: imMessagesColsV46,
  primaryKey: ["id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_messages", imMessagesColsV46, ["id"], imMessagesKeys),
};

export const imMessagesTable: SchemaTable = {
  name: "im_messages",
  columns: imMessagesCols,
  primaryKey: ["id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_messages", imMessagesCols, ["id"], imMessagesKeys),
};

// 6. im_user_mutes（用户 IM 禁言，仅限制发送，不限制接收与历史查阅）
const imUserMutesCols: readonly SchemaColumn[] = [
  varchar("user_id", 191),
  bigint("muted_until", { nullable: true, default: "NULL" }),
  varchar("reason", 255, { default: "''" }),
  varchar("updated_by", 191, { default: "''" }),
  bigint("created_at"),
  bigint("updated_at"),
];

export const imUserMutesTable: SchemaTable = {
  name: "im_user_mutes",
  columns: imUserMutesCols,
  primaryKey: ["user_id"],
  foreignSql: [],
  createSql: buildMysqlCreate("im_user_mutes", imUserMutesCols, ["user_id"], [
    `KEY ${q("idx_im_mutes_updated")} (${q("updated_at")})`,
  ]),
};

export const imTablesV45: readonly SchemaTable[] = [
  imSettingsTableV45,
  imAuthorChannelProfilesTable,
  imConversationsTable,
  imConversationMembersTable,
  imMessagesTableV46,
  imUserMutesTable,
];

export const imTablesV46: readonly SchemaTable[] = [
  imSettingsTableV46,
  imAuthorChannelProfilesTable,
  imConversationsTable,
  imConversationMembersTable,
  imMessagesTableV46,
  imUserMutesTable,
];

export const imTables: readonly SchemaTable[] = [
  imSettingsTable,
  imAuthorChannelProfilesTable,
  imConversationsTable,
  imConversationMembersTable,
  imMessagesTable,
  imUserMutesTable,
];

export const imTableNames: readonly string[] = imTables.map((t) => t.name);

export const IM_SQL =
  "\n" +
  [
    buildSqliteCreate("im_settings", imSettingsCols, ["id"], []),
    buildSqliteCreate("im_author_channel_profiles", imAuthorChannelProfilesCols, ["author_epoch"], [
      "CREATE INDEX IF NOT EXISTS idx_im_channel_profile_author ON im_author_channel_profiles (author_user_id);",
    ]),
    buildSqliteCreate("im_conversations", imConversationsCols, ["id"], [
      "CREATE UNIQUE INDEX IF NOT EXISTS ux_im_conversations_key ON im_conversations (conversation_key);",
      "CREATE UNIQUE INDEX IF NOT EXISTS ux_im_conversations_author_owner ON im_conversations (type, author_epoch, owner_user_id);",
      "CREATE INDEX IF NOT EXISTS idx_im_conversations_author_sort ON im_conversations (type, author_epoch, author_user_id, last_message_at, id);",
      "CREATE INDEX IF NOT EXISTS idx_im_conversations_owner_sort ON im_conversations (type, owner_user_id, last_message_at, id);",
    ]),
    buildSqliteCreate("im_conversation_members", imConversationMembersCols, ["conversation_id", "user_id"], [
      "CREATE INDEX IF NOT EXISTS idx_im_members_user_conv ON im_conversation_members (user_id, conversation_id);",
      "CREATE INDEX IF NOT EXISTS idx_im_members_user_unread ON im_conversation_members (user_id, unread_count);",
    ]),
    buildSqliteCreate("im_messages", imMessagesCols, ["id"], [
      "CREATE UNIQUE INDEX IF NOT EXISTS ux_im_messages_conv_seq ON im_messages (conversation_id, seq);",
      "CREATE UNIQUE INDEX IF NOT EXISTS ux_im_messages_idempotency ON im_messages (conversation_id, sender_user_id, client_message_id);",
      "CREATE INDEX IF NOT EXISTS idx_im_messages_sender_created ON im_messages (sender_user_id, created_at);",
    ]),
    buildSqliteCreate("im_user_mutes", imUserMutesCols, ["user_id"], [
      "CREATE INDEX IF NOT EXISTS idx_im_mutes_updated ON im_user_mutes (updated_at);",
    ]),
  ].join("\n") +
  "\n";
