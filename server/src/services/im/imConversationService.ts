import type { DbClient, DbTransaction } from "../../db/core/types";
import { getAppDb } from "../../db/appDb";
import { resolveUserPermissions } from "../../db/userPermissionStore";
import {
  findOrCreateAuthorConversationTx,
  listAuthorConversationsPage,
  listUserArchivedConversationsPage,
  readActiveMutesByUserIds,
  readAuthorConversationByOwner,
  readConversationById,
  readConversationMembers,
  readLatestVisibleMessageByConversationIds,
  readMembersByConversationIds,
  type ImConversationMemberRow,
  type ImConversationRow,
  type ImUserMuteRow,
} from "../../db/imStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import type { PaginatedListData } from "../../types/response";
import {
  AuthorConversationPolicy,
  assertAdminImAuthorAvailable,
  assertImEnabledAndAuthorAvailable,
  assertSupportedConversationType,
  resolveImRole,
} from "./imAccessService";
import {
  ensureImSettingsRowTx,
  readImSettings,
  readValidAuthorUser,
} from "./imConfigService";
import { imPresenceService } from "./imPresenceService";
import {
  readChannelProfileSnapshots,
  readImUserById,
  readImUsersByIds,
  resolveEffectiveOfficialProfile,
  resolveNormalUserPeerProfile,
  type AuthorChannelProfileSnapshot,
  type ImUserSnapshot,
} from "./imProfileService";
import {
  authorConversationKey,
  IM_DEFAULT_OFFICIAL_NICKNAME,
  ImError,
  type ImConversationDto,
  type ImLastMessageSummary,
  type ImMuteInfo,
  type ImPeerProfile,
  type ImSettingsRecord,
} from "./imTypes";
import { defaultAccountAvatarUrl } from "../defaultAccountAvatarService";

function mapMuteRow(row: ImUserMuteRow | undefined): ImMuteInfo | null {
  if (!row) return null;
  return {
    muted: true,
    mutedUntil: row.muted_until,
    forever: row.muted_until === null,
    reason: row.reason,
    updatedBy: row.updated_by,
    updatedAt: row.updated_at,
  };
}

function buildConversationDto(params: {
  conv: ImConversationRow;
  viewerUserId: string;
  settings: ImSettingsRecord;
  members: readonly ImConversationMemberRow[];
  effectiveOfficialProfile: ImPeerProfile | null;
  usersMap: Map<string, ImUserSnapshot>;
  snapshotsMap: Map<number, AuthorChannelProfileSnapshot>;
  mutesMap?: Map<string, ImUserMuteRow>;
  includeMute?: boolean;
  lastMessageOverride?: ImLastMessageSummary | null;
  hasLastMessageOverride?: boolean;
}): ImConversationDto {
  const { conv, viewerUserId, settings, members } = params;
  const selfMember = members.find((m) => m.user_id === viewerUserId);
  const peerMember = members.find((m) => m.user_id !== viewerUserId);
  const archived = AuthorConversationPolicy.isArchived(
    {
      id: conv.id,
      type: conv.type,
      authorEpoch: conv.author_epoch,
      ownerUserId: conv.owner_user_id,
      authorUserId: conv.author_user_id,
    },
    settings,
  );

  const viewerIsOwner = conv.owner_user_id === viewerUserId;
  const epoch = conv.author_epoch ?? 0;

  let peerProfile: ImPeerProfile;
  let online: boolean;
  let isPinned: boolean;
  let muted: ImMuteInfo | null | undefined = undefined;

  if (viewerIsOwner) {
    // 普通用户看作者：当前有效官方渠道置顶且恒在线；历史归档读取当时快照
    if (!archived && params.effectiveOfficialProfile) {
      peerProfile = params.effectiveOfficialProfile;
      online = true;
      isPinned = true;
    } else {
      const snap = params.snapshotsMap.get(epoch);
      if (snap) {
        peerProfile = {
          userId: snap.authorUserId,
          displayName: snap.displayName,
          avatarUrl: snap.avatarUrl,
          isOfficial: false,
          profileRevision: snap.profileRevision,
        };
      } else {
        const prevAuthor = conv.author_user_id ? params.usersMap.get(conv.author_user_id) ?? null : null;
        peerProfile = {
          userId: conv.author_user_id ?? "",
          displayName: prevAuthor?.nickname?.trim() || prevAuthor?.username?.trim() || IM_DEFAULT_OFFICIAL_NICKNAME,
          avatarUrl: defaultAccountAvatarUrl(),
          isOfficial: false,
          profileRevision: 0,
        };
      }
      online = false;
      isPinned = false;
    }
  } else {
    // 作者/Admin 看普通用户：不置顶，真实单向在线态
    const ownerId = conv.owner_user_id ?? "";
    const ownerUser = params.usersMap.get(ownerId) ?? null;
    peerProfile = resolveNormalUserPeerProfile(ownerUser, ownerId);
    online = !archived && imPresenceService.isUserOnline(ownerId);
    isPinned = false;
    if (params.includeMute) {
      muted = mapMuteRow(params.mutesMap?.get(ownerId));
    }
  }

  return {
    id: conv.id,
    rowKey: conv.id,
    type: conv.type,
    conversationKey: conv.conversation_key,
    authorEpoch: epoch,
    isVirtual: false,
    isPinned,
    archived,
    peerProfile,
    lastSeq: conv.last_seq,
    lastReadSeq: selfMember?.last_read_seq ?? 0,
    peerLastReadSeq: peerMember?.last_read_seq ?? 0,
    unreadCount: selfMember?.unread_count ?? 0,
    unreadVersion: selfMember?.unread_version ?? 1,
    presence: { online },
    lastMessage: params.hasLastMessageOverride
      ? (params.lastMessageOverride ?? null)
      : (conv.last_message_id && conv.last_seq > 0
          ? {
              seq: conv.last_seq,
              type: conv.last_message_type,
              preview: conv.last_message_preview,
              createdAt: conv.last_message_at,
            }
          : null),
    ...(params.includeMute ? { muted } : {}),
    createdAt: conv.created_at,
    updatedAt: conv.updated_at,
  };
}

function buildVirtualOfficialConversationDto(
  ownerUserId: string,
  settings: ImSettingsRecord,
  officialProfile: ImPeerProfile,
): ImConversationDto {
  return {
    id: null,
    rowKey: `official:${settings.authorEpoch}`,
    type: "author",
    conversationKey: authorConversationKey(settings.authorEpoch, ownerUserId),
    authorEpoch: settings.authorEpoch,
    isVirtual: true,
    isPinned: true,
    archived: false,
    peerProfile: officialProfile,
    lastSeq: 0,
    lastReadSeq: 0,
    peerLastReadSeq: 0,
    unreadCount: 0,
    unreadVersion: 1,
    presence: { online: true },
    lastMessage: null,
    createdAt: 0,
    updatedAt: 0,
  };
}

export async function ensureAuthorConversationForUser(
  userId: string,
  options: { type?: unknown } = {},
  db: DbClient = getAppDb(),
): Promise<{ conversation: ImConversationDto; created: boolean }> {
  assertSupportedConversationType(options.type);
  return db.transaction(async (tx) => {
    const settings = await ensureImSettingsRowTx(tx);
    AuthorConversationPolicy.assertCanCreate(userId, settings);
    const authorUser = await assertImEnabledAndAuthorAvailable(settings, tx);
    const { conversation, created } = await findOrCreateAuthorConversationTx(tx, {
      authorEpoch: settings.authorEpoch,
      ownerUserId: userId,
      authorUserId: authorUser.id,
      now: Date.now(),
    });
    const members = await readConversationMembers(conversation.id, tx);
    const officialProfile = resolveEffectiveOfficialProfile(settings, authorUser);
    const dto = buildConversationDto({
      conv: conversation,
      viewerUserId: userId,
      settings,
      members,
      effectiveOfficialProfile: officialProfile,
      usersMap: new Map([[authorUser.id, authorUser]]),
      snapshotsMap: new Map(),
    });
    return { conversation: dto, created };
  });
}

export async function getConversationDtoForActor(
  actorUserId: string,
  conversationId: string,
  options: { includeMute?: boolean } = {},
  db: DbTransaction = getAppDb(),
): Promise<ImConversationDto> {
  const conv = await readConversationById(conversationId, db);
  if (!conv) throw new ImError("IM_NOT_FOUND", "会话不存在", 404);
  const members = await readConversationMembers(conv.id, db);
  const isMember = members.some((m) => m.user_id === actorUserId);
  AuthorConversationPolicy.assertCanRead(
    actorUserId,
    {
      id: conv.id,
      type: conv.type,
      authorEpoch: conv.author_epoch,
      ownerUserId: conv.owner_user_id,
      authorUserId: conv.author_user_id,
    },
    isMember,
  );
  const settings = await readImSettings(db);
  const validAuthor = await readValidAuthorUser(settings.authorUserId, db);
  const officialProfile = validAuthor ? resolveEffectiveOfficialProfile(settings, validAuthor) : null;
  const userIds = [conv.owner_user_id, conv.author_user_id].filter((x): x is string => Boolean(x));
  const usersMap = await readImUsersByIds(userIds, db);
  const snapshotsMap = conv.author_epoch ? await readChannelProfileSnapshots([conv.author_epoch], db) : new Map();
  const mutesMap = options.includeMute && conv.owner_user_id
    ? await readActiveMutesByUserIds([conv.owner_user_id], Date.now(), db)
    : undefined;
  const viewerIsOwner = conv.owner_user_id === actorUserId;
  const latestMap = await readLatestVisibleMessageByConversationIds([conv.id], !viewerIsOwner, db);
  return buildConversationDto({
    conv,
    viewerUserId: actorUserId,
    settings,
    members,
    effectiveOfficialProfile: officialProfile,
    usersMap,
    snapshotsMap,
    mutesMap,
    includeMute: options.includeMute,
    hasLastMessageOverride: true,
    lastMessageOverride: latestMap.get(conv.id) ?? null,
  });
}

export async function listUserConversations(
  userId: string,
  query: { offset?: unknown; limit?: unknown; archived?: unknown; keyword?: unknown },
  db: DbTransaction = getAppDb(),
): Promise<PaginatedListData<ImConversationDto>> {
  const { offset, limit } = normalizePagination(query.offset, query.limit, {
    defaultLimit: 20,
    maxLimit: 100,
  });
  const archived = query.archived === true || query.archived === "true" || query.archived === "1";
  const keyword = typeof query.keyword === "string" ? query.keyword.trim() : undefined;

  const [settings, permissions] = await Promise.all([
    readImSettings(db),
    resolveUserPermissions(userId, db),
  ]);
  const validAuthor = await readValidAuthorUser(settings.authorUserId, db);
  const role = resolveImRole(userId, settings);
  const effectiveEnabled =
    Boolean(validAuthor) &&
    settings.authorEpoch > 0 &&
    (role === "author" || permissions.modules.contact_author);
  const officialProfile = validAuthor ? resolveEffectiveOfficialProfile(settings, validAuthor) : null;

  if (archived) {
    const page = await listUserArchivedConversationsPage(
      {
        userId,
        currentAuthorEpoch: effectiveEnabled ? settings.authorEpoch : -1,
        currentAuthorUserId: effectiveEnabled ? settings.authorUserId : null,
        offset,
        limit,
      },
      db,
    );
    const membersMap = await readMembersByConversationIds(page.rows.map((r) => r.id), db);
    const epochs = page.rows.map((r) => r.author_epoch ?? 0).filter((e) => e > 0);
    const snapshotsMap = await readChannelProfileSnapshots(epochs, db);
    const peerUserIds = page.rows
      .map((r) => (r.owner_user_id === userId ? r.author_user_id : r.owner_user_id))
      .filter((x): x is string => Boolean(x));
    const usersMap = await readImUsersByIds(peerUserIds, db);
    const ownerConvIds = page.rows.filter((r) => r.owner_user_id === userId).map((r) => r.id);
    const ownerLatestMap = ownerConvIds.length
      ? await readLatestVisibleMessageByConversationIds(ownerConvIds, false, db)
      : new Map<string, ImLastMessageSummary | null>();

    const list = page.rows.map((conv) =>
      buildConversationDto({
        conv,
        viewerUserId: userId,
        settings,
        members: membersMap.get(conv.id) ?? [],
        effectiveOfficialProfile: officialProfile,
        usersMap,
        snapshotsMap,
        ...(conv.owner_user_id === userId
          ? { hasLastMessageOverride: true, lastMessageOverride: ownerLatestMap.get(conv.id) ?? null }
          : {}),
      }),
    );
    return buildPaginatedList(list, page.total, offset, limit);
  }

  // 非归档活跃列表
  if (!effectiveEnabled || !validAuthor || !officialProfile) {
    return buildPaginatedList([], 0, offset, limit);
  }

  if (role === "author") {
    const page = await listAuthorConversationsPage(
      {
        authorUserId: validAuthor.id,
        authorEpoch: settings.authorEpoch,
        archived: false,
        keyword,
        offset,
        limit,
      },
      db,
    );
    const membersMap = await readMembersByConversationIds(page.rows.map((r) => r.id), db);
    const ownerIds = page.rows.map((r) => r.owner_user_id).filter((x): x is string => Boolean(x));
    const usersMap = await readImUsersByIds(ownerIds, db);
    const mutesMap = await readActiveMutesByUserIds(ownerIds, Date.now(), db);
    const latestMap = await readLatestVisibleMessageByConversationIds(page.rows.map((r) => r.id), true, db);
    const list = page.rows.map((conv) =>
      buildConversationDto({
        conv,
        viewerUserId: validAuthor.id,
        settings,
        members: membersMap.get(conv.id) ?? [],
        effectiveOfficialProfile: officialProfile,
        usersMap,
        snapshotsMap: new Map(),
        mutesMap,
        includeMute: true,
        hasLastMessageOverride: true,
        lastMessageOverride: latestMap.get(conv.id) ?? null,
      }),
    );
    return buildPaginatedList(list, page.total, offset, limit);
  }

  // 普通用户：当前官方渠道永远置顶且最多 1 行（未建会话时返回虚拟行）
  if (offset > 0) {
    return buildPaginatedList([], 1, offset, limit);
  }

  const realConv = await readAuthorConversationByOwner(settings.authorEpoch, userId, db);
  if (!realConv) {
    const virtualDto = buildVirtualOfficialConversationDto(userId, settings, officialProfile);
    return buildPaginatedList([virtualDto], 1, offset, limit);
  }

  const members = await readConversationMembers(realConv.id, db);
  const latestMap = await readLatestVisibleMessageByConversationIds([realConv.id], false, db);
  const dto = buildConversationDto({
    conv: realConv,
    viewerUserId: userId,
    settings,
    members,
    effectiveOfficialProfile: officialProfile,
    usersMap: new Map([[validAuthor.id, validAuthor]]),
    snapshotsMap: new Map(),
    hasLastMessageOverride: true,
    lastMessageOverride: latestMap.get(realConv.id) ?? null,
  });
  return buildPaginatedList([dto], 1, offset, limit);
}

export async function listAdminConversations(
  query: {
    offset?: unknown;
    limit?: unknown;
    keyword?: unknown;
    filter?: unknown;
  },
  db: DbTransaction = getAppDb(),
): Promise<PaginatedListData<ImConversationDto> & { authorEpoch: number; authorUserId: string | null }> {
  const { offset, limit } = normalizePagination(query.offset, query.limit, {
    defaultLimit: 20,
    maxLimit: 100,
  });
  const settings = await readImSettings(db);
  const author = await assertAdminImAuthorAvailable(settings, db);
  const officialProfile = resolveEffectiveOfficialProfile(settings, author);

  const keyword = typeof query.keyword === "string" ? query.keyword.trim() : undefined;
  const filter = typeof query.filter === "string" ? query.filter.trim().toLowerCase() : "all";
  const onlyUnread = filter === "unread";
  const onlyMuted = filter === "muted";
  const onlyOnlineUserIds = filter === "online" ? imPresenceService.getOnlineUserIds() : null;

  const page = await listAuthorConversationsPage(
    {
      authorUserId: author.id,
      authorEpoch: settings.authorEpoch,
      archived: false,
      keyword,
      onlyUnread,
      onlyMuted,
      onlyOnlineUserIds,
      offset,
      limit,
    },
    db,
  );

  const membersMap = await readMembersByConversationIds(page.rows.map((r) => r.id), db);
  const ownerIds = page.rows.map((r) => r.owner_user_id).filter((x): x is string => Boolean(x));
  const usersMap = await readImUsersByIds(ownerIds, db);
  const mutesMap = await readActiveMutesByUserIds(ownerIds, Date.now(), db);
  const latestMap = await readLatestVisibleMessageByConversationIds(page.rows.map((r) => r.id), true, db);

  const list = page.rows.map((conv) =>
    buildConversationDto({
      conv,
      viewerUserId: author.id,
      settings,
      members: membersMap.get(conv.id) ?? [],
      effectiveOfficialProfile: officialProfile,
      usersMap,
      snapshotsMap: new Map(),
      mutesMap,
      includeMute: true,
      hasLastMessageOverride: true,
      lastMessageOverride: latestMap.get(conv.id) ?? null,
    }),
  );

  return {
    ...buildPaginatedList(list, page.total, offset, limit),
    authorEpoch: settings.authorEpoch,
    authorUserId: author.id,
  };
}

/** 校验 Admin 是否有权操作指定会话（必须属于当前绑定作者的当前 epoch，禁止访问前任作者历史）。 */
export async function assertAdminConversationScope(
  conversationId: string,
  db: DbTransaction = getAppDb(),
): Promise<{ authorUserId: string; conversation: ImConversationRow; settings: ImSettingsRecord }> {
  const settings = await readImSettings(db);
  const author = await assertAdminImAuthorAvailable(settings, db);
  const conv = await readConversationById(conversationId, db);
  if (!conv) throw new ImError("IM_NOT_FOUND", "会话不存在", 404);
  if (
    conv.type !== "author" ||
    conv.author_user_id !== author.id ||
    conv.author_epoch !== settings.authorEpoch
  ) {
    throw new ImError("IM_FORBIDDEN", "无权访问前任作者或其他非当前活跃会话", 403);
  }
  const ownerUser = conv.owner_user_id ? await readImUserById(conv.owner_user_id, db) : null;
  if (!ownerUser) {
    // 账号注销不丢历史，仍允许查看
  }
  return { authorUserId: author.id, conversation: conv, settings };
}
