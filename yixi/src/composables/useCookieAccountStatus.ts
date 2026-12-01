import { readonly, reactive } from "vue";
import {
  getCookieAccountProfile,
  getCookieRefreshState,
  getUserCookie,
  refreshAllCookieAccounts,
  setCookieAutoRefresh,
  type CookieAccountProfile,
  type CookieAutoRefreshState,
  type CookieLoginValidity,
  type CookieSource,
} from "@/utils/api/cookieMusicAPI";

type AccountStatus = Pick<
  CookieAccountProfile,
  "source" | "loggedIn" | "hasCookie" | "validity" | "userId" | "nickname" | "avatar" | "isVip"
>;

const accounts = reactive<Record<CookieSource, AccountStatus>>({
  kg: createEmptyStatus("kg"),
  wy: createEmptyStatus("wy"),
});

const loading = reactive<Record<CookieSource, boolean>>({
  kg: false,
  wy: false,
});

const refreshState = reactive<CookieAutoRefreshState>({
  autoRefresh: false,
  refreshing: false,
  lastAttemptAt: 0,
  lastSucceeded: null,
  lastFailedSources: [],
});

let initialized = false;
const lastProfileFetchedAt: Record<CookieSource, number> = { kg: 0, wy: 0 };
const profileInFlight: Partial<Record<CookieSource, Promise<CookieAccountProfile>>> = {};
const PROFILE_TTL_MS = 30_000;

export function useCookieAccountStatus(options: { lazy?: boolean } = {}) {
  if (!initialized && !options.lazy) {
    initialized = true;
    void refreshAllCookieAccountStatus();
    void loadCookieRefreshState();
  }

  return {
    accounts: readonly(accounts),
    loading: readonly(loading),
    refreshState: readonly(refreshState),
    refreshCookieAccountStatus,
    refreshAllCookieAccountStatus,
    loadCookieRefreshState,
    setCookieAutoRefreshState,
    refreshAllCookies,
    setCookieAccountStatus,
    resetCookieAccountStatus,
  };
}

async function loadCookieRefreshState() {
  try {
    const state = await getCookieRefreshState();
    Object.assign(refreshState, state);
    return state;
  } catch {
    return refreshState;
  }
}

async function setCookieAutoRefreshState(enabled: boolean) {
  const state = await setCookieAutoRefresh(enabled);
  Object.assign(refreshState, state);
  return state;
}

async function refreshAllCookies() {
  refreshState.refreshing = true;
  try {
    const res = await refreshAllCookieAccounts();
    Object.assign(refreshState, res.state);
    for (const item of res.results) {
      if (item.profile) {
        setCookieAccountStatus(item.profile);
      }
    }
    return res;
  } finally {
    refreshState.refreshing = false;
  }
}

async function refreshAllCookieAccountStatus() {
  const results = await Promise.allSettled([
    refreshCookieAccountStatus("kg"),
    refreshCookieAccountStatus("wy"),
  ]);
  return results;
}

async function refreshCookieAccountStatus(source: CookieSource, force = false): Promise<CookieAccountProfile> {
  if (!force && lastProfileFetchedAt[source] && Date.now() - lastProfileFetchedAt[source] < PROFILE_TTL_MS) {
    return { ...accounts[source], expiresAt: "" };
  }
  const existing = profileInFlight[source];
  if (existing) return existing;

  loading[source] = true;
  let task!: Promise<CookieAccountProfile>;
  task = (async () => {
    try {
      const profile = await getCookieAccountProfile(source);
      setCookieAccountStatus(profile);
      lastProfileFetchedAt[source] = Date.now();
      return profile;
    } catch (error) {
      const cookie = await getUserCookie(source);
      if (hasLoginCookie(source, cookie)) {
        const profile = createCookieOnlyProfile(source);
        setCookieAccountStatus(profile);
        lastProfileFetchedAt[source] = Date.now();
        return profile;
      }

      resetCookieAccountStatus(source);
      throw error;
    } finally {
      loading[source] = false;
      if (profileInFlight[source] === task) {
        delete profileInFlight[source];
      }
    }
  })();
  profileInFlight[source] = task;
  return task;
}

function setCookieAccountStatus(profile: CookieAccountProfile) {
  Object.assign(accounts[profile.source], normalizeProfile(profile));
}

function resetCookieAccountStatus(source: CookieSource) {
  Object.assign(accounts[source], createEmptyStatus(source));
}

function normalizeProfile(profile: CookieAccountProfile): AccountStatus {
  const hasCookie = profile.hasCookie ?? profile.loggedIn;
  const validity: CookieLoginValidity = profile.validity ?? (profile.loggedIn ? "valid" : "unchecked");
  return {
    source: profile.source,
    loggedIn: profile.loggedIn,
    hasCookie,
    validity,
    userId: profile.userId,
    nickname: profile.nickname,
    avatar: profile.avatar,
    isVip: profile.isVip,
  };
}

function createEmptyStatus(source: CookieSource): AccountStatus {
  return {
    source,
    loggedIn: false,
    hasCookie: false,
    validity: "unchecked",
    userId: "",
    nickname: "",
    avatar: "",
    isVip: false,
  };
}

function createCookieOnlyProfile(source: CookieSource): CookieAccountProfile {
  return {
    ...createEmptyStatus(source),
    loggedIn: false,
    hasCookie: true,
    validity: "unchecked",
    expiresAt: "",
  };
}

export function hasLoginCookie(source: CookieSource, cookie: string) {
  const trimmed = cookie.trim();
  if (!trimmed) return false;
  return source === "wy" ? trimmed.includes("MUSIC_U=") : trimmed.includes("token=");
}
