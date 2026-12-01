import { Router } from "express";
import { configManager } from "../config/configManager";
import { getGuestPlaybackPolicy } from "../services/songPlaybackService";
import { fail, ok } from "../types/response";
export const adminSongPlaybackRouter = Router();
adminSongPlaybackRouter.get("/policy", (_req, res) => res.json(ok(getGuestPlaybackPolicy())));
adminSongPlaybackRouter.put("/policy", async (req, res) => {
  const { guestTotalLimit, guestLimitMessage } = req.body ?? {};
  if (!Number.isInteger(guestTotalLimit) || guestTotalLimit < -1 || guestTotalLimit > 100000000)
    return res.status(400).json(fail("游客播放次数必须是 -1~100000000 的整数", 400));
  if (typeof guestLimitMessage !== "string" || !guestLimitMessage.trim() || guestLimitMessage.length > 500)
    return res.status(400).json(fail("提示文案必须为 1~500 字符", 400));
  await configManager.setMany([
    { key: "songPlayback.guestTotalLimit", value: guestTotalLimit },
    { key: "songPlayback.guestLimitMessage", value: guestLimitMessage.trim() },
  ]);
  return res.json(ok(getGuestPlaybackPolicy(), "播放策略已保存"));
});
