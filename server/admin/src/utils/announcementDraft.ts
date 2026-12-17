import type { Announcement } from "../types/config";
import { parseBinding } from "../shared/pmAction/protocol";
import { parsePmDoc, type PmDoc, type PmDocPreset } from "../shared/pmDoc/protocol";

export const MAX_ANNOUNCEMENT_WAIT_SECONDS = 2_147_483_647;

const VERSION = /^v?(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-[0-9a-z.-]+)?(?:\+[0-9a-z.-]+)?$/i;

export function validateAnnouncementDraft(draft: Announcement): string | undefined {
  if (!draft.publisher.trim()) return "请输入发布人";
  if (!draft.time.trim()) return "请选择展示时间";
  if (!draft.confirmText.trim()) return "请输入确认按钮文案";
  const waitSeconds = draft.waitSeconds ?? 0;
  if (!Number.isInteger(waitSeconds) || waitSeconds < 0 || waitSeconds > MAX_ANNOUNCEMENT_WAIT_SECONDS) {
    return `确认等待时间必须是 0～${MAX_ANNOUNCEMENT_WAIT_SECONDS} 之间的整数秒`;
  }

  const rule = draft.versionRule;
  if (rule?.mode === "specified" && (!rule.versions.length || rule.versions.some((version) => !VERSION.test(version.trim())))) {
    return "请选择或输入至少一个有效的指定版本，例如 v2.0.0";
  }
  if (rule && "version" in rule && !VERSION.test(rule.version.trim())) return "请输入有效的版本基线，例如 v2.0.0";

  if (draft.showGotoButton && !draft.gotoAction) return "请选择前往动作";
  try {
    if (draft.gotoAction) parseBinding(draft.gotoAction);
  } catch {
    return "前往动作无效";
  }

  return validatePmDocDraft(draft.content, "announcement");
}

export function validatePmDocDraft(doc: PmDoc, preset: PmDocPreset): string | undefined {
  try {
    parsePmDoc(doc, { preset });
    return undefined;
  } catch (e) {
    return e instanceof Error ? e.message : "内容格式无效";
  }
}
