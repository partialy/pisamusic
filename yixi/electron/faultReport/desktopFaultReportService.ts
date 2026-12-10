import { randomUUID } from "node:crypto";
import os from "node:os";
import { app } from "electron";
import { getAppDatabase } from "../database";
import {currentAuthAttempt} from "../account/accountIdentity";
import {acknowledgeLegacyReport} from "../clientLogs/service";
import {
  getDesktopDeviceClientId,
  getAccountSession,
  submitDesktopFaultReport,
  submitPlaybackSourceTraces,
  type PlaybackSourceTraceUploadRequest,
} from "../system/systemClient";
import { toDesktopFaultReportLog } from "./payload";
import type {
  DesktopFaultReportStats,
  DesktopFaultReportSubmitResult,
  FaultReportEnvironment,
  FaultReportRequest,
} from "./types";

const MAX_BATCH_SIZE = 300;
const MAX_TRACE_CHUNK_SIZE = 100;

export function getDesktopFaultReportStats(): DesktopFaultReportStats {
  const db = getAppDatabase();
  const base = db.getNetworkErrorFaultStats();
  let pendingTraceCount = 0;
  try {
    pendingTraceCount = db.playbackTraces.pendingTraceCount();
  } catch {
    pendingTraceCount = 0;
  }
  return {
    ...base,
    pendingTraceCount,
  };
}

export async function submitPendingDesktopFaultReport(): Promise<DesktopFaultReportSubmitResult> {
  const account=getAccountSession(),attempt=currentAuthAttempt();
  if(!account.loggedIn||!account.token)throw new Error("请登录后上报故障日志");
  const assertAccount=()=>{const now=getAccountSession();if(!now.loggedIn||currentAuthAttempt()!==attempt||now.user.id!==account.user.id||now.token!==account.token)throw new Error("账号状态已变化");};
  const database = getAppDatabase();
  const records = database.listPendingNetworkErrors(MAX_BATCH_SIZE);
  const traces = (() => {
    try {
      return database.playbackTraces.listPendingTraces(500);
    } catch {
      return [];
    }
  })();

  if (records.length === 0 && traces.length === 0) {
    throw new Error("暂无待上报的故障或换源信息");
  }

  const env = collectDesktopEnvironment();
  let reportId: string | null = null;
  let acceptedCount = 0;
  let duplicateCount = 0;
  let receivedCount = 0;
  let createdAt = 0;
  let faultUploadError: unknown = null;

  if (records.length > 0) {
    try {
      const request: FaultReportRequest = {
        reportId: randomUUID(),
        scene: "desktop_network",
        environment: env,
        logs: records.map(toDesktopFaultReportLog),
      };
      assertAccount();const result = await submitDesktopFaultReport(request);
      if(result.receivedCount!==records.length||result.acceptedCount+result.duplicateCount!==records.length)throw new Error("旧版故障上报确认数量不完整");
      const ids=records.map(record=>record.clientLogId);database.markNetworkErrorsUploaded(ids);acknowledgeLegacyReport(ids,[]);
      reportId = result.reportId;
      acceptedCount = result.acceptedCount;
      duplicateCount = result.duplicateCount;
      receivedCount = result.receivedCount;
      createdAt = result.createdAt;
    } catch (error) {
      faultUploadError = error;
    }
  }

  let uploadedTraceCount = 0;
  let traceUploadError: unknown = null;
  if (traces.length > 0) {
    try {
      const deviceId = getDesktopDeviceClientId();
      const traceEnv: PlaybackSourceTraceUploadRequest["environment"] = {
        platform: "desktop",
        deviceId,
        appVersion: env.appVersion,
        appVersionCode: env.appVersionCode,
        osVersion: env.osVersion,
        deviceModel: `${env.brand} ${env.model}`.trim() || process.platform,
        networkType: env.networkType,
      };
      for (let i = 0; i < traces.length; i += MAX_TRACE_CHUNK_SIZE) {
        const chunk = traces.slice(i, i + MAX_TRACE_CHUNK_SIZE);
        assertAccount();const result=await submitPlaybackSourceTraces(
          {
            environment: traceEnv,
            traces: chunk.map((t) => ({
              traceId: t.traceId,
              occurredAt: t.occurredAt,
              triggerReason: t.triggerReason,
              policyRevision: t.policyRevision,
              policyMode: t.policyMode,
              enteredFallback: t.enteredFallback,
              skipReason: t.skipReason ?? null,
              tryOrder: t.tryOrder,
              originSource: t.originSource,
              originSongId: t.originSongId,
              originTitle: t.originTitle,
              originArtist: t.originArtist,
              originDurationSec: t.originDurationSec ?? null,
              originInfoJson: t.originInfoJson,
              kwInfoJson: t.kwInfoJson ?? null,
              wyInfoJson: t.wyInfoJson ?? null,
              qqInfoJson: t.qqInfoJson ?? null,
              kgInfoJson: t.kgInfoJson ?? null,
              extraSourcesJson: t.extraSourcesJson ?? null,
              finalOutcome: t.finalOutcome,
              actualSource: t.actualSource ?? null,
              actualSongId: t.actualSongId ?? null,
              actualQualityKey: t.actualQualityKey ?? null,
              isSwitched: t.isSwitched,
              fromMatchCache: t.fromMatchCache,
              fromPhysicalCache: t.fromPhysicalCache,
              failedStage: t.failedStage ?? null,
              errorSummary: t.errorSummary ?? null,
              totalDurationMs: t.totalDurationMs,
              timelineJson: t.timelineJson,
            })),
          },
          deviceId,
        );
        if(result.receivedCount!==chunk.length||result.acceptedCount+result.duplicateCount!==chunk.length)throw new Error("旧版换源上报确认数量不完整");
        const ids=chunk.map(t=>t.traceId);database.playbackTraces.markTracesUploaded(ids);acknowledgeLegacyReport([],ids);
        uploadedTraceCount += chunk.length;
      }
    } catch (error) {
      traceUploadError = error;
    }
  }

  if (faultUploadError && uploadedTraceCount === 0 && traces.length === 0) {
    throw faultUploadError;
  }
  if (traceUploadError && receivedCount === 0 && records.length === 0) {
    throw traceUploadError;
  }
  if (faultUploadError && traceUploadError) {
    throw faultUploadError;
  }

  const nextStats = getDesktopFaultReportStats();
  return {
    reportId,
    acceptedCount,
    duplicateCount,
    receivedCount,
    createdAt,
    remainingCount: nextStats.pendingCount,
    uploadedTraceCount,
    remainingTraceCount: nextStats.pendingTraceCount,
  };
}

function collectDesktopEnvironment(): FaultReportEnvironment {
  return {
    platform: "desktop",
    arch: process.arch,
    appVersion: app.getVersion(),
    appVersionCode: 0,
    osVersion: os.release(),
    sdkInt: 0,
    brand: os.type(),
    model: process.platform,
    networkType: "unknown",
  };
}
