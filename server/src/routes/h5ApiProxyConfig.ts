import { Router } from "express";
import { getH5ApiProxyPolicy } from "../services/h5ApiProxyService";
import { fail, ok } from "../types/response";
import { getH5Bootstrap, H5BootstrapUnavailableError } from "../services/h5BootstrapService";
import { readBusinessDomain } from "../services/businessPagesService";

export const h5ApiProxyConfigRouter = Router();
h5ApiProxyConfigRouter.get("/", async (_req, res, next) => {
  res.set("Cache-Control", "no-store");
  try { res.json(ok({ ...await getH5ApiProxyPolicy(), businessOrigin: readBusinessDomain() })); } catch (error) { next(error); }
});

export const h5BootstrapRouter = Router();
h5BootstrapRouter.get("/", async (_req, res, next) => {
  res.set("Cache-Control", "no-store");
  try { res.json(ok(await getH5Bootstrap())); }
  catch (error) {
    if (error instanceof H5BootstrapUnavailableError) return res.status(403).json(fail(error.message, -233));
    next(error);
  }
});
