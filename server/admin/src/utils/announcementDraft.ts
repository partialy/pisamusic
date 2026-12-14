import type { Announcement } from "../types/config";
import { parseBinding } from "../shared/pmAction/protocol";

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
  try { if(draft.gotoAction)parseBinding(draft.gotoAction); } catch { return "前往动作无效"; }

  return validateAnnouncementBlocks(draft.content.blocks, "公告");
}

export function validateAnnouncementBlocks(
  blocks: Announcement["content"]["blocks"],
  sceneName = "内容",
): string | undefined {
  if (!blocks.length) return `${sceneName}至少需要一个内容块`;
  for (const [index, block] of blocks.entries()) {
    const prefix = `第 ${index + 1} 个内容块`;
    if (block.type === "text" && !block.text) return `${prefix}缺少文字`;
    if (block.type === "image" && !block.fileId) return `${prefix}缺少图片`;
    if (block.type !== "highlight") continue;
    if (!block.text.trim()) return `${prefix}缺少高亮文字`;
    try { if (block.action) parseBinding(block.action); } catch { return `${prefix}动作无效`; }
  }
}
