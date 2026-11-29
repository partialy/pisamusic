import crypto from "node:crypto";
import type { PaginatedListData } from "../types/response";
import { buildPaginatedList, normalizePagination } from "../utils/pagination";
import { getAppDb } from "./appDb";
import {
  sanitizeSongSnapshot,
  type ListenTogetherMemberLeaveReason,
  type ListenTogetherRoomEndReason,
  type ListenTogetherSong,
  type ListenTogetherSongSnapshot,
  type ListenTogetherStatus,
  type ListenTogetherSocketUser,
} from "../realtime/listenTogether/listenTogetherTypes";

export type AdminRoomMemberHistoryItem = {
  id: string;
  userId: string;
  username: string;
  nickname: string;
  avatarUrl: string;
  role: "host" | "member";
  joinedAt: number;
  lastSeenAt: number;
  leftAt: number | null;
  leaveReason: string | null;
};

export type AdminRoomHistoryListItem = {
  recordId: string;
  roomId: string;
  roomName: string;
  lifecycleStatus: "active" | "closed";
  initialHost: ListenTogetherSocketUser;
  finalHost: ListenTogetherSocketUser;
  maxPeople: number;
  memberOperation: boolean;
  peakPeople: number;
  totalJoinCount: number;
  uniquePeople: number;
  uniqueMembers?: number;
  finalPeople: number;
  createdAt: number;
  updatedAt: number;
  endedAt: number | null;
  durationMs: number;
  endReason: ListenTogetherRoomEndReason | null;
  endedByAdmin: string | null;
  lastSong: ListenTogetherSongSnapshot | null;
  finalPlaybackStatus: ListenTogetherStatus;
  finalPosition: number;
};

export type AdminRoomHistoryDetail = AdminRoomHistoryListItem & {
  members: AdminRoomMemberHistoryItem[];
};

export type AdminRoomHistoryQuery = {
  keyword?: string;
  endReason?: string;
  startedAt?: number;
  endedAt?: number;
  startFrom?: number;
  startTo?: number;
  offset: number;
  limit: number;
};

function parseJsonSafe<T>(raw: string | null | undefined, fallback: T): T {
  if (!raw) return fallback;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return fallback;
  }
}

export async function openRoomRecord(input: {
  id: string;
  roomId: string;
  roomName: string;
  host: ListenTogetherSocketUser;
  maxPeople: number;
  memberOperation: boolean;
  createdAt: number;
}): Promise<void> {
  const db = getAppDb();
  const hostJson = JSON.stringify(input.host);
  const memberId = crypto.randomUUID();

  return (await db.transaction(async () => {
    (await db.execute(`INSERT INTO listen_together_room_records (
        id, room_id, room_name, lifecycle_status,
        initial_host_user_id, initial_host_snapshot_json,
        final_host_user_id, final_host_snapshot_json,
        max_people, member_operation,
        peak_people, total_join_count, unique_people, final_people,
        last_song_snapshot_json, final_playback_status, final_position,
        created_at, updated_at, ended_at, end_reason, ended_by_admin
      ) VALUES (
        ?, ?, ?, 'active',
        ?, ?,
        ?, ?,
        ?, ?,
        1, 1, 1, 1,
        NULL, 'paused', 0,
        ?, ?, NULL, NULL, NULL
      )`, [input.id, input.roomId, input.roomName, input.host.userId, hostJson, input.host.userId, hostJson, input.maxPeople, input.memberOperation ? 1 : 0, input.createdAt, input.createdAt]));

    (await db.execute(`INSERT INTO listen_together_room_members (
        id, room_record_id, user_id, user_snapshot_json,
        role, joined_at, last_seen_at, left_at, leave_reason
      ) VALUES (
        ?, ?, ?, ?,
        'host', ?, ?, NULL, NULL
      )`, [memberId, input.id, input.host.userId, hostJson, input.createdAt, input.createdAt]));


  }));
}

export async function recordMemberJoined(input: {
  roomRecordId: string;
  user: ListenTogetherSocketUser;
  role: "host" | "member";
  joinedAt: number;
}): Promise<void> {
  const db = getAppDb();
  const userJson = JSON.stringify(input.user);
  const memberId = crypto.randomUUID();

  return (await db.transaction(async () => {
    // If there is already an open segment for this user in this room, close it first
    (await db.execute(`UPDATE listen_together_room_members
       SET left_at = ?, leave_reason = 'replace_existing'
       WHERE room_record_id = ? AND user_id = ? AND left_at IS NULL`, [input.joinedAt, input.roomRecordId, input.user.userId]));

    (await db.execute(`INSERT INTO listen_together_room_members (
        id, room_record_id, user_id, user_snapshot_json,
        role, joined_at, last_seen_at, left_at, leave_reason
      ) VALUES (
        ?, ?, ?, ?,
        ?, ?, ?, NULL, NULL
      )`, [memberId, input.roomRecordId, input.user.userId, userJson, input.role, input.joinedAt, input.joinedAt]));

    const openCountRow = (await db.queryOne(`SELECT COUNT(*) as cnt FROM listen_together_room_members WHERE room_record_id = ? AND left_at IS NULL`, [input.roomRecordId])) as { cnt: number };
    const uniqueCountRow = (await db.queryOne(`SELECT COUNT(DISTINCT user_id) as cnt FROM listen_together_room_members WHERE room_record_id = ?`, [input.roomRecordId])) as { cnt: number };
    const totalJoinsRow = (await db.queryOne(`SELECT COUNT(*) as cnt FROM listen_together_room_members WHERE room_record_id = ?`, [input.roomRecordId])) as { cnt: number };

    // MySQL 的 MAX() 只有聚合（单参）形态，标量取大值必须用 GREATEST，否则预处理阶段直接 1064。
    const peakExpr = db.dialect === "mysql" ? "GREATEST(peak_people, ?)" : "MAX(peak_people, ?)";
    (await db.execute(`UPDATE listen_together_room_records
       SET peak_people = ${peakExpr},
           total_join_count = ?,
           unique_people = ?,
           final_people = ?,
           updated_at = ?
       WHERE id = ?`, [openCountRow.cnt, totalJoinsRow.cnt, uniqueCountRow.cnt, openCountRow.cnt, input.joinedAt, input.roomRecordId]));


  }));
}

export async function recordMemberLeft(input: {
  roomRecordId: string;
  userId: string;
  leftAt: number;
  leaveReason: ListenTogetherMemberLeaveReason;
}): Promise<void> {
  const db = getAppDb();
  return (await db.transaction(async () => {
    (await db.execute(`UPDATE listen_together_room_members
       SET left_at = ?, leave_reason = ?
       WHERE room_record_id = ? AND user_id = ? AND left_at IS NULL`, [input.leftAt, input.leaveReason, input.roomRecordId, input.userId]));

    const openCountRow = (await db.queryOne(`SELECT COUNT(*) as cnt FROM listen_together_room_members WHERE room_record_id = ? AND left_at IS NULL`, [input.roomRecordId])) as { cnt: number };

    (await db.execute(`UPDATE listen_together_room_records
       SET final_people = ?,
           updated_at = ?
       WHERE id = ?`, [openCountRow.cnt, input.leftAt, input.roomRecordId]));


  }));
}

export async function touchMemberLastSeen(input: {
  roomRecordId: string;
  userId: string;
  lastSeenAt: number;
}): Promise<void> {
  const db = getAppDb();
  (await db.execute(`UPDATE listen_together_room_members
     SET last_seen_at = ?
     WHERE room_record_id = ? AND user_id = ? AND left_at IS NULL`, [input.lastSeenAt, input.roomRecordId, input.userId]));
}

export async function updateRoomRecordSnapshot(input: {
  roomRecordId: string;
  roomName?: string;
  host?: ListenTogetherSocketUser;
  maxPeople?: number;
  memberOperation?: boolean;
  song?: ListenTogetherSong | null;
  playbackStatus?: ListenTogetherStatus;
  position?: number;
  updatedAt: number;
}): Promise<void> {
  const db = getAppDb();
  const sets: string[] = ["updated_at = ?"];
  const params: (string | number | null)[] = [input.updatedAt];

  if (input.roomName !== undefined) {
    sets.push("room_name = ?");
    params.push(input.roomName);
  }
  if (input.host !== undefined) {
    sets.push("final_host_user_id = ?");
    sets.push("final_host_snapshot_json = ?");
    params.push(input.host.userId, JSON.stringify(input.host));
  }
  if (input.maxPeople !== undefined) {
    sets.push("max_people = ?");
    params.push(input.maxPeople);
  }
  if (input.memberOperation !== undefined) {
    sets.push("member_operation = ?");
    params.push(input.memberOperation ? 1 : 0);
  }
  if (input.song !== undefined) {
    sets.push("last_song_snapshot_json = ?");
    const sanitized = sanitizeSongSnapshot(input.song);
    params.push(sanitized ? JSON.stringify(sanitized) : null);
  }
  if (input.playbackStatus !== undefined) {
    sets.push("final_playback_status = ?");
    params.push(input.playbackStatus);
  }
  if (input.position !== undefined) {
    sets.push("final_position = ?");
    params.push(input.position);
  }

  params.push(input.roomRecordId);
  (await db.execute(`UPDATE listen_together_room_records SET ${sets.join(", ")} WHERE id = ?`, [...params]));
}

export async function closeRoomRecord(input: {
  roomRecordId: string;
  endedAt: number;
  endReason: ListenTogetherRoomEndReason;
  endedByAdmin?: string;
  finalHost?: ListenTogetherSocketUser;
  lastSong?: ListenTogetherSong | null;
  finalPlaybackStatus?: ListenTogetherStatus;
  finalPosition?: number;
}): Promise<void> {
  const db = getAppDb();
  return (await db.transaction(async () => {
    const leaveReason = input.endReason === "admin_dissolved" ? "admin_dissolved" : "left";

    // Close any unclosed member segments
    (await db.execute(`UPDATE listen_together_room_members
       SET left_at = ?, leave_reason = COALESCE(leave_reason, ?)
       WHERE room_record_id = ? AND left_at IS NULL`, [input.endedAt, leaveReason, input.roomRecordId]));

    const sets: string[] = [
      "lifecycle_status = 'closed'",
      "ended_at = ?",
      "end_reason = ?",
      "ended_by_admin = ?",
      "final_people = 0",
      "updated_at = ?",
    ];
    const params: (string | number | null)[] = [
      input.endedAt,
      input.endReason,
      input.endedByAdmin || null,
      input.endedAt,
    ];

    if (input.finalHost) {
      sets.push("final_host_user_id = ?");
      sets.push("final_host_snapshot_json = ?");
      params.push(input.finalHost.userId, JSON.stringify(input.finalHost));
    }
    if (input.lastSong !== undefined) {
      sets.push("last_song_snapshot_json = ?");
      const sanitized = sanitizeSongSnapshot(input.lastSong);
      params.push(sanitized ? JSON.stringify(sanitized) : null);
    }
    if (input.finalPlaybackStatus !== undefined) {
      sets.push("final_playback_status = ?");
      params.push(input.finalPlaybackStatus);
    }
    if (input.finalPosition !== undefined) {
      sets.push("final_position = ?");
      params.push(input.finalPosition);
    }

    params.push(input.roomRecordId);
    (await db.execute(`UPDATE listen_together_room_records SET ${sets.join(", ")} WHERE id = ?`, [...params]));


  }));
}

export async function closeStaleActiveRoomRecords(endedAt: number): Promise<number> {
  const db = getAppDb();
  return (await db.transaction(async () => {
    const activeRows = (await db.query(`SELECT id FROM listen_together_room_records WHERE lifecycle_status = 'active'`, [])) as { id: string }[];

    if (activeRows.length === 0) {

      return 0;
    }

    for (const row of activeRows) {
      (await db.execute(`UPDATE listen_together_room_members
         SET left_at = ?, leave_reason = 'server_restart'
         WHERE room_record_id = ? AND left_at IS NULL`, [endedAt, row.id]));

      (await db.execute(`UPDATE listen_together_room_records
         SET lifecycle_status = 'closed',
             ended_at = ?,
             end_reason = 'server_restart',
             final_people = 0,
             updated_at = ?
         WHERE id = ?`, [endedAt, endedAt, row.id]));
    }


    return activeRows.length;
  }));
}

type DbRoomRecordRow = {
  id: string;
  room_id: string;
  room_name: string;
  lifecycle_status: "active" | "closed";
  initial_host_user_id: string;
  initial_host_snapshot_json: string;
  final_host_user_id: string;
  final_host_snapshot_json: string;
  max_people: number;
  member_operation: number;
  peak_people: number;
  total_join_count: number;
  unique_people: number;
  final_people: number;
  last_song_snapshot_json: string | null;
  final_playback_status: ListenTogetherStatus;
  final_position: number;
  created_at: number;
  updated_at: number;
  ended_at: number | null;
  end_reason: ListenTogetherRoomEndReason | null;
  ended_by_admin: string | null;
};

type DbRoomMemberRow = {
  id: string;
  room_record_id: string;
  user_id: string;
  user_snapshot_json: string;
  role: "host" | "member";
  joined_at: number;
  last_seen_at: number;
  left_at: number | null;
  leave_reason: string | null;
};

function mapRowToItem(row: DbRoomRecordRow): AdminRoomHistoryListItem {
  const initialHost = parseJsonSafe<ListenTogetherSocketUser>(
    row.initial_host_snapshot_json,
    { userId: row.initial_host_user_id, username: "", nickname: "", avatarUrl: "" },
  );
  const finalHost = parseJsonSafe<ListenTogetherSocketUser>(
    row.final_host_snapshot_json,
    initialHost,
  );
  const lastSong = parseJsonSafe<ListenTogetherSongSnapshot | null>(
    row.last_song_snapshot_json,
    null,
  );
  const endedAt = row.ended_at;
  const durationMs = endedAt ? Math.max(0, endedAt - row.created_at) : Math.max(0, row.updated_at - row.created_at);

  return {
    recordId: row.id,
    roomId: row.room_id,
    roomName: row.room_name,
    lifecycleStatus: row.lifecycle_status,
    initialHost,
    finalHost,
    maxPeople: row.max_people,
    memberOperation: Boolean(row.member_operation),
    peakPeople: row.peak_people,
    totalJoinCount: row.total_join_count,
    uniquePeople: row.unique_people,
    uniqueMembers: row.unique_people,
    finalPeople: row.final_people,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
    endedAt,
    durationMs,
    endReason: row.end_reason,
    endedByAdmin: row.ended_by_admin,
    lastSong,
    finalPlaybackStatus: row.final_playback_status,
    finalPosition: row.final_position,
  };
}

export async function listRoomHistory(
  query: AdminRoomHistoryQuery,
): Promise<PaginatedListData<AdminRoomHistoryListItem>> {
  const db = getAppDb();
  const conditions: string[] = [];
  const params: (string | number)[] = [];

  if (query.keyword && query.keyword.trim()) {
    const kw = `%${query.keyword.trim()}%`;
    conditions.push(
      `(room_id LIKE ? OR room_name LIKE ? OR id LIKE ? OR final_host_user_id LIKE ? OR initial_host_snapshot_json LIKE ? OR final_host_snapshot_json LIKE ?)`,
    );
    params.push(kw, kw, kw, kw, kw, kw);
  }

  if (query.endReason && query.endReason.trim()) {
    conditions.push("end_reason = ?");
    params.push(query.endReason.trim());
  }

  const minStartedAt = query.startFrom ?? query.startedAt;
  if (typeof minStartedAt === "number" && Number.isFinite(minStartedAt)) {
    conditions.push("created_at >= ?");
    params.push(minStartedAt);
  }

  const maxEndedAt = query.startTo ?? query.endedAt;
  if (typeof maxEndedAt === "number" && Number.isFinite(maxEndedAt)) {
    conditions.push("created_at <= ?");
    params.push(maxEndedAt);
  }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(" AND ")}` : "";

  const countRow = (await db.queryOne(`SELECT COUNT(*) as total FROM listen_together_room_records ${whereClause}`, [...params])) as { total: number };

  const { offset, limit } = normalizePagination(query.offset, query.limit);

  const rows = (await db.query(`SELECT * FROM listen_together_room_records
       ${whereClause}
       ORDER BY ended_at DESC, id DESC
       LIMIT ? OFFSET ?`, [...params, limit, offset])) as unknown as DbRoomRecordRow[];

  return buildPaginatedList(rows.map(mapRowToItem), countRow.total, offset, limit);
}

export async function readRoomHistoryDetail(roomRecordId: string): Promise<AdminRoomHistoryDetail | null> {
  const db = getAppDb();
  const recordRow = (await db.queryOne(`SELECT * FROM listen_together_room_records WHERE id = ?`, [roomRecordId])) as unknown as DbRoomRecordRow | undefined;

  if (!recordRow) return null;

  const memberRows = (await db.query(`SELECT * FROM listen_together_room_members
       WHERE room_record_id = ?
       ORDER BY joined_at ASC`, [roomRecordId])) as unknown as DbRoomMemberRow[];

  const members: AdminRoomMemberHistoryItem[] = memberRows.map((row) => {
    const user = parseJsonSafe<ListenTogetherSocketUser>(row.user_snapshot_json, {
      userId: row.user_id,
      username: "",
      nickname: "",
      avatarUrl: "",
    });
    return {
      id: row.id,
      userId: row.user_id,
      username: user.username,
      nickname: user.nickname,
      avatarUrl: user.avatarUrl,
      role: row.role,
      joinedAt: row.joined_at,
      lastSeenAt: row.last_seen_at,
      leftAt: row.left_at,
      leaveReason: row.leave_reason,
    };
  });

  return {
    ...mapRowToItem(recordRow),
    members,
  };
}
