import { Router } from "express";
import { configManager } from "../config/configManager";
import { getPlaybackQualityPolicy, validNonVipQualityCount, validWyRealIp } from "../config/playbackQualityPolicy";
import {
  getPlaybackSourceFallbackPolicy,
  PlaybackSourcePolicyValidationError,
  savePlaybackSourceFallbackPolicy,
} from "../config/playbackSourcePolicy";
import { getGuestPlaybackPolicy } from "../services/songPlaybackService";
import { fail, ok } from "../types/response";
export const adminSongPlaybackRouter = Router();
adminSongPlaybackRouter.get("/quality-policy", (_req, res) => res.json(ok(getPlaybackQualityPolicy())));
adminSongPlaybackRouter.put("/quality-policy", async (req, res) => {
  const current = getPlaybackQualityPolicy();
  const value: unknown = req.body?.nonVipQualityCount;
  if (!validNonVipQualityCount(value)) return res.status(400).json(fail("播放音质数量必须为 1~5 的整数", 400));
  const rawRoute: unknown = req.body?.lowestQualityRouteEnabled;
  if (rawRoute !== undefined && typeof rawRoute !== "boolean") {
    return res.status(400).json(fail("全局最低档播放路由必须为布尔值", 400));
  }
  const rawRealIp: unknown = req.body?.wyRealIp;
  if (rawRealIp !== undefined && !validWyRealIp(rawRealIp)) {
    return res.status(400).json(fail("网易云 realIP 必须为合法 IPv4 地址或留空", 400));
  }
  const nextRoute = rawRoute !== undefined ? rawRoute : current.lowestQualityRouteEnabled;
  const nextRealIp = rawRealIp !== undefined ? rawRealIp.trim() : current.wyRealIp;
  await configManager.setMany([
    { key: "songPlayback.nonVipQualityCount", value },
    { key: "songPlayback.lowestQualityRouteEnabled", value: nextRoute },
    { key: "songPlayback.wyRealIp", value: nextRealIp },
  ]);
  return res.json(ok(getPlaybackQualityPolicy(), "播放音质策略已保存"));
});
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
adminSongPlaybackRouter.get("/source-fallback-policy", (_req, res) =>
  res.json(ok(getPlaybackSourceFallbackPolicy())),
);
adminSongPlaybackRouter.put("/source-fallback-policy", async (req, res) => {
  try {
    const saved = await savePlaybackSourceFallbackPolicy(req.body);
    return res.json(ok(saved, "自动换源策略已保存"));
  } catch (error) {
    if (error instanceof PlaybackSourcePolicyValidationError) {
      return res.status(400).json(fail(error.message, 400));
    }
    const message = error instanceof Error ? error.message : "保存自动换源策略失败";
    return res.status(500).json(fail(message, 500));
  }
});
