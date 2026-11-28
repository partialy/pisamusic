import { Router, type Request, type Response } from "express";
import { requireAdminJwt } from "../middleware/requireAdminJwt";
import {
  AdminCheckinValidationError,
  getAdminCheckinConfig,
  getAdminCheckinOverviewStats,
  queryAdminCheckinLogs,
  updateAdminCheckinConfig,
} from "../services/adminCheckinService";
import { fail, ok } from "../types/response";

export const adminCheckinRouter = Router();
adminCheckinRouter.use(requireAdminJwt);

adminCheckinRouter.get("/config", (_req: Request, res: Response) => {
  try {
    return res.json(ok(getAdminCheckinConfig()));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取签到配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminCheckinRouter.put("/config", async (req: Request, res: Response) => {
  try {
    const saved = await updateAdminCheckinConfig(req.body);
    return res.json(ok(saved, "签到规则配置已保存"));
  } catch (error) {
    if (error instanceof AdminCheckinValidationError) {
      return res.status(error.statusCode).json(fail(error.message, error.statusCode));
    }
    const message = error instanceof Error ? error.message : "保存签到配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminCheckinRouter.get("/stats", async (_req: Request, res: Response) => {
  try {
    const stats = await getAdminCheckinOverviewStats();
    return res.json(ok(stats));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取签到统计失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminCheckinRouter.get("/logs", async (req: Request, res: Response) => {
  try {
    const data = await queryAdminCheckinLogs(req.query as Record<string, unknown>);
    return res.json(ok(data));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取签到记录失败";
    return res.status(500).json(fail(message, 500));
  }
});
