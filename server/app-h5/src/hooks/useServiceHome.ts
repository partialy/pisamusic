import { useCallback, useEffect, useState } from "react";
import { H5_PAGE_MANIFEST } from "../pages/manifest";
import { getHostUserProfile, requestHostLogin, type HostUserProfile } from "../utils/hostBridge";
import { useAdminPreviewContext } from "../utils/previewBridge";
import { formatMaskedContact, maskEmail, maskPhone } from "../utils/quotaFormat";

export function useServiceHome() {
  const { isPreview, profile: previewSim } = useAdminPreviewContext();
  const [hostProfile, setHostProfile] = useState<HostUserProfile | null>(null);

  const loadProfile = useCallback(async () => {
    if (isPreview) return;
    const profile = await getHostUserProfile();
    setHostProfile(profile);
  }, [isPreview]);

  useEffect(() => {
    if (isPreview) return;
    void loadProfile();
    const onAuthChanged = () => void loadProfile();
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => window.removeEventListener("pmAuthChanged", onAuthChanged);
  }, [isPreview, loadProfile]);

  const entries = H5_PAGE_MANIFEST.filter((item) => item.path !== "/").sort((a, b) => a.sortOrder - b.sortOrder);

  const activeProfile: HostUserProfile | null = isPreview
    ? {
        isLoggedIn: previewSim.isLoggedIn,
        userId: previewSim.preset,
        username: previewSim.isLoggedIn ? previewSim.nickname : "",
        maskedEmail: previewSim.isLoggedIn ? maskEmail(previewSim.email) : "",
        maskedPhone: previewSim.isLoggedIn ? maskPhone(previewSim.phone) : "",
        avatarUrl: previewSim.isLoggedIn ? (previewSim.avatarUrl ?? "") : "",
        vip: previewSim.isVip,
      }
    : hostProfile;

  const isLoggedIn = Boolean(activeProfile?.isLoggedIn);
  const displayName = isLoggedIn ? activeProfile?.username || "PisaMusic 用户" : "未登录";
  const maskedContact = isLoggedIn
    ? formatMaskedContact(activeProfile?.maskedEmail, activeProfile?.maskedPhone)
    : "";

  return {
    entries,
    isPreview,
    previewSim,
    activeProfile,
    isLoggedIn,
    displayName,
    maskedContact,
    triggerLogin: requestHostLogin,
  };
}
