import { currentAuthAttempt } from "../account/accountIdentity";
import {
  getAccountSession, getDesktopDeviceClientId, getDesktopDeviceMessageToken, refreshAccountSession, refreshDesktopDeviceMessageToken,
  requestSystemPayloadWithHeaders, SystemPayloadError,
} from "../system/systemClient";

export async function requestMusicProxy<T>(route: string, purpose: "play" | "download", options: {
  query?: Record<string, string>;
  body?: unknown;
  signal?: AbortSignal;
  preparedDownloadV3?: boolean;
}) {
  const attempt = currentAuthAttempt();
  const account = getAccountSession();
  let accountToken = account.loggedIn ? account.token : null;
  const expectedAccountId = account.loggedIn ? account.user.id : "";
  const deviceId = getDesktopDeviceClientId();
  function checkIdentity() {
    const latest = getAccountSession();
    const latestId = latest.loggedIn ? latest.user.id : "";
    if (attempt !== currentAuthAttempt() || latestId !== expectedAccountId || deviceId !== getDesktopDeviceClientId()) {
      throw new Error("账号或设备身份已变化，请重试");
    }
  }
  const query = new URLSearchParams({ ...options.query, purpose });
  const url = options.preparedDownloadV3 && purpose==="download" ? "/api/song-downloads/v3/link" : `/api/music/v2${route}?${query}`;
  let token = getDesktopDeviceMessageToken()?.trim() || await refreshDesktopDeviceMessageToken();
  const send = () => {
    checkIdentity();
    if (!token) throw new Error("缺少有效的设备身份");
    const timeout = AbortSignal.timeout(purpose === "download" ? 120_000 : 20_000);
    return requestSystemPayloadWithHeaders<T>(url, {
      method: options.body === undefined ? "GET" : "POST",
      body: options.body,
      token: accountToken,
      headers: { "x-pm-device-token": token },
      signal: options.signal ? AbortSignal.any([timeout, options.signal]) : timeout,
    });
  };
  let result: Awaited<ReturnType<typeof send>>;
  try {
    result = await send();
  } catch (error) {
    if (!(error instanceof SystemPayloadError) || error.status !== 401) throw error;
    checkIdentity();
    token = await refreshDesktopDeviceMessageToken();
    checkIdentity();
    if (account.loggedIn) {
      const refreshed = await refreshAccountSession({ forceNetwork: true });
      if (!refreshed.loggedIn || refreshed.user.id !== account.user.id || currentAuthAttempt() !== attempt) {
        throw new Error("账号登录已失效，请重新登录");
      }
      accountToken = refreshed.token;
    }
    result = await send();
  }
  checkIdentity();
  return result;
}

export async function requestPlaybackLink(route: string, params: Record<string, string>, onQuality?: (key: string) => void): Promise<unknown> {
  const result = await requestMusicProxy<unknown>(route, "play", { query: params });
  const key = result.headers.get("x-pm-playback-quality");
  if (!key) throw new Error("服务端未返回播放音质标识");
  onQuality?.(key);
  return result.payload;
}

export async function requestPlaybackLinkPost(route: string, body: unknown, onQuality?: (key: string) => void): Promise<unknown> {
  const result = await requestMusicProxy<unknown>(route, "play", { body });
  const key = result.headers.get("x-pm-playback-quality");
  if (!key) throw new Error("服务端未返回播放音质标识");
  onQuality?.(key);
  return result.payload;
}

export async function requestMusicReadonlyProxy<T>(route: string, options: {
  query?: Record<string, string>;
  signal?: AbortSignal;
} = {}) {
  const attempt = currentAuthAttempt();
  const account = getAccountSession();
  let accountToken = account.loggedIn ? account.token : null;
  const expectedAccountId = account.loggedIn ? account.user.id : "";
  const deviceId = getDesktopDeviceClientId();
  function checkIdentity() {
    const latest = getAccountSession();
    const latestId = latest.loggedIn ? latest.user.id : "";
    if (attempt !== currentAuthAttempt() || latestId !== expectedAccountId || deviceId !== getDesktopDeviceClientId()) {
      throw new Error("账号或设备身份已变化，请重试");
    }
  }
  const query = options.query ? new URLSearchParams(options.query).toString() : "";
  const url = query ? `/api/music/v2${route}?${query}` : `/api/music/v2${route}`;
  let token = getDesktopDeviceMessageToken()?.trim() || await refreshDesktopDeviceMessageToken();
  const send = () => {
    checkIdentity();
    if (!token) throw new Error("缺少有效的设备身份");
    const timeout = AbortSignal.timeout(15_000);
    return requestSystemPayloadWithHeaders<T>(url, {
      method: "GET",
      token: accountToken,
      headers: { "x-pm-device-token": token },
      signal: options.signal ? AbortSignal.any([timeout, options.signal]) : timeout,
    });
  };
  let result: Awaited<ReturnType<typeof send>>;
  try {
    result = await send();
  } catch (error) {
    if (!(error instanceof SystemPayloadError) || error.status !== 401) throw error;
    checkIdentity();
    token = await refreshDesktopDeviceMessageToken();
    checkIdentity();
    if (account.loggedIn) {
      const refreshed = await refreshAccountSession({ forceNetwork: true });
      if (!refreshed.loggedIn || refreshed.user.id !== account.user.id || currentAuthAttempt() !== attempt) {
        throw new Error("账号登录已失效，请重新登录");
      }
      accountToken = refreshed.token;
    }
    result = await send();
  }
  checkIdentity();
  return result;
}
