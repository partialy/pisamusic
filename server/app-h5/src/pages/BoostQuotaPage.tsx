import { useEffect, useState, type ComponentType } from "react";
import { Button } from "@heroui/react";
import { CalendarCheck, ChevronRight, Link as LinkIcon, Ticket } from "lucide-react";
import { Link, useLocation } from "react-router-dom";
import H5HeaderLayout from "../components/H5HeaderLayout";
import { fetchDynamicConfig } from "../utils/dynamicConfig";
import { getHostUserProfile, isPcPlatform } from "../utils/hostBridge";
import { useAdminPreviewContext } from "../utils/previewBridge";
import { BOOST_PAGE_SUBTITLE, BOOST_PAGE_TITLE, H5_PAGE_MANIFEST } from "./manifest";

function ContactIcon({ className }: { className?: string }) {
  return (
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" className={className} aria-hidden>
      <path d="M0 0h24v24H0z" fill="none" />
      <path fill="currentColor" d="M8 10a1 1 0 1 0 0 2a1 1 0 1 0 0-2m4 0a1 1 0 1 0 0 2a1 1 0 1 0 0-2m4 0a1 1 0 1 0 0 2a1 1 0 1 0 0-2" />
      <path fill="currentColor" d="M12 3C6.49 3 2 6.59 2 11c0 2.91 1.9 5.51 5 6.93V21c0 .38.21.73.55.89c.14.07.29.11.45.11c.21 0 .42-.07.6-.2l3.74-2.8c5.36-.14 9.66-3.68 9.66-8s-4.49-8-10-8m0 14c-.22 0-.43.07-.6.2L9 19v-1.73c0-.41-.25-.78-.64-.93C5.67 15.3 4 13.26 4 11c0-3.31 3.59-6 8-6s8 2.69 8 6s-3.59 6-8 6" />
    </svg>
  );
}

const METHOD_ICONS = new Map<string, ComponentType<{ className?: string }>>([
  ["checkin", CalendarCheck],
  ["redeem", Ticket],
  ["contact", ContactIcon],
  ["link", LinkIcon],
]);
const PAGE_PATHS = new Set(H5_PAGE_MANIFEST.map((page) => page.path));

type GainMethod = {
  title: string;
  target: string;
  icon: ComponentType<{ className?: string }>;
  vipOnly: boolean;
};
type GainMethodState = { status: "loading" | "error" } | { status: "ready"; methods: GainMethod[] };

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
    return [{
      title: title.trim(),
      target,
      icon: METHOD_ICONS.get(String(icon)) ?? LinkIcon,
      vipOnly: visibility === "2",
    }];
  });
}

export default function BoostQuotaPage() {
  const { search } = useLocation();
  const isPc = isPcPlatform();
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
    void fetchDynamicConfig("gain_method", "object_array", controller.signal)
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

  return (
    <H5HeaderLayout title={BOOST_PAGE_TITLE} subtitle={BOOST_PAGE_SUBTITLE}>
      <section className="space-y-3 pt-3">
        <h2 className="text-[15px] font-semibold text-foreground">获取方式</h2>
        {state.status === "loading" && <p className="text-[13px] text-muted" role="status">正在加载…</p>}
        {state.status === "error" && (
          <div className="flex items-center justify-between gap-3 text-[13px] text-muted">
            <p role="status">暂时无法加载获取方式</p>
            <Button
              size="sm"
              variant="secondary"
              onPress={() => {
                setState({ status: "loading" });
                setLoadAttempt((attempt) => attempt + 1);
              }}
            >
              重试
            </Button>
          </div>
        )}
        {state.status === "ready" && (methods.length > 0 ? (
          <ul
            className={
              isPc
                ? "grid grid-cols-1 gap-3 md:grid-cols-2"
                : "divide-y divide-separator border-y border-separator"
            }
          >
            {methods.map(({ title, target, icon: Icon }, index) => (
              <li key={`${target}-${index}`}>
                <Link
                  to={{ pathname: target, search }}
                  className={
                    isPc
                      ? "flex min-h-14 items-center justify-between gap-3 rounded-2xl border border-border bg-surface px-4 py-3 text-[14px] text-foreground transition-colors hover:bg-surface-hover"
                      : "flex min-h-12 items-center justify-between gap-3 py-3 text-[14px] text-foreground active:opacity-70"
                  }
                >
                  <span className="flex min-w-0 items-center gap-2.5">
                    <span className="shrink-0 text-accent" aria-hidden><Icon className="size-5" /></span>
                    <span className="font-medium">{title}</span>
                  </span>
                  <span className="flex shrink-0 items-center gap-1 text-[13px] text-muted" aria-hidden>
                    前往 <ChevronRight className="size-4" />
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        ) : <p className="text-[13px] text-muted">暂无获取方式</p>)}
      </section>
    </H5HeaderLayout>
  );
}
