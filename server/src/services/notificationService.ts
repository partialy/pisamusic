import { createHash, randomUUID } from "node:crypto";
import { getAppDb } from "../db/appDb";
import type { DbClient, DbTransaction } from "../db/core/types";
import {
  adminDeleteNotificationCampaign,
  adminSoftDeleteUserNotification,
  deleteStoredNotificationTemplate,
  getUserNotificationUnreadSummary,
  insertNotificationCampaign,
  insertUserNotification,
  listAdminUserNotifications,
  listNotificationCampaigns,
  listStoredNotificationTemplates,
  listTargetUserIds,
  listUserNotifications,
  markAllUserNotificationsRead,
  markUserNotificationRead,
  readStoredNotificationTemplate,
  readUserNotification,
  updateNotificationCampaignProgress,
  upsertNotificationTemplate,
  type NotificationCategory,
  type NotificationTargetType,
  type UserNotificationRow,
} from "../db/notificationStore";
import { normalizePagination } from "../utils/pagination";
import {
  BUILTIN_NOTIFICATION_TEMPLATES,
  BUILTIN_TEMPLATE_MAP,
  type NotificationTemplateVariable,
} from "./notificationTemplates";
import {
  extractPmDocSummary,
  interpolatePmDocText,
  isPmDocCardTone,
  parseStoredPmDoc,
  PmDocValidationError,
  renderPmDocTemplate,
  serializeStoredPmDoc,
  validatePmDocForPreset,
  type PmDoc,
  type PmDocBlock,
  type PmDocCardTone,
} from "./pmDocService";

export class NotificationError extends Error {
  constructor(
    message: string,
    public readonly status = 400,
    public readonly code = "INVALID_NOTIFICATION",
  ) {
    super(message);
  }
}

export type StartupNotificationSummary = {
  unreadCount: number;
  latestAt: number | null;
};

export type ClientNotificationListItem = {
  id: string;
  category: NotificationCategory;
  title: string;
  summary: string;
  tone: string;
  read: boolean;
  readAt: number | null;
  createdAt: number;
};

export type ClientNotificationDetail = ClientNotificationListItem & {
  templateCode: string | null;
  actionStatus?: "enabled" | "completed";
  actionLabel?: string | null;
  body: PmDoc;
};

export type AdminNotificationTemplateView = {
  code: string;
  category: NotificationCategory;
  name: string;
  description: string;
  tone: PmDocCardTone;
  titleTemplate: string;
  bodyDoc: PmDoc;
  variables: NotificationTemplateVariable[];
  supports20028RetryAction: boolean;
  retry20028ActionEnabled: boolean;
  retry20028ActionLabel: string;
  enabled: boolean;
  customized: boolean;
  updatedBy: string;
  updatedAt: number;
};

const VALID_CATEGORIES = new Set<NotificationCategory>(["system", "benefit", "interaction"]);
const VALID_TARGETS = new Set<NotificationTargetType>(["users", "vip", "all"]);
const RETRY_20028_TEMPLATE_CODE = "firefly_credential_20028";
const DEFAULT_RETRY_20028_LABEL = "重新校验并启用";
const RETRY_20028_URI_TEMPLATE = "pm://action/appeal_20028?credentialId={{credentialId}}&notificationId={{notificationId}}";

function extractRetry20028Config(doc: PmDoc): { enabled: boolean; label: string } {
  for (const block of doc.blocks) {
    if (block.type !== "action_bar") continue;
    const match = block.actions.find(a =>
      a.binding.default.startsWith("pm://action/appeal_20028"),
    );
    if (match) {
      return { enabled: true, label: match.label.trim() || DEFAULT_RETRY_20028_LABEL };
    }
  }
  return { enabled: false, label: DEFAULT_RETRY_20028_LABEL };
}

function applyRetry20028ActionToDoc(
  doc: PmDoc,
  enabled: boolean,
  label: string,
): PmDoc {
  const cleanLabel = label.trim().slice(0, 100) || DEFAULT_RETRY_20028_LABEL;
  const filteredBlocks = doc.blocks
    .map((block): PmDocBlock | null => {
      if (block.type !== "action_bar") return block;
      const kept = block.actions.filter(a => !a.binding.default.startsWith("pm://action/appeal_20028"));
      return kept.length ? { ...block, actions: kept } : null;
    })
    .filter((b): b is PmDocBlock => b !== null);

  if (!enabled) {
    if (filteredBlocks.length) return { ...doc, blocks: filteredBlocks };
    return {
      schemaVersion: doc.schemaVersion,
      blocks: [
        {
          type: "action_bar",
          actions: [
            {
              label: "前往萤火计划",
              binding: { default: "pm://action/open_page?page=credential_contribution&tab=mine" },
            },
          ],
        },
      ],
    };
  }

  const appealAction = {
    label: cleanLabel,
    binding: { default: RETRY_20028_URI_TEMPLATE },
  };
  const barIdx = filteredBlocks.findIndex(b => b.type === "action_bar");
  if (barIdx >= 0) {
    const bar = filteredBlocks[barIdx] as Extract<PmDocBlock, { type: "action_bar" }>;
    filteredBlocks[barIdx] = {
      ...bar,
      actions: [appealAction, ...bar.actions].slice(0, 4),
    };
  } else {
    filteredBlocks.push({ type: "action_bar", actions: [appealAction] });
  }
  return { ...doc, blocks: filteredBlocks };
}

function normalizeCategory(raw: unknown, allowAll = false): NotificationCategory | undefined {
  if (raw === undefined || raw === null || raw === "" || (allowAll && raw === "all")) return undefined;
  if (typeof raw === "string" && VALID_CATEGORIES.has(raw as NotificationCategory)) {
    return raw as NotificationCategory;
  }
  throw new NotificationError("通知分类不合法");
}

function normalizeTone(raw: unknown, fallback: PmDocCardTone = "brand"): PmDocCardTone {
  if (raw === undefined || raw === null || raw === "") return fallback;
  if (isPmDocCardTone(raw)) return raw;
  throw new NotificationError("通知语义色不合法");
}

function normalizeTitle(raw: unknown, label = "通知标题"): string {
  const text = typeof raw === "string" ? raw.trim() : "";
  if (!text) throw new NotificationError(`${label}不能为空`);
  if (text.length > 200) throw new NotificationError(`${label}不能超过 200 个字符`);
  return text;
}

function normalizeDedupeKey(raw?: string | null): string | null {
  if (!raw || !raw.trim()) return null;
  const trimmed = raw.trim();
  if (trimmed.length <= 64) return trimmed;
  return createHash("sha256").update(trimmed).digest("hex").slice(0, 64);
}

function toListItem(row: UserNotificationRow): ClientNotificationListItem {
  return {
    id: row.id,
    category: row.category,
    title: row.title,
    summary: row.summary,
    tone: row.tone,
    read: row.read_at !== null && row.read_at !== undefined,
    readAt: row.read_at === null || row.read_at === undefined ? null : Number(row.read_at),
    createdAt: Number(row.created_at),
  };
}

async function resolve20028ActionState(
  row: UserNotificationRow,
  db: DbClient,
): Promise<{ actionStatus?: "enabled" | "completed"; actionLabel?: string | null }> {
  if (row.template_code !== RETRY_20028_TEMPLATE_CODE) return {};
  const doc = parseStoredPmDoc(row.body_doc_json, "notification");
  if (!doc) return {};
  let credentialId = "";
  let actionLabel: string | null = null;
  for (const block of doc.blocks) {
    if (block.type !== "action_bar") continue;
    const match = block.actions.find(a => a.binding.default.startsWith("pm://action/appeal_20028"));
    if (match) {
      actionLabel = match.label;
      try {
        const parsed = new URL(match.binding.default);
        credentialId = (parsed.searchParams.get("credentialId") ?? "").trim();
      } catch {
        // ignore invalid uri
      }
      break;
    }
  }
  if (!actionLabel) return {};
  if (!credentialId) return { actionStatus: "enabled", actionLabel };
  const cred = await db.queryOne<{ enabled: number; last_error: string | null }>(
    "SELECT enabled,last_error FROM music_source_credentials WHERE id=? AND submitted_by_user_id=?",
    [credentialId, row.user_id],
  );
  if (!cred) return { actionStatus: "completed", actionLabel: "已启用" };
  if (Number(cred.enabled) === 1 && cred.last_error !== "error_20028") {
    return { actionStatus: "completed", actionLabel: "已启用" };
  }
  return { actionStatus: "enabled", actionLabel };
}

function toDetailItem(row: UserNotificationRow, actionState?: { actionStatus?: "enabled" | "completed"; actionLabel?: string | null }): ClientNotificationDetail {
  const body = parseStoredPmDoc(row.body_doc_json, "notification") ?? {
    schemaVersion: 1,
    blocks: [{ type: "paragraph", inlines: [{ type: "text", text: row.summary || row.title }] }],
  };
  return {
    ...toListItem(row),
    templateCode: row.template_code ?? null,
    actionStatus: actionState?.actionStatus,
    actionLabel: actionState?.actionLabel ?? null,
    body,
  };
}

/** 供启动聚合安全读取未读摘要，未登录返回 0，不抛错阻塞启动 */
export async function buildStartupNotificationSummary(
  userId: string | null,
  db: DbClient = getAppDb(),
): Promise<StartupNotificationSummary> {
  if (!userId) return { unreadCount: 0, latestAt: null };
  try {
    return await getUserNotificationUnreadSummary(userId, db);
  } catch (err) {
    console.warn("[notification] 冷启动读取未读摘要失败", err);
    return { unreadCount: 0, latestAt: null };
  }
}

export async function getClientNotificationSummary(
  userId: string,
  db: DbClient = getAppDb(),
): Promise<StartupNotificationSummary> {
  return getUserNotificationUnreadSummary(userId, db);
}

export async function listClientNotifications(
  userId: string,
  rawQuery: Record<string, unknown>,
  db: DbClient = getAppDb(),
) {
  const category = normalizeCategory(rawQuery.category, true);
  const unreadOnly = rawQuery.unreadOnly === "true" || rawQuery.unreadOnly === "1" || rawQuery.unreadOnly === true;
  const page = normalizePagination(rawQuery.offset, rawQuery.limit, { defaultLimit: 20, maxLimit: 50 });
  const [result, summary] = await Promise.all([
    listUserNotifications(userId, { offset: page.offset, limit: page.limit, category, unreadOnly }, db),
    getUserNotificationUnreadSummary(userId, db),
  ]);
  return {
    ...result,
    list: result.list.map(toListItem),
    unreadCount: summary.unreadCount,
  };
}

export async function getClientNotificationDetail(
  userId: string,
  id: string,
  markRead = true,
  db: DbClient = getAppDb(),
): Promise<ClientNotificationDetail> {
  const cleanId = id.trim();
  if (!cleanId) throw new NotificationError("通知编号无效");
  const row = await readUserNotification(userId, cleanId, db);
  if (!row) throw new NotificationError("通知不存在", 404, "NOTIFICATION_NOT_FOUND");
  if (markRead && row.read_at === null) {
    const now = Date.now();
    await markUserNotificationRead(userId, cleanId, now, db);
    row.read_at = now;
  }
  const actionState = await resolve20028ActionState(row, db);
  return toDetailItem(row, actionState);
}

export async function markClientNotificationRead(
  userId: string,
  id: string,
  db: DbClient = getAppDb(),
) {
  const cleanId = id.trim();
  if (!cleanId) throw new NotificationError("通知编号无效");
  const updated = await markUserNotificationRead(userId, cleanId, Date.now(), db);
  if (!updated) throw new NotificationError("通知不存在", 404, "NOTIFICATION_NOT_FOUND");
  const summary = await getUserNotificationUnreadSummary(userId, db);
  return { id: cleanId, ...summary };
}

export async function markAllClientNotificationsRead(
  userId: string,
  rawCategory?: unknown,
  db: DbClient = getAppDb(),
) {
  const category = normalizeCategory(rawCategory, true);
  const markedCount = await markAllUserNotificationsRead(userId, category, Date.now(), db);
  const summary = await getUserNotificationUnreadSummary(userId, db);
  return { markedCount, ...summary };
}

/** 合并内置模板与数据库自定义模板 */
export async function listAdminNotificationTemplates(
  db: DbClient = getAppDb(),
): Promise<AdminNotificationTemplateView[]> {
  const stored = await listStoredNotificationTemplates(db);
  const storedMap = new Map(stored.map((r) => [r.code, r]));
  return BUILTIN_NOTIFICATION_TEMPLATES.map((builtin) => {
    const custom = storedMap.get(builtin.code);
    const supports20028RetryAction = builtin.code === RETRY_20028_TEMPLATE_CODE;
    if (!custom) {
      const retryCfg = supports20028RetryAction ? extractRetry20028Config(builtin.bodyDoc) : { enabled: false, label: DEFAULT_RETRY_20028_LABEL };
      return {
        code: builtin.code,
        category: builtin.category,
        name: builtin.name,
        description: builtin.description,
        tone: builtin.tone,
        titleTemplate: builtin.titleTemplate,
        bodyDoc: builtin.bodyDoc,
        variables: builtin.variables,
        supports20028RetryAction,
        retry20028ActionEnabled: retryCfg.enabled,
        retry20028ActionLabel: retryCfg.label,
        enabled: true,
        customized: false,
        updatedBy: "",
        updatedAt: 0,
      };
    }
    const bodyDoc = parseStoredPmDoc(custom.body_doc_json, "notification") ?? builtin.bodyDoc;
    const retryCfg = supports20028RetryAction ? extractRetry20028Config(bodyDoc) : { enabled: false, label: DEFAULT_RETRY_20028_LABEL };
    return {
      code: builtin.code,
      category: custom.category,
      name: custom.name || builtin.name,
      description: custom.description || builtin.description,
      tone: isPmDocCardTone(custom.tone) ? custom.tone : builtin.tone,
      titleTemplate: custom.title_template,
      bodyDoc,
      variables: builtin.variables,
      supports20028RetryAction,
      retry20028ActionEnabled: retryCfg.enabled,
      retry20028ActionLabel: retryCfg.label,
      enabled: Number(custom.enabled) === 1,
      customized: true,
      updatedBy: custom.updated_by,
      updatedAt: Number(custom.updated_at),
    };
  });
}

export async function saveAdminNotificationTemplate(
  code: string,
  rawBody: Record<string, unknown>,
  operator: string,
  db: DbClient = getAppDb(),
): Promise<AdminNotificationTemplateView> {
  const builtin = BUILTIN_TEMPLATE_MAP.get(code);
  if (!builtin) throw new NotificationError("通知模板不存在", 404, "TEMPLATE_NOT_FOUND");

  const titleTemplate = normalizeTitle(rawBody.titleTemplate, "标题模板");
  const tone = normalizeTone(rawBody.tone, builtin.tone);
  const enabled = rawBody.enabled === undefined ? true : Boolean(rawBody.enabled);
  let bodyDoc: PmDoc;
  try {
    bodyDoc = validatePmDocForPreset(rawBody.bodyDoc, "notification");
  } catch (err) {
    if (err instanceof PmDocValidationError) throw new NotificationError(err.message, err.status);
    throw err;
  }

  if (rawBody.retry20028ActionEnabled !== undefined && code !== RETRY_20028_TEMPLATE_CODE) {
    throw new NotificationError("20028 重试触发动作仅对 firefly_credential_20028 模板有效");
  }
  if (code === RETRY_20028_TEMPLATE_CODE && (rawBody.retry20028ActionEnabled !== undefined || rawBody.retry20028ActionLabel !== undefined)) {
    const currentRetry = extractRetry20028Config(bodyDoc);
    const nextEnabled = rawBody.retry20028ActionEnabled === undefined ? currentRetry.enabled : Boolean(rawBody.retry20028ActionEnabled);
    const nextLabel = typeof rawBody.retry20028ActionLabel === "string" && rawBody.retry20028ActionLabel.trim()
      ? rawBody.retry20028ActionLabel.trim().slice(0, 100)
      : currentRetry.label;
    bodyDoc = applyRetry20028ActionToDoc(bodyDoc, nextEnabled, nextLabel);
  }

  const now = Date.now();
  await upsertNotificationTemplate(
    {
      code: builtin.code,
      category: builtin.category,
      name: builtin.name,
      description: builtin.description,
      title_template: titleTemplate,
      body_doc_json: serializeStoredPmDoc(bodyDoc),
      tone,
      variables_json: JSON.stringify(builtin.variables),
      enabled: enabled ? 1 : 0,
      updated_by: operator,
      updated_at: now,
    },
    db,
  );
  const list = await listAdminNotificationTemplates(db);
  return list.find((t) => t.code === builtin.code)!;
}

export async function setAdminNotificationTemplateEnabled(
  code: string,
  enabled: boolean,
  operator: string,
  db: DbClient = getAppDb(),
): Promise<AdminNotificationTemplateView> {
  const builtin = BUILTIN_TEMPLATE_MAP.get(code);
  if (!builtin) throw new NotificationError("通知模板不存在", 404, "TEMPLATE_NOT_FOUND");
  const stored = await readStoredNotificationTemplate(code, db);
  const now = Date.now();
  await upsertNotificationTemplate(
    {
      code: builtin.code,
      category: stored?.category ?? builtin.category,
      name: stored?.name || builtin.name,
      description: stored?.description || builtin.description,
      title_template: stored?.title_template ?? builtin.titleTemplate,
      body_doc_json: stored?.body_doc_json ?? serializeStoredPmDoc(builtin.bodyDoc),
      tone: stored?.tone ?? builtin.tone,
      variables_json: JSON.stringify(builtin.variables),
      enabled: enabled ? 1 : 0,
      updated_by: operator,
      updated_at: now,
    },
    db,
  );
  const list = await listAdminNotificationTemplates(db);
  return list.find((t) => t.code === builtin.code)!;
}

export async function resetAdminNotificationTemplate(
  code: string,
  db: DbClient = getAppDb(),
): Promise<AdminNotificationTemplateView> {
  const builtin = BUILTIN_TEMPLATE_MAP.get(code);
  if (!builtin) throw new NotificationError("通知模板不存在", 404, "TEMPLATE_NOT_FOUND");
  await deleteStoredNotificationTemplate(code, db);
  const list = await listAdminNotificationTemplates(db);
  return list.find((t) => t.code === builtin.code)!;
}

/** 业务事件统一发信入口（支持事务内或独立连接，幂等去重，异常不抛出破坏主业务） */
export async function sendTemplatedNotification(params: {
  userId: string;
  templateCode: string;
  variables: Record<string, string | number | null | undefined>;
  dedupeKey?: string;
  db?: DbTransaction;
}): Promise<{ sent: boolean; notificationId?: string }> {
  const db = params.db ?? getAppDb();
  const builtin = BUILTIN_TEMPLATE_MAP.get(params.templateCode);
  if (!builtin) {
    console.warn(`[notification] 未注册的模板 code=${params.templateCode}`);
    return { sent: false };
  }

  const stored = await readStoredNotificationTemplate(params.templateCode, db);
  if (stored && Number(stored.enabled) !== 1) {
    return { sent: false };
  }

  const titleTemplate = stored?.title_template ?? builtin.titleTemplate;
  const rawDoc = stored ? parseStoredPmDoc(stored.body_doc_json, "notification") ?? builtin.bodyDoc : builtin.bodyDoc;
  const tone = stored && isPmDocCardTone(stored.tone) ? stored.tone : builtin.tone;
  const category = stored?.category ?? builtin.category;

  const cleanVars: Record<string, string | number> = {};
  for (const [k, v] of Object.entries(params.variables)) {
    if (v !== null && v !== undefined) cleanVars[k] = v;
  }
  const renderedTitle = interpolatePmDocText(titleTemplate, cleanVars).trim().slice(0, 200) || builtin.name;
  const renderedDoc = renderPmDocTemplate(rawDoc, cleanVars, "notification");
  const summary = extractPmDocSummary(renderedDoc, 200);
  const id = randomUUID();
  const now = Date.now();

  const inserted = await insertUserNotification(
    {
      id,
      user_id: params.userId,
      category,
      template_code: params.templateCode,
      campaign_id: null,
      dedupe_key: normalizeDedupeKey(params.dedupeKey),
      title: renderedTitle,
      summary,
      body_doc_json: serializeStoredPmDoc(renderedDoc),
      tone,
      read_at: null,
      deleted_at: null,
      created_at: now,
    },
    db,
  );
  return inserted ? { sent: true, notificationId: id } : { sent: false };
}

/** 管理员手动发送定向/群发通知 */
export async function sendAdminNotificationCampaign(
  rawBody: Record<string, unknown>,
  operator: string,
  db: DbClient = getAppDb(),
) {
  const title = normalizeTitle(rawBody.title, "通知标题");
  const category = normalizeCategory(rawBody.category) ?? "system";
  const tone = normalizeTone(rawBody.tone, "brand");
  const targetType = rawBody.targetType as NotificationTargetType;
  if (!VALID_TARGETS.has(targetType)) {
    throw new NotificationError("目标受众类型不合法，仅支持指定用户、VIP 或全部用户");
  }
  const explicitUserIds = Array.isArray(rawBody.userIds)
    ? rawBody.userIds.filter((x): x is string => typeof x === "string")
    : [];
  if (targetType === "users" && explicitUserIds.length === 0) {
    throw new NotificationError("请至少选择一个接收用户");
  }
  if (targetType === "users" && explicitUserIds.length > 500) {
    throw new NotificationError("单次指定用户发送最多支持 500 人");
  }

  let bodyDoc: PmDoc;
  try {
    bodyDoc = validatePmDocForPreset(rawBody.bodyDoc, "notification");
  } catch (err) {
    if (err instanceof PmDocValidationError) throw new NotificationError(err.message, err.status);
    throw err;
  }

  const now = Date.now();
  const targetUserIds = await listTargetUserIds(targetType, explicitUserIds, now, db);
  if (targetUserIds.length === 0) {
    throw new NotificationError("未匹配到任何有效接收用户");
  }

  const campaignId = randomUUID();
  const serializedDoc = serializeStoredPmDoc(bodyDoc);
  const summary = extractPmDocSummary(bodyDoc, 200);

  await insertNotificationCampaign(
    {
      id: campaignId,
      title,
      category,
      tone,
      body_doc_json: serializedDoc,
      target_type: targetType,
      target_count: targetUserIds.length,
      sent_count: 0,
      status: "sending",
      operator,
      created_at: now,
    },
    db,
  );

  let sentCount = 0;
  const CHUNK = 100;
  for (let i = 0; i < targetUserIds.length; i += CHUNK) {
    const chunk = targetUserIds.slice(i, i + CHUNK);
    await db.transaction(async (tx) => {
      for (const uid of chunk) {
        const ok = await insertUserNotification(
          {
            id: randomUUID(),
            user_id: uid,
            category,
            template_code: null,
            campaign_id: campaignId,
            dedupe_key: normalizeDedupeKey(`campaign:${campaignId}`),
            title,
            summary,
            body_doc_json: serializedDoc,
            tone,
            read_at: null,
            deleted_at: null,
            created_at: now,
          },
          tx,
        );
        if (ok) sentCount += 1;
      }
    });
  }

  await updateNotificationCampaignProgress(campaignId, sentCount, "completed", db);
  return {
    id: campaignId,
    title,
    category,
    tone,
    targetType,
    targetCount: targetUserIds.length,
    sentCount,
    status: "completed",
    operator,
    createdAt: now,
  };
}

export async function listAdminNotificationCampaigns(
  rawQuery: Record<string, unknown>,
  db: DbClient = getAppDb(),
) {
  const category = normalizeCategory(rawQuery.category, true);
  const page = normalizePagination(rawQuery.offset, rawQuery.limit, { defaultLimit: 20, maxLimit: 100 });
  const result = await listNotificationCampaigns({ offset: page.offset, limit: page.limit, category }, db);
  return {
    ...result,
    list: result.list.map((row) => ({
      id: row.id,
      title: row.title,
      category: row.category,
      tone: row.tone,
      bodyDoc: parseStoredPmDoc(row.body_doc_json, "notification"),
      targetType: row.target_type,
      targetCount: Number(row.target_count),
      sentCount: Number(row.sent_count),
      status: row.status,
      operator: row.operator,
      createdAt: Number(row.created_at),
    })),
  };
}

export async function deleteAdminNotificationCampaign(
  id: string,
  db: DbClient = getAppDb(),
) {
  const cleanId = id.trim();
  if (!cleanId) throw new NotificationError("发送记录编号无效");
  const result = await adminDeleteNotificationCampaign(cleanId, Date.now(), db);
  if (!result.existed) {
    throw new NotificationError("发送记录不存在", 404, "CAMPAIGN_NOT_FOUND");
  }
  return { id: cleanId, deletedNotifications: result.deletedNotifications };
}

export async function listAdminNotificationRecords(
  rawQuery: Record<string, unknown>,
  db: DbClient = getAppDb(),
) {
  const category = normalizeCategory(rawQuery.category, true);
  const keyword = typeof rawQuery.keyword === "string" ? rawQuery.keyword.trim().slice(0, 100) : "";
  const userId = typeof rawQuery.userId === "string" ? rawQuery.userId.trim().slice(0, 64) : "";
  const campaignId = typeof rawQuery.campaignId === "string" ? rawQuery.campaignId.trim().slice(0, 64) : "";
  const readStatus =
    rawQuery.readStatus === "read" || rawQuery.readStatus === "unread" ? rawQuery.readStatus : undefined;
  const page = normalizePagination(rawQuery.offset, rawQuery.limit, { defaultLimit: 20, maxLimit: 100 });
  const result = await listAdminUserNotifications(
    {
      offset: page.offset,
      limit: page.limit,
      category,
      keyword: keyword || undefined,
      userId: userId || undefined,
      campaignId: campaignId || undefined,
      readStatus,
    },
    db,
  );
  return {
    ...result,
    list: result.list.map((row) => ({
      id: row.id,
      userId: row.user_id,
      username: row.user_username ?? "",
      nickname: (row.user_display_name ?? "").trim() || (row.user_username ?? ""),
      email: row.user_email ?? "",
      category: row.category,
      templateCode: row.template_code ?? null,
      campaignId: row.campaign_id ?? null,
      title: row.title,
      summary: row.summary,
      tone: row.tone,
      bodyDoc: parseStoredPmDoc(row.body_doc_json, "notification"),
      read: row.read_at !== null && row.read_at !== undefined,
      readAt: row.read_at === null || row.read_at === undefined ? null : Number(row.read_at),
      createdAt: Number(row.created_at),
    })),
  };
}

export async function deleteAdminNotificationRecord(
  id: string,
  db: DbClient = getAppDb(),
) {
  const cleanId = id.trim();
  if (!cleanId) throw new NotificationError("通知编号无效");
  const deleted = await adminSoftDeleteUserNotification(cleanId, Date.now(), db);
  if (!deleted) throw new NotificationError("通知不存在或已删除", 404, "NOTIFICATION_NOT_FOUND");
  return { id: cleanId };
}
