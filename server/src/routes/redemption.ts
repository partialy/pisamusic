import { Router } from "express";
import { deviceMessageIdentityFromRequest } from "../middleware/deviceMessageToken";
import { getUserAuth, requireUserJwt, type UserAuthedRequest } from "../middleware/requireUserJwt";
import { redeemCodeForUser, getMyRedemptionHistory, RedemptionValidationError } from "../services/redemptionService";
import { requireModulePermission } from "../middleware/requireModulePermission";
import { fail, ok } from "../types/response";

export const redemptionRouter = Router();
redemptionRouter.use(requireModulePermission("redemption"));

redemptionRouter.get("/history", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    return res.json(ok(await getMyRedemptionHistory(userId, req.query as Record<string, unknown>)));
  } catch {
    return res.status(500).json(fail("读取兑换记录失败", 500));
  }
});

redemptionRouter.post("/redeem", requireUserJwt, async (req: UserAuthedRequest, res) => {
  try {
    const { userId } = getUserAuth(req);
    const deviceIdentity = await deviceMessageIdentityFromRequest(req);
    const result = await redeemCodeForUser(userId, req.body, deviceIdentity);
    return res.json(ok(result, "兑换成功"));
  } catch (error) {
    if (error instanceof RedemptionValidationError) {
      return res.status(error.statusCode).json(fail(error.message, error.statusCode));
    }
    const message = error instanceof Error ? error.message : "兑换失败";
    return res.status(500).json(fail(message, 500));
  }
});
