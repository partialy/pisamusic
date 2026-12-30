import { Router, type Response } from "express";
import { getAdminAuth } from "../middleware/requireAdminJwt";
import { adminExtraLedger, adminExtraLedgerDetail, adminExtraLedgerExport, adminExtraLedgerReconcile, adminExtraLedgerSummary } from "../services/extraQuotaLedgerService";
import {
  getAdminDownloadLeaderboard,
  getAdminDefaultQuotaLimits,
  getAdminQuotaStates,
  getAdminSongDownloadOverview,
  getAdminSongDownloadRecords,
  getAdminSubjectQuotaDetail,
  getAdminTierPolicies,
  getAdminTopDownloadedSongs,
  saveAdminBatchSubjectQuotaOverride,
  saveAdminDefaultQuotaLimits,
  saveAdminSubjectQuotaOverride,
  saveAdminTierPolicies,
} from "../services/songDownloadAdminService";
import { SongDownloadValidationError } from "../services/songDownloadService";
import { fail, ok } from "../types/response";

import { getDownloadSourcePolicy, saveDownloadSourcePolicy, DownloadSourcePolicyValidationError } from "../config/downloadSourcePolicy";
import { getDownloadQualityMappingConfig, saveDownloadQualityMappingConfig } from "../config/downloadQualityMapping";
import { validateDownloadQualityMapping, DOWNLOAD_FALLBACK_SOURCES } from "../services/musicLinks/downloadFallback/qualityPlanner";
import { readAppConfig } from "../db/configStore";
import type { DownloadQualityMappingConfig } from "../config/downloadQualityMapping";

export const adminSongDownloadsRouter = Router();

adminSongDownloadsRouter.get("/source-fallback-policy", (_req, res) =>
  res.json(ok(getDownloadSourcePolicy())),
);
adminSongDownloadsRouter.put("/source-fallback-policy", async (req, res) => {
  try {
    return res.json(ok(await saveDownloadSourcePolicy(req.body), "下载换源策略已保存"));
  } catch (error) {
    if (error instanceof DownloadSourcePolicyValidationError) return res.status(400).json(fail(error.message, 400));
    return handleError(res, error, "保存下载换源策略失败");
  }
});
async function qualityMappingView(config: DownloadQualityMappingConfig) {
  const { bootstrap }=await readAppConfig();
  const catalog=Object.fromEntries(DOWNLOAD_FALLBACK_SOURCES.map(source=>[source,
    (bootstrap.musicSources?.qualities[source]??[]).filter(t=>t.downloadable).map(t=>({key:t.key,label:t.label}))]));
  return {...config,catalog};
}
adminSongDownloadsRouter.get("/quality-mapping", async (_req, res) => {
  try {return res.json(ok(await qualityMappingView(getDownloadQualityMappingConfig())));}
  catch(error){return handleError(res,error,"读取下载音质映射失败");}
});
adminSongDownloadsRouter.put("/quality-mapping", async (req, res) => {
  let mapping;
  try {
    mapping = validateDownloadQualityMapping(req.body?.mapping);
  } catch (error) {
    return res.status(400).json(fail(error instanceof Error ? error.message : "下载音质映射无效", 400));
  }
  try {
    return res.json(ok(await qualityMappingView(await saveDownloadQualityMappingConfig(mapping)), "下载音质映射已保存"));
  } catch (error) {
    return handleError(res, error, "保存下载音质映射失败");
  }
});

function handleError(res: Response, error: unknown, fallback: string) {
  if (error instanceof SongDownloadValidationError) {
    return res.status(error.statusCode).json(fail(error.message, error.statusCode));
  }
  const message = error instanceof Error ? error.message : fallback;
  return res.status(500).json(fail(message, 500));
}

adminSongDownloadsRouter.get("/extra-logs", async (req,res) => {
  res.set("Cache-Control","private, no-store");
  try { return res.json(ok(await adminExtraLedger(req.query))); } catch(error) { return handleError(res,error,"读取永久次数流水失败"); }
});
adminSongDownloadsRouter.get("/extra-logs/summary", async (req,res) => {
  res.set("Cache-Control","private, no-store");
  try { return res.json(ok(await adminExtraLedgerSummary(req.query))); } catch(error) { return handleError(res,error,"读取永久次数汇总失败"); }
});
adminSongDownloadsRouter.get("/extra-logs/reconcile", async (req,res) => {
  res.set("Cache-Control","private, no-store");
  try { return res.json(ok(await adminExtraLedgerReconcile(req.query))); } catch(error) { return handleError(res,error,"永久次数对账失败"); }
});
adminSongDownloadsRouter.get("/extra-logs/export", async (req,res) => {
  res.set("Cache-Control","private, no-store");
  try { return res.json(ok(await adminExtraLedgerExport(req.query))); } catch(error) { return handleError(res,error,"导出永久次数流水失败"); }
});
adminSongDownloadsRouter.get("/extra-logs/:id", async (req,res) => {
  res.set("Cache-Control","private, no-store");
  try { const detail=await adminExtraLedgerDetail(req.params.id); return detail ? res.json(ok(detail)) : res.status(404).json(fail("流水不存在",404)); } catch(error) { return handleError(res,error,"读取流水详情失败"); }
});

adminSongDownloadsRouter.get("/overview", async (req, res) => {
  try {
    return res.json(ok(await getAdminSongDownloadOverview(req.query.days)));
  } catch (error) {
    return handleError(res, error, "读取下载概览失败");
  }
});

adminSongDownloadsRouter.get("/top-songs", async (req, res) => {
  try {
    return res.json(ok(await getAdminTopDownloadedSongs(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取下载排行失败");
  }
});

adminSongDownloadsRouter.get("/top-subjects", async (req, res) => {
  try {
    return res.json(ok(await getAdminDownloadLeaderboard(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取下载排行榜失败");
  }
});

adminSongDownloadsRouter.get("/records", async (req, res) => {
  try {
    return res.json(ok(await getAdminSongDownloadRecords(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取下载流水失败");
  }
});

adminSongDownloadsRouter.get("/default-quota", (_req, res) => {
  try {
    return res.json(ok(getAdminDefaultQuotaLimits()));
  } catch (error) {
    return handleError(res, error, "读取默认下载配额失败");
  }
});

adminSongDownloadsRouter.put("/default-quota", async (req, res) => {
  try {
    return res.json(ok(await saveAdminDefaultQuotaLimits(req.body), "默认下载配额已保存"));
  } catch (error) {
    return handleError(res, error, "保存默认下载配额失败");
  }
});

adminSongDownloadsRouter.get("/tier-policies", async (_req, res) => {
  try {
    return res.json(ok(await getAdminTierPolicies()));
  } catch (error) {
    return handleError(res, error, "读取下载档位策略失败");
  }
});

adminSongDownloadsRouter.put("/tier-policies", async (req, res) => {
  try {
    return res.json(ok(await saveAdminTierPolicies(req.body), "下载档位策略已保存"));
  } catch (error) {
    return handleError(res, error, "保存下载档位策略失败");
  }
});

adminSongDownloadsRouter.get("/quotas", async (req, res) => {
  try {
    return res.json(ok(await getAdminQuotaStates(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取配额列表失败");
  }
});

adminSongDownloadsRouter.put("/quotas/batch", async (req, res) => {
  try {
    return res.json(ok(await saveAdminBatchSubjectQuotaOverride(req.body, getAdminAuth(req).username), "批量下载配额已更新"));
  } catch (error) {
    return handleError(res, error, "批量更新下载配额失败");
  }
});

adminSongDownloadsRouter.get("/quotas/:subjectType/:subjectKey", async (req, res) => {
  try {
    return res.json(ok(await getAdminSubjectQuotaDetail(req.params.subjectType, req.params.subjectKey)));
  } catch (error) {
    return handleError(res, error, "读取配额详情失败");
  }
});

adminSongDownloadsRouter.put("/quotas/:subjectType/:subjectKey", async (req, res) => {
  try {
    return res.json(
      ok(await saveAdminSubjectQuotaOverride(req.params.subjectType, req.params.subjectKey, req.body, getAdminAuth(req).username), "下载配额已更新"),
    );
  } catch (error) {
    return handleError(res, error, "更新下载配额失败");
  }
});
