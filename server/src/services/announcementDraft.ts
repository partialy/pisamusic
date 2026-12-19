import { readAppConfig, type Announcement } from "../db/configStore";
import { validatePmDocForPreset } from "./pmDocService";
import { ANNOUNCEMENT_VERSION, normalizeAnnouncementDelivery, type AnnouncementDelivery } from "./announcementDelivery";

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function normalizeRequiredString(
  value: unknown,
  field: string,
  maxLength: number,
): { ok: true; value: string } | { ok: false; msg: string } {
  const text = typeof value === "string" ? value.trim() : "";
  if (!text) return { ok: false, msg: `${field} 不能为空` };
  if (text.length > maxLength) return { ok: false, msg: `${field} 长度不能超过 ${maxLength}` };
  return { ok: true, value: text };
}

export async function normalizeAnnouncementDraft(
  body: unknown,
  existing?: Announcement,
): Promise<{ ok: true; value: Announcement } | { ok: false; msg: string }> {
  if (!isRecord(body)) return { ok: false, msg: "请求体必须是对象" };
  const id = normalizeRequiredString(body.id, "id", 120);
  if (!id.ok) return id;
  let content: Announcement["content"];
  try {
    content = validatePmDocForPreset(body.content, "announcement");
  } catch (e) {
    return { ok: false, msg: e instanceof Error ? e.message : "公告内容不合法" };
  }
  const time = normalizeRequiredString(body.time, "time", 100);
  if (!time.ok) return time;
  const publisher = normalizeRequiredString(body.publisher, "publisher", 120);
  if (!publisher.ok) return publisher;
  const confirmText = normalizeRequiredString(body.confirmText, "confirmText", 60);
  if (!confirmText.ok) return confirmText;
  if ("gotoUrl" in body) return { ok: false, msg: "不支持旧公告跳转字段" };
  if (body.announcementVersion !== undefined && body.announcementVersion !== ANNOUNCEMENT_VERSION) return { ok: false, msg: "公告协议版本无效" };
  const announcementVersion = ANNOUNCEMENT_VERSION;
  const rule = body.versionRule ?? existing?.versionRule;
  const needsReleaseConfig = isRecord(rule) && rule.mode === "current" &&
    (rule.versions === undefined || existing?.versionRule.mode !== "current" || (body.platform ?? existing.platform) !== existing.platform);
  const releases = needsReleaseConfig ? (await readAppConfig()).releases : undefined;
  let delivery: AnnouncementDelivery;
  try {
    delivery = normalizeAnnouncementDelivery(body, existing, releases);
    if (Boolean(body.showGotoButton) && !delivery.gotoAction) return { ok: false, msg: "请选择前往动作" };
  } catch (error) {
    return { ok: false, msg: error instanceof Error ? error.message : "公告配置无效" };
  }
  return {
    ok: true,
    value: {
      ...delivery,
      announcementVersion,
      id: id.value,
      content,
      time: time.value,
      publisher: publisher.value,
      confirmText: confirmText.value,
      showEveryTime: Boolean(body.showEveryTime),
      showGotoButton: Boolean(body.showGotoButton),
      enabled: body.enabled === undefined ? existing?.enabled ?? true : Boolean(body.enabled),
    },
  };
}
