import { Router, type Request, type Response } from "express";
import { getClientIp } from "../middleware/clientIp";
import { deviceMessageIdentityFromRequest } from "../middleware/deviceMessageToken";
import {
  getUserAuth,
  requireUserJwt,
  tokenFromRequest,
  verifyUserToken,
  type UserAuthedRequest,
} from "../middleware/requireUserJwt";
import { CheckinConflictError, CheckinLimitError } from "../db/checkinStore";
import {
  CheckinServiceError,
  getCheckinStatusForClient,
  getMyCheckinHistory,
  submitDailyCheckin,
} from "../services/checkinService";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { fail, ok } from "../types/response";

export const checkinRouter = Router();
checkinRouter.use(requireModulePermission("checkin"));

checkinRouter.get("/status", async (req: Request, res: Response) => {
  try {
    const rawUserToken = tokenFromRequest(req);
    const user = rawUserToken ? await verifyUserToken(rawUserToken) : null;
    if (rawUserToken && !user) {
      return res.status(401).json(fail("账号登录已失效，请重新登录", 401));
    }
    const status = await getCheckinStatusForClient({ user });
    return res.json(ok(status));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取签到状态失败";
    return res.status(500).json(fail(message, 500));
  }
});

checkinRouter.post("/", requireUserJwt, async (req: UserAuthedRequest, res: Response) => {
  try {
    const deviceIdentity = await deviceMessageIdentityFromRequest(req);
    if (!deviceIdentity) {
      return res.status(401).json(fail("缺少有效的设备身份", 401));
    }
    const { user } = getUserAuth(req);
    const result = await submitDailyCheckin({
      user,
      deviceIdentity,
      clientIp: getClientIp(req),
    });
    return res.json(ok(result, "签到成功"));
  } catch (error) {
    if (error instanceof CheckinConflictError) {
      return res.status(409).json(fail(error.message, 409));
    }
    if (error instanceof CheckinLimitError) {
      return res.status(429).json(fail(error.message, 429));
    }
    if (error instanceof CheckinServiceError) {
      return res.status(error.statusCode).json(fail(error.message, error.statusCode));
    }
    const message = error instanceof Error ? error.message : "签到失败";
    return res.status(500).json(fail(message, 500));
  }
});

checkinRouter.get("/history", requireUserJwt, async (req: UserAuthedRequest, res: Response) => {
  try {
    const { userId } = getUserAuth(req);
    const data = await getMyCheckinHistory({
      userId,
      offset: req.query.offset,
      limit: req.query.limit,
    });
    return res.json(ok(data));
  } catch (error) {
    const message = error instanceof Error ? error.message : "读取签到记录失败";
    return res.status(500).json(fail(message, 500));
  }
});
