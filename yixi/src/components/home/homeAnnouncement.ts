import { parseBinding, parseAction, selectAction, supportsPlatform } from "../../action/protocol";
import type { AnnouncementAction, AnnouncementContent } from "@/types/announcement";
import { getPmDocPreviewText, normalizePmDoc } from "@/utils/pmDoc";

export type { Announcement } from "@/types/announcement";

export function parseAnnouncementAction(value: unknown): AnnouncementAction {
  try {
    const binding = parseBinding(value);
    return supportsPlatform(parseAction(selectAction(binding, "desktop")), "desktop") ? binding : null;
  } catch {
    return null;
  }
}

export function announcementOperation(value: AnnouncementAction | undefined): string | undefined {
  try {
    return value ? parseAction(selectAction(value, "desktop")).operation : undefined;
  } catch {
    return undefined;
  }
}

export function normalizeAnnouncementContent(value: unknown): AnnouncementContent {
  return normalizePmDoc(value, "暂无公告");
}

export function getAnnouncementPreview(content: AnnouncementContent): string {
  return getPmDocPreviewText(content, "暂无公告");
}
