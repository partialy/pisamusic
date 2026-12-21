import { Router } from "express";
import { getAdminAuth } from "../middleware/requireAdminJwt";
import {
  adminFontStream,
  createFont,
  deleteFont,
  listAdminFonts,
  prepareFontUpload,
  publishFont,
  updateFont,
} from "../services/lyricFonts/lyricFontService";
import { LyricFontServiceError } from "../services/lyricFonts/lyricFontServiceError";
import { readFontSaveStatus } from "../services/lyricFonts/lyricFontSubmissions";
import { LyricFontValidationError } from "../services/lyricFonts/fontFileValidation";
import { fail } from "../types/response";
import { lyricFontResponse as respond } from "./lyricFontResponse";

export const adminLyricFontsRouter = Router();

adminLyricFontsRouter.get("/", respond((req) => listAdminFonts(req.query)));
adminLyricFontsRouter.get("/submissions/:id", respond((req) => readFontSaveStatus(req.params.id, "admin:" + getAdminAuth(req).username)));
adminLyricFontsRouter.post("/upload-token", respond((req) => prepareFontUpload(req.body, "admin:" + getAdminAuth(req).username)));
adminLyricFontsRouter.post("/", respond((req) => createFont(req.body, "admin:" + getAdminAuth(req).username)));
adminLyricFontsRouter.patch("/:id", respond((req) => updateFont(req.params.id, req.body, "admin:" + getAdminAuth(req).username)));
adminLyricFontsRouter.patch("/:id/publish", respond((req) => publishFont(req.params.id, req.body)));
adminLyricFontsRouter.delete("/:id", respond((req) => deleteFont(req.params.id)));
adminLyricFontsRouter.get("/:id/files/:variant", async (req, res) => {
  try {
    const asset = await adminFontStream(req.params.id, req.params.variant);
    res.set("Content-Type", asset.mimeType);
    res.set("Cache-Control", "private, max-age=300");
    res.set("Content-Length", String(asset.buffer.length));
    res.send(asset.buffer);
  } catch (e) {
    if (e instanceof LyricFontServiceError) return res.status(e.status).json(fail(e.message, e.status));
    if (e instanceof LyricFontValidationError) return res.status(400).json(fail(e.message, 400));
    console.error("[lyric-font] 预览字体失败", e);
    return res.status(500).json(fail("读取字体预览失败，请稍后重试", 500));
  }
});
