import type {
  CheckinHistoryPage,
  CheckinStatus,
  CheckinSubmitResult,
  ExtraQuotaHistoryPage,
} from "../../src/types/discoverNative";
import { currentAuthAttempt } from "../account/accountIdentity";
import {
  getAccountSession, getDesktopDeviceMessageToken, refreshAccountSession,
  refreshDesktopDeviceMessageToken, requestSystem, unwrapResponse,
} from "./systemClient";

function scopedSession(requireLogin = true) {
  const owner = getAccountSession();
  const attempt = currentAuthAttempt();
  if (requireLogin && !owner.loggedIn) throw new Error("请先登录账号");
  return () => {
    const session = getAccountSession();
    if (session.loggedIn !== owner.loggedIn || session.user.id !== owner.user.id || attempt !== currentAuthAttempt())
      throw new Error("账号状态已变更，请重新操作");
    return session;
  };
}

async function scopedRequest<T>(path: string, options: { login?: boolean; device?: boolean; method?: "GET" | "POST" } = {}) {
  const current = scopedSession(options.login !== false);
  let deviceToken = options.device ? getDesktopDeviceMessageToken()?.trim() : undefined;
  if (options.device && !deviceToken) deviceToken = await refreshDesktopDeviceMessageToken();
  const send = () => {
    const session = current();
    return requestSystem<T>(path, {
      method: options.method ?? "GET",
      token: session.loggedIn ? session.token : null,
      headers: deviceToken ? { "x-pm-device-token": deviceToken } : undefined,
      recordFailure: false,
    });
  };
  let result = await send();
  current();
  if (result.code === 401) {
    if (options.device) {
      deviceToken = await refreshDesktopDeviceMessageToken();
      current();
    }
    if (current().loggedIn) await refreshAccountSession({ forceNetwork: true });
    current();
    result = await send();
    current();
  }
  return unwrapResponse(result);
}

export function getCheckinStatus(): Promise<CheckinStatus> {
  return scopedRequest("/api/checkin/status", { login: false });
}

export function submitCheckin(): Promise<CheckinSubmitResult> {
  return scopedRequest("/api/checkin", { device: true, method: "POST" });
}

function pagination(offset = 0, limit = 20) {
  return `offset=${Number.isSafeInteger(offset) ? Math.max(0, offset) : 0}&limit=${Number.isSafeInteger(limit) ? Math.max(1, Math.min(50, limit)) : 20}`;
}

export function getCheckinHistory(offset = 0, limit = 20): Promise<CheckinHistoryPage> {
  return scopedRequest(`/api/checkin/history?${pagination(offset, limit)}`);
}

export function getExtraQuotaHistory(offset = 0, limit = 20): Promise<ExtraQuotaHistoryPage> {
  return scopedRequest(`/api/song-downloads/extra-logs?${pagination(offset, limit)}`, { device: true });
}
