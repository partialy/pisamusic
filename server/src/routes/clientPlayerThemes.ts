import { Router } from "express";
import { publicCatalog,themeDownload } from "../services/playerThemes/playerThemeService";
import { playerThemeResponse as respond } from "./playerThemeResponse";
export const clientPlayerThemesRouter=Router();
clientPlayerThemesRouter.get("/catalog",respond(req=>publicCatalog(req.query)));
clientPlayerThemesRouter.get("/:id/versions/:version/download",respond(req=>themeDownload(req.params.id,req.params.version,req.query),true));
