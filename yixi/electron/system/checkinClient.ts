import type {
  CheckinHistoryPage,
  CheckinStatus,
  CheckinSubmitResult,
} from "../../src/types/discoverNative";
import {
  getAccountSession,
  getDesktopDeviceMessageToken,
  refreshAccountSession,
  refreshDesktopDeviceMessageToken,
  requestSystem,
  unwrapResponse,
} from "./systemClient";

export async function getCheckinStatus(): Promise<CheckinStatus> {
  let session = getAccountSession();
  const send = () =>
    requestSystem<CheckinStatus>("/api/checkin/status", {
      method: "GET",
      token: session.loggedIn ? session.token : null,
      recordFailure: false,
    });
  let res = await send();
  if (res.code === 401 && session.loggedIn) {
    session = await refreshAccountSession({ forceNetwork: true });
    if (session.loggedIn) {
      res = await send();
    }
  }
  return unwrapResponse(res);
}

export async function submitCheckin(): Promise<CheckinSubmitResult> {
  let session = getAccountSession();
  if (!session.loggedIn) {
    throw new Error("请先登录账号后再签到");
  }
  let deviceToken = getDesktopDeviceMessageToken()?.trim();
  if (!deviceToken) {
    deviceToken = await refreshDesktopDeviceMessageToken();
  }
  const send = () =>
    requestSystem<CheckinSubmitResult>("/api/checkin", {
      method: "POST",
      token: session.token,
      headers: { "x-pm-device-token": deviceToken! },
      recordFailure: false,
    });
  let res = await send();
  if (res.code === 401) {
    deviceToken = await refreshDesktopDeviceMessageToken();
    session = await refreshAccountSession({ forceNetwork: true });
    if (!session.loggedIn) {
      throw new Error("登录状态已失效，请重新登录");
    }
    res = await send();
  }
  return unwrapResponse(res);
}

export async function getCheckinHistory(offset = 0, limit = 20): Promise<CheckinHistoryPage> {
  let session = getAccountSession();
  if (!session.loggedIn) {
    return { list: [], total: 0, offset, limit, hasMore: false };
  }
  const send = () =>
    requestSystem<CheckinHistoryPage>(
      `/api/checkin/history?offset=${Math.max(0, Math.trunc(offset))}&limit=${Math.min(50, Math.max(1, Math.trunc(limit)))}`,
      {
        method: "GET",
        token: session.token,
        recordFailure: false,
      },
    );
  let res = await send();
  if (res.code === 401) {
    session = await refreshAccountSession({ forceNetwork: true });
    if (!session.loggedIn) {
      throw new Error("登录状态已失效，请重新登录");
    }
    res = await send();
  }
  return unwrapResponse(res);
}
