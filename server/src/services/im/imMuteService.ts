import type { DbTransaction } from "../../db/core/types";
import { getAppDb } from "../../db/appDb";
import {
  deleteUserMuteRow,
  listUserMutesPage,
  upsertUserMuteRow,
} from "../../db/imStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import type { PaginatedListData } from "../../types/response";
import { readUserActiveMute } from "./imConfigService";
import {
  readImUserById,
  readImUsersByIds,
  resolveNormalUserPeerProfile,
} from "./imProfileService";
import { ImError, type ImMuteInfo, type ImPeerProfile } from "./imTypes";
import { sendTemplatedNotification } from "../notificationService";

function formatUtc8(ts: number): string {
  return new Date(ts + 8 * 3600_000).toISOString().slice(0, 16).replace("T", " ");
}

export interface AdminImMuteListItem {
  userId: string;
  user: ImPeerProfile;
  muted: boolean;
  mutedUntil: number | null;
  forever: boolean;
  reason: string;
  updatedBy: string;
  updatedAt: number;
}

export async function getAdminUserMute(
  userId: string,
  db: DbTransaction = getAppDb(),
): Promise<ImMuteInfo & { userId: string }> {
  const uid = userId.trim();
  if (!uid) throw new ImError("IM_INVALID_PARAM", "缺少用户 ID", 400);
  const info = await readUserActiveMute(uid, Date.now(), db);
  return { userId: uid, ...info };
}

export async function setAdminUserMute(
  userId: string,
  input: { mutedUntil?: unknown; reason?: unknown },
  operatorUsername: string,
  db: DbTransaction = getAppDb(),
): Promise<ImMuteInfo & { userId: string }> {
  const uid = userId.trim();
  if (!uid) throw new ImError("IM_INVALID_PARAM", "缺少用户 ID", 400);
  const user = await readImUserById(uid, db);
  if (!user) throw new ImError("IM_NOT_FOUND", "目标用户不存在", 404);

  const now = Date.now();
  let mutedUntil: number | null = null;
  if (input.mutedUntil !== undefined && input.mutedUntil !== null && String(input.mutedUntil).trim() !== "") {
    const parsed = Number(input.mutedUntil);
    if (!Number.isSafeInteger(parsed) || parsed <= now) {
      throw new ImError("IM_INVALID_PARAM", "限时禁言到期时间必须晚于当前时间", 400);
    }
    mutedUntil = parsed;
  }

  let reason = "";
  if (input.reason !== undefined && input.reason !== null) {
    if (typeof input.reason !== "string") {
      throw new ImError("IM_INVALID_PARAM", "禁言原因必须为文本", 400);
    }
    reason = input.reason.replace(/[\u0000-\u001F\u007F]/g, "").trim().slice(0, 200);
  }

  const saved = await upsertUserMuteRow(
    {
      userId: uid,
      mutedUntil,
      reason,
      updatedBy: operatorUsername,
      now,
    },
    db,
  );

  await sendTemplatedNotification({
    userId: uid,
    templateCode: "im_muted",
    dedupeKey: `im-mute:${uid}:${now}`,
    variables: {
      durationLabel: mutedUntil === null ? "永久限制" : `限制至 ${formatUtc8(mutedUntil)}`,
      reason: reason || "违反会话使用规范",
    },
    db,
  }).catch(() => undefined);

  return {
    userId: saved.user_id,
    muted: true,
    mutedUntil: saved.muted_until,
    forever: saved.muted_until === null,
    reason: saved.reason,
    updatedBy: saved.updated_by,
    updatedAt: saved.updated_at,
  };
}

export async function removeAdminUserMute(
  userId: string,
  db: DbTransaction = getAppDb(),
): Promise<{ userId: string; removed: boolean }> {
  const uid = userId.trim();
  if (!uid) throw new ImError("IM_INVALID_PARAM", "缺少用户 ID", 400);
  const removed = await deleteUserMuteRow(uid, db);
  if (removed) {
    const now = Date.now();
    await sendTemplatedNotification({
      userId: uid,
      templateCode: "im_unmuted",
      dedupeKey: `im-unmute:${uid}:${now}`,
      variables: {
        operatedAt: formatUtc8(now),
      },
      db,
    }).catch(() => undefined);
  }
  return { userId: uid, removed };
}

export async function listAdminUserMutes(
  query: { keyword?: unknown; activeOnly?: unknown; offset?: unknown; limit?: unknown },
  db: DbTransaction = getAppDb(),
): Promise<PaginatedListData<AdminImMuteListItem>> {
  const { offset, limit } = normalizePagination(query.offset, query.limit, {
    defaultLimit: 20,
    maxLimit: 100,
  });
  const keyword = typeof query.keyword === "string" ? query.keyword.trim() : undefined;
  const activeOnly = query.activeOnly === "false" || query.activeOnly === false ? false : true;
  const now = Date.now();
  const page = await listUserMutesPage({ keyword, activeOnly, now, offset, limit }, db);
  const users = await readImUsersByIds(page.rows.map((r) => r.user_id), db);

  const list: AdminImMuteListItem[] = page.rows.map((row) => {
    const active = row.muted_until === null || row.muted_until > now;
    return {
      userId: row.user_id,
      user: resolveNormalUserPeerProfile(users.get(row.user_id) ?? null, row.user_id),
      muted: active,
      mutedUntil: row.muted_until,
      forever: row.muted_until === null,
      reason: row.reason,
      updatedBy: row.updated_by,
      updatedAt: row.updated_at,
    };
  });

  return buildPaginatedList(list, page.total, offset, limit);
}
