import type { PersistedDownloadTask } from "../database/downloadTypes";
import { requestMusicProxy } from "../music/playbackLinkClient";
import { getCachedBootstrapSync } from "../system/systemClient";
import { normalizeQualityKeyForAccess } from "../../src/musicQuality/musicQualityPolicy";
import type { OnlineMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { inferAudioExtension, normalizeSource, safeAudioExtension } from "./downloadAssets";
import { DownloadFailure } from "./downloadTransfer";

export type ResolvedDownloadUrl = {
  url: string;
  actualQualityKey: string;
  extension: string;
};

export async function resolveDownloadUrlForTask(
  task: PersistedDownloadTask,
  signal?: AbortSignal,
): Promise<ResolvedDownloadUrl> {
  const source = normalizeSource(task.source, { acceptedDownload: true });
  const bootstrap = getCachedBootstrapSync();
  const normalizedRequested = normalizeQualityKeyForAccess(
    source,
    task.qualityKey,
    "vip",
    bootstrap,
    true,
  );
  if (normalizedRequested !== task.qualityKey) {
    throw new DownloadFailure("音质权限已变化，请重新选择音质");
  }
  if (!task.serverDownloadBatchId) throw new DownloadFailure("下载任务尚未完成预检");
  return resolvePreparedTask(task, source, signal);
}

async function resolvePreparedTask(
  task: PersistedDownloadTask,
  source: OnlineMusicSource,
  signal?: AbortSignal,
): Promise<ResolvedDownloadUrl> {
  const response = await requestMusicProxy<{
    url?: unknown;
    backupUrl?: unknown;
    format?: string;
    extName?: string;
    data?: unknown;
  }>(`/${source}/song/url`, "download", {
    body: { clientBatchId: task.serverDownloadBatchId, taskId: task.serverDownloadTaskId ?? task.taskId },
    signal,
  });
  const raw = response.payload;
  const actualQualityKey = response.headers.get("x-pm-download-quality");
  if (!raw || !actualQualityKey) throw new DownloadFailure("Server 未发放下载链接");
  const nested = raw.data as { url?: unknown; backupUrl?: unknown } | undefined;
  const item = source === "wy" && Array.isArray(raw.data)
    ? raw.data.find(entry => entry && typeof entry.url === "string" && entry.url.trim()) as { url: string; type?: string } | undefined
    : undefined;
  const url = source === "kg" ? firstString(nested?.url) || firstString(nested?.backupUrl) || firstString(raw.url) || firstString(raw.backupUrl)
    : source === "wy" ? item?.url
    : source === "cloud" ? firstString(raw.url) : firstString(raw.data);
  if (!url) throw new DownloadFailure("Server 未返回完整音频");
  return {
    url, actualQualityKey,
    extension: safeAudioExtension(item?.type ?? raw.extName ?? raw.format)
      || (source === "bilibili" ? "m4a" : inferAudioExtension(url, null, actualQualityKey, source)),
  };
}

function firstString(values: unknown) {
  if (typeof values === "string") return values.trim();
  if (!Array.isArray(values)) return "";
  const value = values.find((item) => typeof item === "string" && item.trim().length > 0);
  return typeof value === "string" ? value.trim() : "";
}
