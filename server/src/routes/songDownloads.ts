import {DeviceProofError,DeviceDownloadReviewError} from "../db/deviceInstanceStore";
import { Router, type Request, type Response } from "express";
import { getClientIp } from "../middleware/clientIp";
import { resolveDeviceCaller } from "../middleware/resolveDeviceCaller";
import { prepareMusicDownloads } from "../services/musicLinks/downloads";
import { MusicLinkError } from "../services/musicLinks/types";
import { deviceMessageIdentityFromRequest } from "../middleware/deviceMessageToken";
import { tokenFromRequest, verifyUserToken } from "../middleware/requireUserJwt";
import {
  queryCurrentSongDownloadQuota,
  SongDownloadValidationError,
} from "../services/songDownloadService";
import { fail, ok } from "../types/response";
import { userExtraLedger } from "../services/extraQuotaLedgerService";

export const songDownloadsRouter = Router();

songDownloadsRouter.post("/v2/prepare", async (req, res) => {
  res.set("Cache-Control", "private, no-store");
  const identity = await resolveDeviceCaller(req, res);
  if (!identity) return;
  try {
    return res.json(ok(await prepareMusicDownloads({ ...identity, clientIp: getClientIp(req) }, req.body)));
  } catch (error) {
    if(error instanceof DeviceProofError)return res.status(401).json({...fail(error.message,401),errorKey:"DEVICE_IDENTITY_INVALID"});
    if(error instanceof DeviceDownloadReviewError)return res.status(403).json({...fail(error.message,403),errorKey:"DEVICE_INSTANCE_REVIEW_REQUIRED"});
    if (error instanceof MusicLinkError || error instanceof SongDownloadValidationError) {
      const status = error instanceof MusicLinkError ? error.status : error.statusCode;
      return res.status(status).json(fail(error.message, status));
    }
    throw error;
  }
});

async function resolveCallerIdentity(req: Request, res: Response) {
  const deviceIdentity = await deviceMessageIdentityFromRequest(req);
  if (!deviceIdentity) {
    res.status(401).json(fail("缺少有效的设备身份", 401));
    return null;
  }

  const rawUserToken = tokenFromRequest(req);
  const user = rawUserToken ? await verifyUserToken(rawUserToken) : null;
  if (rawUserToken && !user) {
    res.status(401).json(fail("账号登录已失效，请重新登录", 401));
    return null;
  }

  return { deviceIdentity, user };
}

songDownloadsRouter.get("/extra-logs", async (req,res) => {
  res.set("Cache-Control","private, no-store");
  try {
    const identity=await resolveCallerIdentity(req,res);
    if (!identity) return;
    if (!identity.user) return res.status(401).json(fail("请先登录",401));
    return res.json(ok(await userExtraLedger(identity.user.id,req.query)));
  } catch(error) {
    if(error instanceof SongDownloadValidationError) return res.status(error.statusCode).json(fail(error.message,error.statusCode));
    return res.status(500).json(fail("查询永久次数流水失败",500));
  }
});

songDownloadsRouter.get("/quota", async (req: Request, res: Response) => {
  res.set("Cache-Control","private, no-store");
  try {
    const identity = await resolveCallerIdentity(req, res);
    if (!identity) return undefined;

    const quota = await queryCurrentSongDownloadQuota({
      deviceIdentity: identity.deviceIdentity,
      user: identity.user,
    });
    return res.json(ok(quota));
  } catch (error) {
    if(error instanceof DeviceProofError)return res.status(401).json({...fail(error.message,401),errorKey:"DEVICE_IDENTITY_INVALID"});
    if(error instanceof DeviceDownloadReviewError)return res.status(403).json({...fail(error.message,403),errorKey:"DEVICE_INSTANCE_REVIEW_REQUIRED"});
    if (error instanceof SongDownloadValidationError) {
      return res.status(error.statusCode).json(fail(error.message, error.statusCode));
    }
    const message = error instanceof Error ? error.message : "查询下载配额失败";
    return res.status(500).json(fail(message, 500));
  }
});
