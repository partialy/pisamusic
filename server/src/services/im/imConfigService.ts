import type { DbClient, DbTransaction } from "../../db/core/types";
import { configManager } from "../../config/configManager";
import { getAppDb } from "../../db/appDb";
import { resolveUserPermissions } from "../../db/userPermissionStore";
import { isAccountBanned } from "../userAccountPolicy";
import {
  IM_DEFAULT_ATTACHMENT_FILTER_MODE,
  IM_DEFAULT_AUTHOR_PERSISTENT_WS_ENABLED,
  IM_DEFAULT_AUTO_RELEASE_ENABLED,
  IM_DEFAULT_FILE_MAX_SIZE_BYTES,
  IM_DEFAULT_IMAGE_MAX_SIZE_BYTES,
  IM_DEFAULT_MAX_TEXT_LENGTH,
  IM_DEFAULT_RELEASE_DELAY_SECONDS,
  IM_DEFAULT_SEND_PER_MINUTE,
  IM_DEFAULT_SYSTEM_NOTIFICATION_BADGE_ENABLED,
  IM_DEFAULT_SYSTEM_NOTIFICATION_ENABLED,
  IM_DEFAULT_SYSTEM_NOTIFICATION_HIDE_CONTENT,
  IM_DEFAULT_SYSTEM_NOTIFICATION_STYLE,
  IM_MAX_FILE_MAX_SIZE_BYTES,
  IM_MAX_IMAGE_MAX_SIZE_BYTES,
  IM_MAX_MAX_TEXT_LENGTH,
  IM_MAX_OFFICIAL_NICKNAME_LENGTH,
  IM_MAX_RELEASE_DELAY_SECONDS,
  IM_MAX_SEND_PER_MINUTE,
  IM_MIN_FILE_MAX_SIZE_BYTES,
  IM_MIN_IMAGE_MAX_SIZE_BYTES,
  IM_MIN_MAX_TEXT_LENGTH,
  IM_MIN_RELEASE_DELAY_SECONDS,
  IM_MIN_SEND_PER_MINUTE,
  ImError,
  type ImAttachmentFilterMode,
  type ImAttachmentPolicyDto,
  type ImMuteInfo,
  type ImPeerProfile,
  type ImRole,
  type ImSettingsRecord,
  type ImSystemNotificationStyle,
  unicodeLength,
} from "./imTypes";
import {
  normalizeAttachmentFilterTypes,
  parseAttachmentFilterTypesJson,
} from "./imAttachmentService";
import {
  imManagedAvatarUrl,
  readImUserById,
  resolveEffectiveOfficialProfile,
  resolveInheritedAuthorProfile,
  upsertChannelProfileSnapshotTx,
  validateOfficialAvatarFileId,
  type ImUserSnapshot,
} from "./imProfileService";

type ImSettingsRow = {
  id: number;
  enabled: number;
  author_user_id: string | null;
  config_revision: number;
  author_epoch: number;
  profile_revision: number;
  official_nickname_override: string | null;
  official_avatar_file_id: string | null;
  auto_release_enabled: number;
  release_delay_seconds: number;
  max_text_length: number;
  send_per_minute: number;
  author_persistent_ws_enabled?: number;
  system_notification_enabled?: number;
  system_notification_style?: string;
  system_notification_badge_enabled?: number;
  system_notification_hide_content?: number;
  image_max_size_bytes?: number;
  file_max_size_bytes?: number;
  attachment_filter_mode?: string;
  attachment_filter_types_json?: string | null;
  updated_by: string;
  updated_at: number;
};

function normalizeNotificationStyle(raw: unknown): ImSystemNotificationStyle {
  return raw === "status_bar" ? "status_bar" : "heads_up";
}

function normalizeAttachmentFilterMode(raw: unknown): ImAttachmentFilterMode {
  return raw === "whitelist" ? "whitelist" : "blacklist";
}

export function toAttachmentPolicyDto(settings: ImSettingsRecord): ImAttachmentPolicyDto {
  return {
    imageMaxSizeBytes: settings.imageMaxSizeBytes,
    fileMaxSizeBytes: settings.fileMaxSizeBytes,
    filterMode: settings.attachmentFilterMode,
    filterTypes: [...settings.attachmentFilterTypes],
  };
}

function defaultSettingsRecord(): ImSettingsRecord {
  return {
    enabled: false,
    authorUserId: null,
    configRevision: 1,
    authorEpoch: 0,
    profileRevision: 1,
    officialNicknameOverride: null,
    officialAvatarFileId: null,
    autoReleaseEnabled: IM_DEFAULT_AUTO_RELEASE_ENABLED,
    releaseDelaySeconds: IM_DEFAULT_RELEASE_DELAY_SECONDS,
    maxTextLength: IM_DEFAULT_MAX_TEXT_LENGTH,
    sendPerMinute: IM_DEFAULT_SEND_PER_MINUTE,
    authorPersistentWsEnabled: IM_DEFAULT_AUTHOR_PERSISTENT_WS_ENABLED,
    systemNotificationEnabled: IM_DEFAULT_SYSTEM_NOTIFICATION_ENABLED,
    systemNotificationStyle: IM_DEFAULT_SYSTEM_NOTIFICATION_STYLE,
    systemNotificationBadgeEnabled: IM_DEFAULT_SYSTEM_NOTIFICATION_BADGE_ENABLED,
    systemNotificationHideContent: IM_DEFAULT_SYSTEM_NOTIFICATION_HIDE_CONTENT,
    imageMaxSizeBytes: IM_DEFAULT_IMAGE_MAX_SIZE_BYTES,
    fileMaxSizeBytes: IM_DEFAULT_FILE_MAX_SIZE_BYTES,
    attachmentFilterMode: IM_DEFAULT_ATTACHMENT_FILTER_MODE,
    attachmentFilterTypes: [],
    updatedBy: "",
    updatedAt: 0,
  };
}

function mapSettingsRow(row: ImSettingsRow | null): ImSettingsRecord {
  if (!row) return defaultSettingsRecord();
  return {
    enabled: Number(row.enabled) === 1,
    authorUserId: row.author_user_id ? String(row.author_user_id) : null,
    configRevision: Math.max(1, Number(row.config_revision) || 1),
    authorEpoch: Math.max(0, Number(row.author_epoch) || 0),
    profileRevision: Math.max(1, Number(row.profile_revision) || 1),
    officialNicknameOverride: row.official_nickname_override ? String(row.official_nickname_override) : null,
    officialAvatarFileId: row.official_avatar_file_id ? String(row.official_avatar_file_id) : null,
    autoReleaseEnabled: Number(row.auto_release_enabled) !== 0,
    releaseDelaySeconds: Math.max(
      IM_MIN_RELEASE_DELAY_SECONDS,
      Math.min(IM_MAX_RELEASE_DELAY_SECONDS, Number(row.release_delay_seconds) ?? IM_DEFAULT_RELEASE_DELAY_SECONDS),
    ),
    maxTextLength: Math.max(
      IM_MIN_MAX_TEXT_LENGTH,
      Math.min(IM_MAX_MAX_TEXT_LENGTH, Number(row.max_text_length) || IM_DEFAULT_MAX_TEXT_LENGTH),
    ),
    sendPerMinute: Math.max(
      IM_MIN_SEND_PER_MINUTE,
      Math.min(IM_MAX_SEND_PER_MINUTE, Number(row.send_per_minute) || IM_DEFAULT_SEND_PER_MINUTE),
    ),
    authorPersistentWsEnabled: Number(row.author_persistent_ws_enabled ?? 0) === 1,
    systemNotificationEnabled: row.system_notification_enabled === undefined
      ? IM_DEFAULT_SYSTEM_NOTIFICATION_ENABLED
      : Number(row.system_notification_enabled) !== 0,
    systemNotificationStyle: normalizeNotificationStyle(row.system_notification_style),
    systemNotificationBadgeEnabled: row.system_notification_badge_enabled === undefined
      ? IM_DEFAULT_SYSTEM_NOTIFICATION_BADGE_ENABLED
      : Number(row.system_notification_badge_enabled) !== 0,
    systemNotificationHideContent: Number(row.system_notification_hide_content ?? 0) === 1,
    imageMaxSizeBytes: Math.max(
      IM_MIN_IMAGE_MAX_SIZE_BYTES,
      Math.min(IM_MAX_IMAGE_MAX_SIZE_BYTES, Number(row.image_max_size_bytes) || IM_DEFAULT_IMAGE_MAX_SIZE_BYTES),
    ),
    fileMaxSizeBytes: Math.max(
      IM_MIN_FILE_MAX_SIZE_BYTES,
      Math.min(IM_MAX_FILE_MAX_SIZE_BYTES, Number(row.file_max_size_bytes) || IM_DEFAULT_FILE_MAX_SIZE_BYTES),
    ),
    attachmentFilterMode: normalizeAttachmentFilterMode(row.attachment_filter_mode),
    attachmentFilterTypes: parseAttachmentFilterTypesJson(row.attachment_filter_types_json),
    updatedBy: String(row.updated_by ?? ""),
    updatedAt: Number(row.updated_at) || 0,
  };
}

/** 计算指定账号是否命中 WebSocket 长时间连接资格（当前仅绑定作者账号，未来可扩展至指定用户）。 */
export function resolvePersistentWsEnabledForUser(
  userId: string | null,
  role: ImRole,
  settings: ImSettingsRecord,
  effectiveEnabled: boolean,
): boolean {
  if (!userId || !effectiveEnabled) return false;
  return role === "author" && settings.authorPersistentWsEnabled;
}

export async function ensureImSettingsRowTx(tx: DbTransaction): Promise<ImSettingsRecord> {
  const lockSuffix = tx.dialect === "mysql" ? " FOR UPDATE" : "";
  let row = await tx.queryOne<ImSettingsRow>(`SELECT * FROM im_settings WHERE id = 1${lockSuffix}`);
  if (!row) {
    const insertSql = tx.dialect === "mysql"
      ? `INSERT IGNORE INTO im_settings
         (id, enabled, author_user_id, config_revision, author_epoch, profile_revision,
          official_nickname_override, official_avatar_file_id, auto_release_enabled,
          release_delay_seconds, max_text_length, send_per_minute, updated_by, updated_at)
         VALUES (1, 0, NULL, 1, 0, 1, NULL, NULL, 1, ?, ?, ?, '', 0)`
      : `INSERT OR IGNORE INTO im_settings
         (id, enabled, author_user_id, config_revision, author_epoch, profile_revision,
          official_nickname_override, official_avatar_file_id, auto_release_enabled,
          release_delay_seconds, max_text_length, send_per_minute, updated_by, updated_at)
         VALUES (1, 0, NULL, 1, 0, 1, NULL, NULL, 1, ?, ?, ?, '', 0)`;
    await tx.execute(insertSql, [
      IM_DEFAULT_RELEASE_DELAY_SECONDS,
      IM_DEFAULT_MAX_TEXT_LENGTH,
      IM_DEFAULT_SEND_PER_MINUTE,
    ]);
    row = await tx.queryOne<ImSettingsRow>(`SELECT * FROM im_settings WHERE id = 1${lockSuffix}`);
  }
  return mapSettingsRow(row);
}

export async function readImSettings(db: DbTransaction = getAppDb()): Promise<ImSettingsRecord> {
  const row = await db.queryOne<ImSettingsRow>("SELECT * FROM im_settings WHERE id = 1");
  return mapSettingsRow(row);
}

export async function readValidAuthorUser(
  authorUserId: string | null,
  db: DbTransaction = getAppDb(),
): Promise<ImUserSnapshot | null> {
  if (!authorUserId) return null;
  const user = await readImUserById(authorUserId, db);
  if (!user || isAccountBanned(user)) return null;
  return user;
}

export async function readUserActiveMute(
  userId: string,
  now = Date.now(),
  db: DbTransaction = getAppDb(),
): Promise<ImMuteInfo> {
  const row = await db.queryOne<{
    user_id: string;
    muted_until: number | null;
    reason: string;
    updated_by: string;
    updated_at: number;
  }>("SELECT user_id, muted_until, reason, updated_by, updated_at FROM im_user_mutes WHERE user_id = ?", [userId]);
  if (!row) {
    return { muted: false, mutedUntil: null, forever: false, reason: "" };
  }
  const until = row.muted_until === null || row.muted_until === undefined ? null : Number(row.muted_until);
  if (until !== null && until <= now) {
    return { muted: false, mutedUntil: null, forever: false, reason: "" };
  }
  return {
    muted: true,
    mutedUntil: until,
    forever: until === null,
    reason: String(row.reason ?? ""),
    updatedBy: String(row.updated_by ?? ""),
    updatedAt: Number(row.updated_at) || 0,
  };
}

export interface AdminImConfigDto {
  enabled: boolean;
  authorUserId: string | null;
  authorAccount: {
    id: string;
    username: string;
    nickname: string;
    avatarUrl: string;
    banned: boolean;
  } | null;
  officialNicknameOverride: string | null;
  officialAvatarFileId: string | null;
  officialAvatarOverrideUrl: string | null;
  inheritedProfile: { displayName: string; avatarUrl: string };
  effectiveOfficialProfile: ImPeerProfile | null;
  configRevision: number;
  authorEpoch: number;
  profileRevision: number;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  sendPerMinute: number;
  authorPersistentWsEnabled: boolean;
  systemNotificationEnabled: boolean;
  systemNotificationStyle: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled: boolean;
  systemNotificationHideContent: boolean;
  imageMaxSizeBytes: number;
  fileMaxSizeBytes: number;
  attachmentFilterMode: ImAttachmentFilterMode;
  attachmentFilterTypes: string[];
  updatedBy: string;
  updatedAt: number;
}

export async function getAdminImConfig(db: DbTransaction = getAppDb()): Promise<AdminImConfigDto> {
  const settings = await readImSettings(db);
  const rawAuthor = settings.authorUserId ? await readImUserById(settings.authorUserId, db) : null;
  const inherited = resolveInheritedAuthorProfile(rawAuthor);
  const effectiveOfficialProfile = settings.authorUserId
    ? resolveEffectiveOfficialProfile(settings, rawAuthor)
    : null;
  return {
    enabled: settings.enabled,
    authorUserId: settings.authorUserId,
    authorAccount: rawAuthor
      ? {
          id: rawAuthor.id,
          username: rawAuthor.username,
          nickname: rawAuthor.nickname,
          avatarUrl: inherited.avatarUrl,
          banned: isAccountBanned(rawAuthor),
        }
      : null,
    officialNicknameOverride: settings.officialNicknameOverride,
    officialAvatarFileId: settings.officialAvatarFileId,
    officialAvatarOverrideUrl: settings.officialAvatarFileId ? imManagedAvatarUrl(settings.officialAvatarFileId) : null,
    inheritedProfile: inherited,
    effectiveOfficialProfile,
    configRevision: settings.configRevision,
    authorEpoch: settings.authorEpoch,
    profileRevision: settings.profileRevision,
    autoReleaseEnabled: settings.autoReleaseEnabled,
    releaseDelaySeconds: settings.releaseDelaySeconds,
    maxTextLength: settings.maxTextLength,
    sendPerMinute: settings.sendPerMinute,
    authorPersistentWsEnabled: settings.authorPersistentWsEnabled,
    systemNotificationEnabled: settings.systemNotificationEnabled,
    systemNotificationStyle: settings.systemNotificationStyle,
    systemNotificationBadgeEnabled: settings.systemNotificationBadgeEnabled,
    systemNotificationHideContent: settings.systemNotificationHideContent,
    imageMaxSizeBytes: settings.imageMaxSizeBytes,
    fileMaxSizeBytes: settings.fileMaxSizeBytes,
    attachmentFilterMode: settings.attachmentFilterMode,
    attachmentFilterTypes: [...settings.attachmentFilterTypes],
    updatedBy: settings.updatedBy,
    updatedAt: settings.updatedAt,
  };
}

export interface UserImConfigDto {
  enabled: boolean;
  role: ImRole;
  author: ImPeerProfile | null;
  configRevision: number;
  authorEpoch: number;
  autoReleaseEnabled: boolean;
  releaseDelaySeconds: number;
  maxTextLength: number;
  persistentWsEnabled: boolean;
  systemNotificationEnabled: boolean;
  systemNotificationStyle: ImSystemNotificationStyle;
  systemNotificationBadgeEnabled: boolean;
  systemNotificationHideContent: boolean;
  attachmentPolicy: ImAttachmentPolicyDto;
  mute: ImMuteInfo;
}

export async function getUserImConfig(
  userId: string,
  db: DbTransaction = getAppDb(),
): Promise<UserImConfigDto> {
  const [settings, permissions] = await Promise.all([
    readImSettings(db),
    resolveUserPermissions(userId, db),
  ]);
  const validAuthor = await readValidAuthorUser(settings.authorUserId, db);
  const role: ImRole = validAuthor && validAuthor.id === userId ? "author" : "user";
  const effectiveEnabled =
    Boolean(validAuthor) &&
    settings.authorEpoch > 0 &&
    (role === "author" || permissions.modules.contact_author);
  const author = validAuthor ? resolveEffectiveOfficialProfile(settings, validAuthor) : null;
  const mute = await readUserActiveMute(userId, Date.now(), db);
  return {
    enabled: effectiveEnabled,
    role,
    author,
    configRevision: settings.configRevision,
    authorEpoch: settings.authorEpoch,
    autoReleaseEnabled: settings.autoReleaseEnabled,
    releaseDelaySeconds: settings.releaseDelaySeconds,
    maxTextLength: settings.maxTextLength,
    persistentWsEnabled: resolvePersistentWsEnabledForUser(userId, role, settings, effectiveEnabled),
    systemNotificationEnabled: settings.systemNotificationEnabled,
    systemNotificationStyle: settings.systemNotificationStyle,
    systemNotificationBadgeEnabled: settings.systemNotificationBadgeEnabled,
    systemNotificationHideContent: settings.systemNotificationHideContent,
    attachmentPolicy: toAttachmentPolicyDto(settings),
    mute,
  };
}

export interface UpdateAdminImConfigInput {
  expectedRevision: unknown;
  enabled?: unknown;
  authorUserId?: unknown;
  confirmRebind?: unknown;
  clearProfileOverridesOnRebind?: unknown;
  officialNicknameOverride?: unknown;
  officialAvatarFileId?: unknown;
  autoReleaseEnabled?: unknown;
  releaseDelaySeconds?: unknown;
  maxTextLength?: unknown;
  sendPerMinute?: unknown;
  authorPersistentWsEnabled?: unknown;
  systemNotificationEnabled?: unknown;
  systemNotificationStyle?: unknown;
  systemNotificationBadgeEnabled?: unknown;
  systemNotificationHideContent?: unknown;
  imageMaxSizeBytes?: unknown;
  fileMaxSizeBytes?: unknown;
  attachmentFilterMode?: unknown;
  attachmentFilterTypes?: unknown;
}

export interface UpdateAdminImConfigResult {
  config: AdminImConfigDto;
  changes: {
    enabledChanged: boolean;
    authorChanged: boolean;
    previousAuthorUserId: string | null;
    previousAuthorEpoch: number;
    profileChanged: boolean;
    policyChanged: boolean;
  };
}

function parseOptionalInt(value: unknown, fieldLabel: string, min: number, max: number): number | undefined {
  if (value === undefined) return undefined;
  const num = Number(value);
  if (!Number.isSafeInteger(num) || num < min || num > max) {
    throw new ImError("IM_INVALID_PARAM", `${fieldLabel}须为 ${min} 到 ${max} 之间的整数`, 400);
  }
  return num;
}

function normalizeNicknameOverride(raw: unknown): string | null | undefined {
  if (raw === undefined) return undefined;
  if (raw === null) return null;
  if (typeof raw !== "string") {
    throw new ImError("IM_INVALID_PARAM", "官方昵称覆盖必须为字符串", 400);
  }
  const trimmed = raw.trim();
  if (!trimmed) return null;
  if (unicodeLength(trimmed) > IM_MAX_OFFICIAL_NICKNAME_LENGTH) {
    throw new ImError(
      "IM_INVALID_PARAM",
      `官方昵称覆盖不能超过 ${IM_MAX_OFFICIAL_NICKNAME_LENGTH} 个字符`,
      400,
    );
  }
  if (/[\u0000-\u001F\u007F]/.test(trimmed)) {
    throw new ImError("IM_INVALID_PARAM", "官方昵称不能包含控制字符", 400);
  }
  return trimmed;
}

export async function updateAdminImConfig(
  input: UpdateAdminImConfigInput,
  operatorUsername: string,
  db: DbClient = getAppDb(),
): Promise<UpdateAdminImConfigResult> {
  const expectedRevision = Number(input.expectedRevision);
  if (!Number.isSafeInteger(expectedRevision) || expectedRevision < 1) {
    throw new ImError("IM_INVALID_PARAM", "缺少有效的配置版本号 expectedRevision", 400);
  }
  const nextDelay = parseOptionalInt(
    input.releaseDelaySeconds,
    "连接释放等待时长",
    IM_MIN_RELEASE_DELAY_SECONDS,
    IM_MAX_RELEASE_DELAY_SECONDS,
  );
  const nextMaxTextLen = parseOptionalInt(
    input.maxTextLength,
    "单条消息最大长度",
    IM_MIN_MAX_TEXT_LENGTH,
    IM_MAX_MAX_TEXT_LENGTH,
  );
  const nextSendPerMinute = parseOptionalInt(
    input.sendPerMinute,
    "发送频率上限",
    IM_MIN_SEND_PER_MINUTE,
    IM_MAX_SEND_PER_MINUTE,
  );
  const parsedNickOverride = normalizeNicknameOverride(input.officialNicknameOverride);

  const result = await db.transaction(async (tx) => {
    const current = await ensureImSettingsRowTx(tx);
    if (current.configRevision !== expectedRevision) {
      throw new ImError(
        "IM_CONFIG_CONFLICT",
        "配置已被其他管理员更新，请刷新最新配置后重试",
        409,
        { currentRevision: current.configRevision },
      );
    }

    const nextEnabled = input.enabled === undefined ? current.enabled : Boolean(input.enabled);
    const nextAutoRelease = input.autoReleaseEnabled === undefined
      ? current.autoReleaseEnabled
      : Boolean(input.autoReleaseEnabled);
    const finalDelay = nextDelay ?? current.releaseDelaySeconds;
    const finalMaxTextLen = nextMaxTextLen ?? current.maxTextLength;
    const finalSendPerMin = nextSendPerMinute ?? current.sendPerMinute;
    const nextAuthorPersistentWs = input.authorPersistentWsEnabled === undefined
      ? current.authorPersistentWsEnabled
      : Boolean(input.authorPersistentWsEnabled);
    const nextSystemNotifyEnabled = input.systemNotificationEnabled === undefined
      ? current.systemNotificationEnabled
      : Boolean(input.systemNotificationEnabled);
    let nextSystemNotifyStyle = current.systemNotificationStyle;
    if (input.systemNotificationStyle !== undefined) {
      if (input.systemNotificationStyle !== "heads_up" && input.systemNotificationStyle !== "status_bar") {
        throw new ImError("IM_INVALID_PARAM", "系统通知展示样式必须为 heads_up 或 status_bar", 400);
      }
      nextSystemNotifyStyle = input.systemNotificationStyle;
    }
    const nextSystemNotifyBadge = input.systemNotificationBadgeEnabled === undefined
      ? current.systemNotificationBadgeEnabled
      : Boolean(input.systemNotificationBadgeEnabled);
    const nextSystemNotifyHideContent = input.systemNotificationHideContent === undefined
      ? current.systemNotificationHideContent
      : Boolean(input.systemNotificationHideContent);

    const parsedImageMaxSize = parseOptionalInt(
      input.imageMaxSizeBytes,
      "图片大小上限",
      IM_MIN_IMAGE_MAX_SIZE_BYTES,
      IM_MAX_IMAGE_MAX_SIZE_BYTES,
    );
    const parsedFileMaxSize = parseOptionalInt(
      input.fileMaxSizeBytes,
      "文件大小上限",
      IM_MIN_FILE_MAX_SIZE_BYTES,
      IM_MAX_FILE_MAX_SIZE_BYTES,
    );
    const finalImageMaxSize = parsedImageMaxSize ?? current.imageMaxSizeBytes;
    const finalFileMaxSize = parsedFileMaxSize ?? current.fileMaxSizeBytes;

    let nextFilterMode = current.attachmentFilterMode;
    if (input.attachmentFilterMode !== undefined) {
      if (input.attachmentFilterMode !== "blacklist" && input.attachmentFilterMode !== "whitelist") {
        throw new ImError("IM_INVALID_PARAM", "文件类型限制模式必须为 blacklist 或 whitelist", 400);
      }
      nextFilterMode = input.attachmentFilterMode;
    }
    const nextFilterTypes = input.attachmentFilterTypes === undefined
      ? current.attachmentFilterTypes
      : normalizeAttachmentFilterTypes(input.attachmentFilterTypes);
    const nextFilterTypesJson = nextFilterTypes.length ? JSON.stringify(nextFilterTypes) : null;

    let nextAuthorUserId = current.authorUserId;
    if (input.authorUserId !== undefined) {
      if (input.authorUserId === null || String(input.authorUserId).trim() === "") {
        nextAuthorUserId = null;
      } else if (typeof input.authorUserId === "string") {
        nextAuthorUserId = input.authorUserId.trim();
      } else {
        throw new ImError("IM_INVALID_PARAM", "作者账号 ID 格式无效", 400);
      }
    }

    const authorChanged = nextAuthorUserId !== current.authorUserId;
    if (authorChanged && current.authorUserId !== null && input.confirmRebind !== true) {
      throw new ImError(
        "IM_INVALID_PARAM",
        "更换作者账号将归档旧会话且不继承历史，请先完成换绑二次确认",
        400,
      );
    }

    let nextAuthorUser: ImUserSnapshot | null = null;
    if (nextAuthorUserId) {
      nextAuthorUser = await readImUserById(nextAuthorUserId, tx);
      if (!nextAuthorUser || isAccountBanned(nextAuthorUser)) {
        throw new ImError("IM_AUTHOR_UNAVAILABLE", "所选作者账号不存在或已被封禁", 400);
      }
    }

    if (input.enabled === true && !nextAuthorUser) {
      throw new ImError("IM_AUTHOR_UNAVAILABLE", "开启即时通讯前必须绑定有效的未封禁系统账号作为作者", 400);
    }

    const clearOverridesOnRebind = authorChanged && input.clearProfileOverridesOnRebind !== false;
    let nextNickOverride = parsedNickOverride !== undefined
      ? parsedNickOverride
      : (clearOverridesOnRebind ? null : current.officialNicknameOverride);

    let nextAvatarFileId = current.officialAvatarFileId;
    if (input.officialAvatarFileId !== undefined) {
      if (input.officialAvatarFileId === null || String(input.officialAvatarFileId).trim() === "") {
        nextAvatarFileId = null;
      } else if (typeof input.officialAvatarFileId === "string") {
        nextAvatarFileId = await validateOfficialAvatarFileId(input.officialAvatarFileId, tx);
      } else {
        throw new ImError("IM_INVALID_PARAM", "官方头像文件标识格式无效", 400);
      }
    } else if (clearOverridesOnRebind) {
      nextAvatarFileId = null;
    }

    const now = Date.now();
    // 换绑作者前，将旧 epoch 有效官方资料快照持久化供只读归档会话使用
    if (authorChanged && current.authorEpoch > 0 && current.authorUserId) {
      const prevAuthorUser = await readImUserById(current.authorUserId, tx);
      const prevEffective = resolveEffectiveOfficialProfile(current, prevAuthorUser);
      await upsertChannelProfileSnapshotTx(
        tx,
        {
          authorEpoch: current.authorEpoch,
          authorUserId: current.authorUserId,
          displayName: prevEffective.displayName,
          avatarFileId: current.officialAvatarFileId,
          avatarUrl: prevEffective.avatarUrl,
          profileRevision: current.profileRevision,
          archivedAt: now,
        },
        now,
      );
    }

    const nextAuthorEpoch = authorChanged && nextAuthorUserId
      ? current.authorEpoch + 1
      : (current.authorEpoch === 0 && nextAuthorUserId ? 1 : current.authorEpoch);

    const profileChanged =
      authorChanged ||
      nextNickOverride !== current.officialNicknameOverride ||
      nextAvatarFileId !== current.officialAvatarFileId;

    const nextProfileRevision = profileChanged ? current.profileRevision + 1 : current.profileRevision;
    const nextConfigRevision = current.configRevision + 1;

    await tx.execute(
      `UPDATE im_settings
       SET enabled = ?, author_user_id = ?, config_revision = ?, author_epoch = ?, profile_revision = ?,
           official_nickname_override = ?, official_avatar_file_id = ?, auto_release_enabled = ?,
           release_delay_seconds = ?, max_text_length = ?, send_per_minute = ?,
           author_persistent_ws_enabled = ?, system_notification_enabled = ?,
           system_notification_style = ?, system_notification_badge_enabled = ?,
           system_notification_hide_content = ?, image_max_size_bytes = ?, file_max_size_bytes = ?,
           attachment_filter_mode = ?, attachment_filter_types_json = ?, updated_by = ?, updated_at = ?
       WHERE id = 1`,
      [
        nextEnabled ? 1 : 0,
        nextAuthorUserId,
        nextConfigRevision,
        nextAuthorEpoch,
        nextProfileRevision,
        nextNickOverride,
        nextAvatarFileId,
        nextAutoRelease ? 1 : 0,
        finalDelay,
        finalMaxTextLen,
        finalSendPerMin,
        nextAuthorPersistentWs ? 1 : 0,
        nextSystemNotifyEnabled ? 1 : 0,
        nextSystemNotifyStyle,
        nextSystemNotifyBadge ? 1 : 0,
        nextSystemNotifyHideContent ? 1 : 0,
        finalImageMaxSize,
        finalFileMaxSize,
        nextFilterMode,
        nextFilterTypesJson,
        operatorUsername,
        now,
      ],
    );

    const updatedRecord: ImSettingsRecord = {
      enabled: nextEnabled,
      authorUserId: nextAuthorUserId,
      configRevision: nextConfigRevision,
      authorEpoch: nextAuthorEpoch,
      profileRevision: nextProfileRevision,
      officialNicknameOverride: nextNickOverride,
      officialAvatarFileId: nextAvatarFileId,
      autoReleaseEnabled: nextAutoRelease,
      releaseDelaySeconds: finalDelay,
      maxTextLength: finalMaxTextLen,
      sendPerMinute: finalSendPerMin,
      authorPersistentWsEnabled: nextAuthorPersistentWs,
      systemNotificationEnabled: nextSystemNotifyEnabled,
      systemNotificationStyle: nextSystemNotifyStyle,
      systemNotificationBadgeEnabled: nextSystemNotifyBadge,
      systemNotificationHideContent: nextSystemNotifyHideContent,
      imageMaxSizeBytes: finalImageMaxSize,
      fileMaxSizeBytes: finalFileMaxSize,
      attachmentFilterMode: nextFilterMode,
      attachmentFilterTypes: nextFilterTypes,
      updatedBy: operatorUsername,
      updatedAt: now,
    };

    if (nextAuthorUserId && nextAuthorEpoch > 0) {
      const nextEffective = resolveEffectiveOfficialProfile(updatedRecord, nextAuthorUser);
      await upsertChannelProfileSnapshotTx(
        tx,
        {
          authorEpoch: nextAuthorEpoch,
          authorUserId: nextAuthorUserId,
          displayName: nextEffective.displayName,
          avatarFileId: nextAvatarFileId,
          avatarUrl: nextEffective.avatarUrl,
          profileRevision: nextProfileRevision,
          archivedAt: 0,
        },
        now,
      );
    }

    const config = await getAdminImConfig(tx);
    return {
      config,
      changes: {
        enabledChanged: nextEnabled !== current.enabled,
        authorChanged,
        previousAuthorUserId: current.authorUserId,
        previousAuthorEpoch: current.authorEpoch,
        profileChanged,
        policyChanged:
          nextAutoRelease !== current.autoReleaseEnabled ||
          finalDelay !== current.releaseDelaySeconds ||
          finalMaxTextLen !== current.maxTextLength ||
          finalSendPerMin !== current.sendPerMinute ||
          nextAuthorPersistentWs !== current.authorPersistentWsEnabled ||
          nextSystemNotifyEnabled !== current.systemNotificationEnabled ||
          nextSystemNotifyStyle !== current.systemNotificationStyle ||
          nextSystemNotifyBadge !== current.systemNotificationBadgeEnabled ||
          nextSystemNotifyHideContent !== current.systemNotificationHideContent ||
          finalImageMaxSize !== current.imageMaxSizeBytes ||
          finalFileMaxSize !== current.fileMaxSizeBytes ||
          nextFilterMode !== current.attachmentFilterMode ||
          JSON.stringify(nextFilterTypes) !== JSON.stringify(current.attachmentFilterTypes),
      },
    };
  });
  if (typeof input.enabled === "boolean") {
    configManager.updateLegacyAccessModules({ contact_author: result.config.enabled });
  }
  return result;
}

/** 当被绑定为作者的系统账号在外部修改了昵称或头像且对应覆盖留空时，递增 profileRevision 保持实时同步。 */
export async function bumpOfficialProfileRevisionIfAuthor(
  userId: string,
  db: DbClient = getAppDb(),
): Promise<{
  bumped: boolean;
  authorEpoch: number;
  profileRevision: number;
  author: ImPeerProfile | null;
}> {
  return db.transaction(async (tx) => {
    const current = await ensureImSettingsRowTx(tx);
    if (!current.authorUserId || current.authorUserId !== userId) {
      return { bumped: false, authorEpoch: current.authorEpoch, profileRevision: current.profileRevision, author: null };
    }
    if (current.officialNicknameOverride && current.officialAvatarFileId) {
      return { bumped: false, authorEpoch: current.authorEpoch, profileRevision: current.profileRevision, author: null };
    }
    const nextProfileRevision = current.profileRevision + 1;
    const now = Date.now();
    await tx.execute(
      "UPDATE im_settings SET profile_revision = ?, updated_at = ? WHERE id = 1",
      [nextProfileRevision, now],
    );
    let effective: ImPeerProfile | null = null;
    if (current.authorEpoch > 0) {
      const authorUser = await readImUserById(userId, tx);
      effective = resolveEffectiveOfficialProfile(
        { ...current, profileRevision: nextProfileRevision },
        authorUser,
      );
      await upsertChannelProfileSnapshotTx(
        tx,
        {
          authorEpoch: current.authorEpoch,
          authorUserId: userId,
          displayName: effective.displayName,
          avatarFileId: current.officialAvatarFileId,
          avatarUrl: effective.avatarUrl,
          profileRevision: nextProfileRevision,
          archivedAt: 0,
        },
        now,
      );
    }
    return {
      bumped: true,
      authorEpoch: current.authorEpoch,
      profileRevision: nextProfileRevision,
      author: effective,
    };
  });
}
