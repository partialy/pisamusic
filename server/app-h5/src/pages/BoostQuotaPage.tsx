import { Button } from "@heroui/react";
import { ChevronRight } from "lucide-react";
import { Link, useLocation } from "react-router-dom";
import H5HeaderLayout from "../components/H5HeaderLayout";
import DesktopBoostQuotaPage from "../desktop/pages/DesktopBoostQuotaPage";
import { useBoostQuota } from "../hooks/useBoostQuota";
import { useIsPcPlatform } from "../utils/hostBridge";
import { BOOST_PAGE_SUBTITLE, BOOST_PAGE_TITLE } from "./manifest";

function MobileBoostQuotaPage() {
  const { search } = useLocation();
  const { state, methods, retry } = useBoostQuota();

  return (
    <H5HeaderLayout title={BOOST_PAGE_TITLE} subtitle={BOOST_PAGE_SUBTITLE}>
      <section className="space-y-3 pt-3">
        <h2 className="text-[15px] font-semibold text-foreground">获取方式</h2>
        {state.status === "loading" && <p className="text-[13px] text-muted" role="status">正在加载…</p>}
        {state.status === "error" && (
          <div className="flex items-center justify-between gap-3 text-[13px] text-muted">
            <p role="status">暂时无法加载获取方式</p>
            <Button size="sm" variant="secondary" onPress={retry}>
              重试
            </Button>
          </div>
        )}
        {state.status === "ready" && (methods.length > 0 ? (
          <ul className="divide-y divide-separator border-y border-separator">
            {methods.map(({ title, target, icon: Icon }, index) => (
              <li key={`${target}-${index}`}>
                <Link
                  to={{ pathname: target, search }}
                  className="flex min-h-12 items-center justify-between gap-3 py-3 text-[14px] text-foreground active:opacity-70"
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

export default function BoostQuotaPage() {
  const isPc = useIsPcPlatform();
  return isPc ? <DesktopBoostQuotaPage /> : <MobileBoostQuotaPage />;
}
