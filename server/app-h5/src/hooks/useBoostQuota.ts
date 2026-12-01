import { createElement, useEffect, useState, type ComponentType } from "react";
import { CalendarCheck, Link as LinkIcon, Ticket } from "lucide-react";
import { H5_PAGE_MANIFEST } from "../pages/manifest";
import { fetchDynamicConfig } from "../utils/dynamicConfig";
import { getHostUserProfile } from "../utils/hostBridge";
import { useAdminPreviewContext } from "../utils/previewBridge";

function ContactIcon({ className }: { className?: string }) {
  return createElement(
    "svg",
    { xmlns: "http://www.w3.org/2000/svg", viewBox: "0 0 24 24", className, "aria-hidden": true },
    createElement("path", { d: "M0 0h24v24H0z", fill: "none" }),
    createElement("path", {
      fill: "currentColor",
      d: "M8 10a1 1 0 1 0 0 2a1 1 0 1 0 0-2m4 0a1 1 0 1 0 0 2a1 1 0 1 0 0-2m4 0a1 1 0 1 0 0 2a1 1 0 1 0 0-2",
    }),
    createElement("path", {
      fill: "currentColor",
      d: "M12 3C6.49 3 2 6.59 2 11c0 2.91 1.9 5.51 5 6.93V21c0 .38.21.73.55.89c.14.07.29.11.45.11c.21 0 .42-.07.6-.2l3.74-2.8c5.36-.14 9.66-3.68 9.66-8s-4.49-8-10-8m0 14c-.22 0-.43.07-.6.2L9 19v-1.73c0-.41-.25-.78-.64-.93C5.67 15.3 4 13.26 4 11c0-3.31 3.59-6 8-6s8 2.69 8 6s-3.59 6-8 6",
    }),
  );
}

const METHOD_ICONS = new Map<string, ComponentType<{ className?: string }>>([
  ["checkin", CalendarCheck],
  ["redeem", Ticket],
  ["contact", ContactIcon],
  ["link", LinkIcon],
]);
const PAGE_PATHS = new Set(H5_PAGE_MANIFEST.map((page) => page.path));

export type GainMethod = {
  title: string;
  target: string;
  icon: ComponentType<{ className?: string }>;
  vipOnly: boolean;
};

export type GainMethodState = { status: "loading" | "error" } | { status: "ready"; methods: GainMethod[] };

function readGainMethods(content: string): GainMethod[] {
  const raw: unknown = JSON.parse(content);
  if (!Array.isArray(raw)) throw new Error("获取方式配置格式错误");
  return raw.flatMap((item) => {
    if (!item || typeof item !== "object") return [];
    const { title, icon, target, enable = "1" } = item as Record<string, unknown>;
    const visibility = typeof enable === "number" ? String(enable) : enable;
    if (visibility !== "1" && visibility !== "2") return [];
    if (typeof title !== "string" || !title.trim() || typeof target !== "string" || !PAGE_PATHS.has(target)) {
      return [];
    }
    return [
      {
        title: title.trim(),
        target,
        icon: METHOD_ICONS.get(String(icon)) ?? LinkIcon,
        vipOnly: visibility === "2",
      },
    ];
  });
}

let cachedGainMethodContent: string | null = null;
let hasCachedGainMethod = false;
let inflightGainMethod: Promise<string | null> | null = null;

async function readGainMethodConfig(forceRefresh: boolean, signal: AbortSignal): Promise<string | null> {
  if (!forceRefresh && hasCachedGainMethod) {
    return cachedGainMethodContent;
  }
  if (!forceRefresh && inflightGainMethod) {
    return inflightGainMethod;
  }
  const task = fetchDynamicConfig("gain_method", "object_array", signal).then((content) => {
    if (content) {
      cachedGainMethodContent = content;
      hasCachedGainMethod = true;
    }
    return content;
  });
  inflightGainMethod = task;
  try {
    return await task;
  } finally {
    if (inflightGainMethod === task) {
      inflightGainMethod = null;
    }
  }
}

export function useBoostQuota() {
  const { isPreview, profile } = useAdminPreviewContext();
  const [state, setState] = useState<GainMethodState>({ status: "loading" });
  const [loadAttempt, setLoadAttempt] = useState(0);
  const [hostVip, setHostVip] = useState(false);

  const isVip = isPreview ? profile.isVip : hostVip;
  const methods = state.status === "ready" ? state.methods.filter((method) => isVip || !method.vipOnly) : [];

  useEffect(() => {
    if (isPreview) return;
    let revision = 0;
    const refreshVip = () => {
      const current = ++revision;
      setHostVip(false);
      void getHostUserProfile().then((user) => {
        if (current === revision) setHostVip(user?.isLoggedIn === true && user.vip === true);
      });
    };
    refreshVip();
    window.addEventListener("pmAuthChanged", refreshVip);
    return () => {
      revision++;
      window.removeEventListener("pmAuthChanged", refreshVip);
    };
  }, [isPreview]);

  useEffect(() => {
    const controller = new AbortController();
    void readGainMethodConfig(loadAttempt > 0, controller.signal)
      .then((content) => {
        if (controller.signal.aborted) return;
        if (!content) {
          setState({ status: "error" });
          return;
        }
        setState({ status: "ready", methods: readGainMethods(content) });
      })
      .catch(() => {
        if (!controller.signal.aborted) setState({ status: "error" });
      });
    return () => controller.abort();
  }, [loadAttempt]);

  const retry = () => {
    setState({ status: "loading" });
    setLoadAttempt((attempt) => attempt + 1);
  };

  return {
    state,
    methods,
    retry,
  };
}
