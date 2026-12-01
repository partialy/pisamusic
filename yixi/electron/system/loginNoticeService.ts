import type { LoginNoticeSegment, LoginPageNotice } from "../../src/types/account";
import { requestSystem, unwrapResponse } from "./systemClient";

const noticeColor = /^#[0-9a-fA-F]{6}$/;
const LOGIN_NOTICE_CACHE_TTL_MS = 5 * 60_000;
let cachedLoginNotice: { value: LoginPageNotice | null; fetchedAt: number } | null = null;
let loginNoticeInFlight: Promise<LoginPageNotice | null> | null = null;

export async function getLoginPageNotice(): Promise<LoginPageNotice | null> {
  if (cachedLoginNotice && Date.now() - cachedLoginNotice.fetchedAt < LOGIN_NOTICE_CACHE_TTL_MS) {
    return cachedLoginNotice.value;
  }
  if (loginNoticeInFlight) {
    return loginNoticeInFlight;
  }
  const task = (async () => {
    const response = await requestSystem<{ type: string; content: string }>("/api/config/get?id=login_page_notice", {
      token: null,
      encrypted: false,
      recordFailure: false,
      signal: AbortSignal.timeout(5_000),
    });
    const config = unwrapResponse(response);
    if (config.type !== "object_array") {
      cachedLoginNotice = { value: null, fetchedAt: Date.now() };
      return null;
    }
    const items: unknown = JSON.parse(config.content);
    if (!Array.isArray(items)) {
      cachedLoginNotice = { value: null, fetchedAt: Date.now() };
      return null;
    }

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
    const result: LoginPageNotice = { title, segments };
    cachedLoginNotice = { value: result, fetchedAt: Date.now() };
    return result;
  })();
  loginNoticeInFlight = task;
  try {
    return await task;
  } finally {
    if (loginNoticeInFlight === task) {
      loginNoticeInFlight = null;
    }
  }
}
