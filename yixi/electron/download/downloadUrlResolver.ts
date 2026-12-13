import type { PersistedDownloadTask } from "../database/downloadTypes";
import { requestMusicProxy } from "../music/playbackLinkClient";
import { extractKgLiteMediaUrl } from "../music/kgLiteClient";
import { getCachedBootstrapSync } from "../system/systemClient";
import { getQualityOption, normalizeQualityKeyForAccess } from "../../src/musicQuality/musicQualityPolicy";
import type { OnlineMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { inferAudioExtension, normalizeSource, safeAudioExtension } from "./downloadAssets";
import { DownloadFailure } from "./downloadTransfer";

export type ResolvedDownloadUrl = {
  url: string;
  actualQualityKey: string;
  extension: string;
  actualSource?: string; actualSongId?: string; resourceIdentity?: string;
  switched?: boolean; downgraded?: boolean;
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
  if(task.downloadProtocolVersion===3)return resolvePreparedV3(task,source,signal);
  return resolvePreparedTask(task, source, signal);
}

async function resolvePreparedV3(task:PersistedDownloadTask,source:OnlineMusicSource,signal?:AbortSignal):Promise<ResolvedDownloadUrl>{
  type Wire={originSource:string;originSongId:string;requestedQualityKey:string;actualSource:string;actualSongId:string;actualQualityKey:string;resourceIdentity:string;extension:string;switched:boolean;downgraded:boolean;url:string};
  const response=await requestMusicProxy<{code:number;success:boolean;data?:Wire;msg?:string}>("", "download",{
    body:{clientBatchId:task.serverDownloadBatchId,taskId:task.serverDownloadTaskId??task.taskId},signal,preparedDownloadV3:true,
  });
  const wire=response.payload?.data;
  if(!response.payload?.success || !wire || wire.originSource!==source || wire.originSongId!==task.songId || wire.requestedQualityKey!==task.qualityKey ||
      typeof wire.actualSource!=="string" || (wire.actualSource!==source && (source!=="kg" || !["kg-lite","wy","kw","qq"].includes(wire.actualSource))) ||
      !wire.actualSongId || !wire.actualQualityKey || !/^[a-f0-9]{64}$/.test(wire.resourceIdentity) ||
      wire.switched!==(wire.actualSource!==source) || typeof wire.downgraded!=="boolean")throw new DownloadFailure("Server 下载资源标识无效");
  if(task.resourceIdentity && task.resourceIdentity!==wire.resourceIdentity)throw new DownloadFailure("下载资源已变化，请重新下载");
  let url:URL;
  try{url=new URL(wire.url);}catch{throw new DownloadFailure("Server 下载地址无效");}
  if(!["http:","https:"].includes(url.protocol)||url.username||url.password)throw new DownloadFailure("Server 下载地址无效");
  return {url:wire.url,actualQualityKey:wire.actualQualityKey,extension:safeAudioExtension(wire.extension)||"mp3",
    actualSource:wire.actualSource,actualSongId:wire.actualSongId,resourceIdentity:wire.resourceIdentity,switched:wire.switched,downgraded:wire.downgraded};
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
  const nested = raw.data as { url?: unknown; backupUrl?: unknown; extName?: string } | undefined;
  const item = source === "wy" && Array.isArray(raw.data)
    ? raw.data.find(entry => entry && typeof entry.url === "string" && entry.url.trim()) as { url: string; type?: string } | undefined
    : undefined;
  const url = source === "kg-lite" ? extractKgLiteMediaUrl(raw)
    : source === "kg" ? firstString(nested?.url) || firstString(nested?.backupUrl) || firstString(raw.url) || firstString(raw.backupUrl)
    : source === "wy" ? item?.url
    : source === "cloud" ? firstString(raw.url) : firstString(raw.data);
  if (!url) throw new DownloadFailure("Server 未返回完整音频");
  if (source === "kg-lite" && getQualityOption(actualQualityKey)?.source !== source) {
    throw new DownloadFailure("Server 返回的酷狗概念版下载音质无效");
  }
  const upstreamExtension = source === "kg-lite" ? raw.extName ?? nested?.extName : raw.extName;
  return {
    url, actualQualityKey,
    extension: safeAudioExtension(item?.type ?? upstreamExtension ?? raw.format)
      || (source === "bilibili" ? "m4a" : inferAudioExtension(url, null, actualQualityKey, source)),
  };
}

function firstString(values: unknown) {
  if (typeof values === "string") return values.trim();
  if (!Array.isArray(values)) return "";
  const value = values.find((item) => typeof item === "string" && item.trim().length > 0);
  return typeof value === "string" ? value.trim() : "";
}
