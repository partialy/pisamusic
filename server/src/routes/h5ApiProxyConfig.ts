import { Router } from "express";
import { getH5ApiProxyPolicy } from "../services/h5ApiProxyService";
import { ok } from "../types/response";

export const h5ApiProxyConfigRouter = Router();
h5ApiProxyConfigRouter.get("/", async (_req, res, next) => {
  res.set("Cache-Control", "no-store");
  try { res.json(ok(await getH5ApiProxyPolicy())); } catch (error) { next(error); }
});
