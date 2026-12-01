import { useCallback, useEffect, useRef, useState } from "react";
import { getHostUserProfile, requestHostLogin, requestHostSystemApi, type HostUserProfile } from "../utils/hostBridge";
import { useAdminPreviewContext } from "../utils/previewBridge";
import { fetchDynamicConfig } from "../utils/dynamicConfig";

type RedeemResult = { rewardType: "vip" | "extra_downloads"; rewardAmount: number };

let cachedRedeemRuleHtml: string | null = null;
let inflightRedeemRule: Promise<string | null> | null = null;

async function readRedeemRuleHtml(signal: AbortSignal): Promise<string | null> {
  if (cachedRedeemRuleHtml !== null) {
    return cachedRedeemRuleHtml;
  }
  if (inflightRedeemRule) {
    return inflightRedeemRule;
  }
  const task = fetchDynamicConfig("redeem_rule", "html", signal).then((html) => {
    if (typeof html === "string") {
      cachedRedeemRuleHtml = html;
    }
    return html;
  });
  inflightRedeemRule = task;
  try {
    return await task;
  } finally {
    if (inflightRedeemRule === task) {
      inflightRedeemRule = null;
    }
  }
}

export function useRedeem() {
  const { isPreview, profile: preview } = useAdminPreviewContext();
  const [profile, setProfile] = useState<HostUserProfile | null>(null);
  const [code, setCode] = useState("");
  const [rules, setRules] = useState("");
  const [rulesLoading, setRulesLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [message, setMessage] = useState<{ success: boolean; text: string } | null>(null);
  const busy = useRef(false);

  const refreshProfile = useCallback(async () => {
    if (!isPreview) setProfile(await getHostUserProfile());
  }, [isPreview]);

  useEffect(() => {
    const onAuthChanged = () => { setMessage(null); void refreshProfile(); };
    void refreshProfile();
    window.addEventListener("pmAuthChanged", onAuthChanged);
    return () => window.removeEventListener("pmAuthChanged", onAuthChanged);
  }, [refreshProfile]);

  useEffect(() => {
    const controller = new AbortController();
    void readRedeemRuleHtml(controller.signal)
      .then((html) => { if (!controller.signal.aborted) setRules(html ?? ""); })
      .catch(() => {})
      .finally(() => { if (!controller.signal.aborted) setRulesLoading(false); });
    return () => controller.abort();
  }, []);

  const isLoggedIn = isPreview ? preview.isLoggedIn : Boolean(profile?.isLoggedIn);
  const avatarUrl = isPreview ? preview.avatarUrl : profile?.avatarUrl;
  const name = isLoggedIn ? (isPreview ? preview.nickname : profile?.username) || "PisaMusic 用户" : undefined;

  const redeem = async () => {
    const trimmed = code.trim();
    if (!trimmed || busy.current) return;
    if (!isLoggedIn) {
      if (isPreview || !await requestHostLogin()) setMessage({ success: false, text: "请先登录账号" });
      return;
    }
    if (isPreview) {
      setMessage({ success: true, text: "兑换成功（后台模拟预览，不消耗真实兑换码）" });
      setCode("");
      return;
    }
    busy.current = true;
    setSubmitting(true);
    setMessage(null);
    try {
      const result = await requestHostSystemApi<RedeemResult>({
        method: "POST", path: "/api/redemption-codes/redeem", body: { code: trimmed },
      });
      const reward = result.rewardType === "vip" ? `${result.rewardAmount} 天 VIP` : `${result.rewardAmount} 次额外下载次数`;
      setMessage({ success: true, text: `兑换成功，已获得 ${reward}` });
      setCode("");
      void refreshProfile();
    } catch (err) {
      setMessage({ success: false, text: err instanceof Error ? err.message : "兑换失败，请稍后重试" });
    } finally {
      busy.current = false;
      setSubmitting(false);
    }
  };

  return { code, setCode, rules, rulesLoading, submitting, message, redeem, avatarUrl, name };
}
