import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  fetchHostDownloadQuota,
  getHostUserProfile,
  requestHostLogin,
  type HostUserProfile,
} from "../utils/hostBridge";
import { useAdminPreviewContext, type SimulatedUserProfile } from "../utils/previewBridge";
import {
  formatMaskedContact,
  maskEmail,
  maskPhone,
  type DownloadQuotaSnapshot,
  type QuotaDimension,
  type QuotaPeriodKey,
} from "../utils/quotaFormat";

export type PeriodRowConfig = {
  key: QuotaPeriodKey;
  title: string;
  dim: QuotaDimension;
};

function buildPreviewProfile(sim: SimulatedUserProfile): HostUserProfile {
  return {
    isLoggedIn: sim.isLoggedIn,
    userId: sim.isLoggedIn ? sim.preset : "",
    username: sim.isLoggedIn ? sim.nickname : "",
    maskedEmail: sim.isLoggedIn ? maskEmail(sim.email) : "",
    maskedPhone: sim.isLoggedIn ? maskPhone(sim.phone) : "",
    avatarUrl: sim.isLoggedIn ? (sim.avatarUrl ?? "") : "",
    vip: sim.isVip,
  };
}

function buildPreviewQuota(sim: SimulatedUserProfile): DownloadQuotaSnapshot {
  const toDimension = (limit: number | null | undefined, remaining: number | null | undefined): QuotaDimension => {
    if (limit === null || limit === undefined) {
      return { limit: null, used: 0, remaining: null };
    }
    const safeRemaining = Math.max(0, remaining ?? 0);
    return {
      limit,
      used: Math.max(0, limit - safeRemaining),
      remaining: safeRemaining,
    };
  };

  return {
    subjectType: sim.isLoggedIn ? "user" : "device",
    subjectKey: sim.preset,
    isGuest: !sim.isLoggedIn,
    overrideEnabled: false,
    extraRemaining: sim.extraCredits,
    daily: toDimension(sim.dailyLimit, sim.dailyRemaining),
    weekly: toDimension(sim.weeklyLimit, sim.weeklyRemaining),
    monthly: toDimension(sim.monthlyLimit, sim.monthlyRemaining),
    total: toDimension(sim.totalLimit ?? null, sim.totalRemaining ?? null),
  };
}

export function useQuotaQuery(options?: { autoPromptLogin?: boolean }) {
  const autoPromptLogin = options?.autoPromptLogin ?? true;
  const { isPreview, profile: previewSim } = useAdminPreviewContext();

  const [hostProfile, setHostProfile] = useState<HostUserProfile | null>(null);
  const [hostQuota, setHostQuota] = useState<DownloadQuotaSnapshot | null>(null);
  const [loading, setLoading] = useState<boolean>(() => !isPreview);
  const [errorMsg, setErrorMsg] = useState<string>("");
  const autoLoginTriggeredRef = useRef(false);

  const reload = useCallback(async () => {
    if (isPreview) return;
    setLoading(true);
    setErrorMsg("");

    const profile = await getHostUserProfile();
    setHostProfile(profile);

    if (!profile || !profile.isLoggedIn) {
      setHostQuota(null);
      setLoading(false);
      if (autoPromptLogin && !autoLoginTriggeredRef.current) {
        autoLoginTriggeredRef.current = true;
        requestHostLogin();
      }
      return;
    }

    try {
      const quota = await fetchHostDownloadQuota();
      setHostQuota(quota);
    } catch (err) {
      setErrorMsg(err instanceof Error && err.message ? err.message : "配额查询失败，请重试");
    } finally {
      setLoading(false);
    }
  }, [isPreview, autoPromptLogin]);

  useEffect(() => {
    if (isPreview) {
      setLoading(false);
      setErrorMsg("");
      return;
    }
    void reload();
  }, [isPreview, reload]);

  useEffect(() => {
    if (isPreview) return;
    const onAuthChanged = () => {
      void reload();
    };
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => window.removeEventListener("pmAuthChanged", onAuthChanged);
  }, [isPreview, reload]);

  const activeProfile = useMemo(
    () => (isPreview ? buildPreviewProfile(previewSim) : hostProfile),
    [isPreview, previewSim, hostProfile],
  );

  const activeQuota = useMemo(
    () => (isPreview ? buildPreviewQuota(previewSim) : hostQuota),
    [isPreview, previewSim, hostQuota],
  );

  const periodRows: PeriodRowConfig[] = useMemo(() => {
    if (!activeQuota) return [];
    const candidates: PeriodRowConfig[] = [
      { key: "daily", title: "今日下载", dim: activeQuota.daily },
      { key: "weekly", title: "本周下载", dim: activeQuota.weekly },
      { key: "monthly", title: "本月下载", dim: activeQuota.monthly },
      { key: "total", title: "累计下载", dim: activeQuota.total },
    ];
    return candidates.filter((item) => item.dim.limit !== null);
  }, [activeQuota]);

  const isLoggedIn = Boolean(activeProfile?.isLoggedIn);
  const displayName = isLoggedIn ? activeProfile?.username || "PisaMusic 用户" : "未登录";
  const maskedContact = isLoggedIn
    ? formatMaskedContact(activeProfile?.maskedEmail, activeProfile?.maskedPhone)
    : "";

  return {
    isPreview,
    activeProfile,
    activeQuota,
    periodRows,
    isLoggedIn,
    displayName,
    maskedContact,
    loading,
    errorMsg,
    reload,
    triggerLogin: requestHostLogin,
  };
}
