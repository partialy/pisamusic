import type { LoginNoticeSegment, LoginPageNotice } from "../../src/types/account";
import { requestSystem, unwrapResponse } from "./systemClient";

const noticeColor = /^#[0-9a-fA-F]{6}$/;

export async function getLoginPageNotice(): Promise<LoginPageNotice | null> {
  const response = await requestSystem<{ type: string; content: string }>("/api/config/get?id=login_page_notice", {
    token: null,
    encrypted: false,
    recordFailure: false,
    signal: AbortSignal.timeout(5_000),
  });
  const config = unwrapResponse(response);
  if (config.type !== "object_array") return null;
  const items: unknown = JSON.parse(config.content);
  if (!Array.isArray(items)) return null;

  let title: string | undefined;
  const segments = items.flatMap((item): LoginNoticeSegment[] => {
    if (!item || typeof item.text !== "string") return [];
    if (!title && item.title === "1" && item.text.trim()) {
      title = item.text.trim().replace(/[\r\n]+/g, " ");
      return [];
    }
    const configuredBreaks = typeof item.lineBreaksAfter === "string" && /^-?\d+$/.test(item.lineBreaksAfter)
      ? Number(item.lineBreaksAfter)
      : 0;
    const lineBreaks = Number.isSafeInteger(configuredBreaks) ? Math.min(8, Math.max(0, configuredBreaks)) : 0;
    return [{
      text: item.text + "\n".repeat(lineBreaks),
      bold: item.bold === "1",
      color: typeof item.color === "string" && noticeColor.test(item.color) ? item.color : undefined,
    }];
  });
  return { title, segments };
}
