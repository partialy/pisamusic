import type { Request, RequestHandler } from "express";
import { fail, ok } from "../types/response";
import { LyricFontServiceError } from "../services/lyricFonts/lyricFontServiceError";
import { LyricFontValidationError } from "../services/lyricFonts/fontFileValidation";

export function lyricFontResponse(handler: (req: Request) => Promise<unknown>, redirect = false): RequestHandler {
  return async (req, res) => {
    res.set("Cache-Control", "no-store");
    try {
      const data = await handler(req);
      return redirect ? res.redirect(302, String(data)) : res.json(ok(data));
    } catch (e) {
      if (e instanceof LyricFontServiceError) return res.status(e.status).json(fail(e.message, e.status));
      if (e instanceof LyricFontValidationError) return res.status(400).json(fail(e.message, 400));
      console.error("[lyric-font] 请求失败", e);
      return res.status(500).json(fail("歌词字体操作失败，请稍后重试", 500));
    }
  };
}
