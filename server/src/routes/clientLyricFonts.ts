import { Router } from "express";
import { fontDownloadUrl, publicCatalog } from "../services/lyricFonts/lyricFontService";
import { lyricFontResponse as respond } from "./lyricFontResponse";

export const clientLyricFontsRouter = Router();

clientLyricFontsRouter.get("/catalog", respond((req) => publicCatalog(req.query)));
clientLyricFontsRouter.get("/:id/files/:variant", respond((req) => fontDownloadUrl(req.params.id, req.params.variant, true), true));
