import { currentAuthAttempt } from "../account/accountIdentity";
import type {
  SongDownloadQuotaAcquireResult,
  SongDownloadQuotaSnapshot,
} from "../../src/types/download";
import {
  getAccountSession,
  getCachedBootstrapSync,
  getDesktopDeviceClientId,
  getDesktopDeviceMessageToken,
  refreshAccountSession,
  refreshDesktopDeviceMessageToken,
  requestSystem,
  unwrapResponse,
} from "./systemClient";

/** 查询当前设备/账号的只读下载配额快照。 */
export async function getSongDownloadQuota(): Promise<SongDownloadQuotaSnapshot> {
  let session = getAccountSession();
  let deviceToken = getDesktopDeviceMessageToken()?.trim();
  if (!deviceToken) {
    deviceToken = await refreshDesktopDeviceMessageToken();
  }
  const send = () =>
    requestSystem<SongDownloadQuotaSnapshot>("/api/song-downloads/quota", {
      method: "GET",
      token: session.loggedIn ? session.token : null,
      headers: { "x-pm-device-token": deviceToken! },
      recordFailure: false,
    });
  let res = await send();
  if (res.code === 401) {
    deviceToken = await refreshDesktopDeviceMessageToken();
    if (session.loggedIn) {
      session = await refreshAccountSession({ forceNetwork: true });
    }
    res = await send();
  }
  return unwrapResponse(res);
}

export type SongDownloadAcquireItem = {
  taskId: string;
  extra?: Record<string, string>;
  source: string;
  songId: string;
  name: string;
  singer: string;
  album: string;
  cover: string;
  durationMs?: number;
  qualityKey: string;
};

/**
 * 发起单批次歌曲下载预检。
 * 强制联网成功才允许下载；遇到 401 时刷新一次设备/账号凭证并重试一次，身份变化则中止。
 */
export async function acquireSongDownloadQuota(
  items: SongDownloadAcquireItem[],
  prepareBatchId: string,
  protocol:2|3 = getCachedBootstrapSync()?.downloadProtocolVersion === 3 ? 3 : 2,
): Promise<SongDownloadQuotaAcquireResult & {downloadProtocolVersion:2|3}> {
  if (!items.length) {
    throw new Error("待校验歌曲列表不能为空");
  }

  const attempt = currentAuthAttempt();
  const deviceId = getDesktopDeviceClientId();
  let session = getAccountSession();
  const accountId = session.loggedIn ? session.user.id : "";
  const isCurrent = () =>
    attempt === currentAuthAttempt() &&
    (getAccountSession().loggedIn ? getAccountSession().user.id : "") === accountId &&
    deviceId === getDesktopDeviceClientId();
  const clientBatchId = prepareBatchId;

  let deviceToken = getDesktopDeviceMessageToken()?.trim();
  if (!deviceToken) {
    deviceToken = await refreshDesktopDeviceMessageToken();
  }
  if (!isCurrent()) {
    throw new Error("账号或设备身份已变化，请重新确认下载");
  }

  const send = () =>
    requestSystem<SongDownloadQuotaAcquireResult>(`/api/song-downloads/v${protocol}/prepare`, {
      method: "POST",
      token: session.loggedIn ? session.token : null,
      headers: { "x-pm-device-token": deviceToken! },
      body: {
        clientBatchId,
        platform: "desktop",
        items,
        ...(protocol === 3 ? { supportsKgLiteFallback: true } : {}),
      },
      recordFailure: false,
    });

  let response = await send();
  if (!isCurrent()) {
    throw new Error("账号或设备身份已变化，请重新确认下载");
  }

  if (response.code === 401) {
    deviceToken = await refreshDesktopDeviceMessageToken();
    if (!isCurrent()) {
      throw new Error("账号或设备身份已变化，请重新确认下载");
    }
    if (session.loggedIn) {
      session = await refreshAccountSession({ forceNetwork: true });
      if (
        !session.loggedIn ||
        session.user.id !== accountId ||
        currentAuthAttempt() !== attempt ||
        deviceId !== getDesktopDeviceClientId()
      ) {
        throw new Error("账号身份已变化，请重新确认下载");
      }
    }
    response = await send();
  }

  if (!isCurrent()) {
    throw new Error("账号或设备身份已变化，请重新确认下载");
  }
  if (!response.success || response.code !== 0 || !response.data) {
    if (response.code === 401) {
      throw new Error("设备或账号身份校验失败，请重新登录或重连服务后重试");
    }
    throw new Error(response.msg || "校验下载配额失败，请稍后重试");
  }
  return {...response.data,downloadProtocolVersion:protocol};
}
