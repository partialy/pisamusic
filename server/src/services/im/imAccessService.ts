import type { DbTransaction } from "../../db/core/types";
import { readValidAuthorUser } from "./imConfigService";
import {
  ImError,
  type ImConversationType,
  type ImRole,
  type ImSettingsRecord,
} from "./imTypes";

export interface ImConversationAccessContext {
  id: string;
  type: ImConversationType;
  authorEpoch: number | null;
  ownerUserId: string | null;
  authorUserId: string | null;
}

export interface ConversationPolicy {
  readonly type: ImConversationType;
  assertCanCreate(actorUserId: string, settings: ImSettingsRecord): void;
  assertCanRead(actorUserId: string, conv: ImConversationAccessContext, isMember: boolean): void;
  assertCanSend(actorUserId: string, conv: ImConversationAccessContext, isMember: boolean, settings: ImSettingsRecord): void;
  isArchived(conv: ImConversationAccessContext, settings: ImSettingsRecord): boolean;
}

export function resolveImRole(userId: string | null | undefined, settings: ImSettingsRecord): ImRole {
  if (!userId) return "guest";
  if (settings.authorUserId && settings.authorUserId === userId) return "author";
  return "user";
}

export function assertSupportedConversationType(type: unknown): "author" {
  if (type === undefined || type === null || type === "" || type === "author") {
    return "author";
  }
  throw new ImError("IM_FORBIDDEN", "当前版本仅支持联系作者会话类型", 403);
}

export const AuthorConversationPolicy: ConversationPolicy = {
  type: "author",
  assertCanCreate(actorUserId, settings) {
    if (!settings.enabled) {
      throw new ImError("IM_DISABLED", "联系作者功能暂未开放", 403);
    }
    if (!settings.authorUserId || settings.authorEpoch <= 0) {
      throw new ImError("IM_AUTHOR_UNAVAILABLE", "当前暂未配置可用作者账号", 400);
    }
    if (settings.authorUserId === actorUserId) {
      throw new ImError("IM_FORBIDDEN", "作者账号不可与自己发起联系作者会话", 403);
    }
  },
  assertCanRead(actorUserId, conv, isMember) {
    if (conv.type !== "author") {
      throw new ImError("IM_FORBIDDEN", "不支持的会话类型", 403);
    }
    if (!isMember) {
      throw new ImError("IM_FORBIDDEN", "无权访问该会话", 403);
    }
    if (conv.ownerUserId !== actorUserId && conv.authorUserId !== actorUserId) {
      throw new ImError("IM_FORBIDDEN", "无权访问该会话", 403);
    }
  },
  assertCanSend(actorUserId, conv, isMember, settings) {
    this.assertCanRead(actorUserId, conv, isMember);
    if (!settings.enabled) {
      throw new ImError("IM_DISABLED", "联系作者功能已关闭，暂不可发送消息", 403);
    }
    if (!settings.authorUserId || settings.authorEpoch <= 0) {
      throw new ImError("IM_AUTHOR_UNAVAILABLE", "当前作者账号不可用", 400);
    }
    if (this.isArchived(conv, settings)) {
      throw new ImError("IM_ARCHIVED", "该会话为历史归档记录，仅支持查阅不可继续发送", 403);
    }
  },
  isArchived(conv, settings) {
    if (conv.type !== "author") return true;
    return (
      !settings.authorUserId ||
      settings.authorEpoch <= 0 ||
      conv.authorEpoch !== settings.authorEpoch ||
      conv.authorUserId !== settings.authorUserId
    );
  },
};

export function resolveConversationPolicy(type: unknown): ConversationPolicy {
  assertSupportedConversationType(type);
  return AuthorConversationPolicy;
}

export async function assertImEnabledAndAuthorAvailable(
  settings: ImSettingsRecord,
  db: DbTransaction,
) {
  if (!settings.enabled) {
    throw new ImError("IM_DISABLED", "联系作者功能暂未开放", 403);
  }
  const author = await readValidAuthorUser(settings.authorUserId, db);
  if (!author || settings.authorEpoch <= 0) {
    throw new ImError("IM_AUTHOR_UNAVAILABLE", "当前作者账号不可用或已被封禁", 400);
  }
  return author;
}

export async function assertAdminImAuthorAvailable(
  settings: ImSettingsRecord,
  db: DbTransaction,
) {
  const author = await readValidAuthorUser(settings.authorUserId, db);
  if (!author || settings.authorEpoch <= 0) {
    throw new ImError("IM_AUTHOR_UNAVAILABLE", "尚未绑定有效作者账号或作者账号已被封禁", 400);
  }
  return author;
}
