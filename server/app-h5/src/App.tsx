import { useEffect, useState } from "react";
import { HashRouter, Route, Routes } from "react-router-dom";
import HostBlockedScreen from "./components/HostBlockedScreen";
import DesktopRoutes from "./desktop/DesktopRoutes";
import BoostQuotaPage from "./pages/BoostQuotaPage";
import CheckinHistoryPage from "./pages/CheckinHistoryPage";
import CheckinPage from "./pages/CheckinPage";
import QualityGuidePage from "./pages/QualityGuidePage";
import QuotaQueryPage from "./pages/QuotaQueryPage";
import QuotaRulesPage from "./pages/QuotaRulesPage";
import RedeemPage from "./pages/RedeemPage";
import FaqListPage from "./pages/FaqListPage";
import FaqDetailPage from "./pages/FaqDetailPage";
import { ComingSoonPage, GenericPlaceholderPage, ServiceHomePage } from "./pages/PlaceholderPages";
import { applyDocumentTheme, resolveAppDarkMode, useAppTheme } from "./utils/appTheme";
import { isElectronDesktopHost, useIsPcPlatform, verifyEmbeddedHostAccess } from "./utils/hostBridge";
import {
  applyParentPreviewMessage,
  markAdminPreviewAuthorized,
  parseAdminPreviewRequest,
  PREVIEW_MESSAGE_TYPE,
  verifyAdminPreviewToken,
} from "./utils/previewBridge";

export default function App() {
  useAppTheme();
  const isPc = useIsPcPlatform();

  useEffect(() => {
    if (typeof document === "undefined") return;
    if (isPc) {
      document.documentElement.setAttribute("data-platform", "pc");
    } else {
      document.documentElement.removeAttribute("data-platform");
    }
    if (isElectronDesktopHost()) {
      document.documentElement.setAttribute("data-host", "electron");
    } else {
      document.documentElement.removeAttribute("data-host");
    }
    applyDocumentTheme(resolveAppDarkMode());
  }, [isPc]);

  const [nativeHostAllowed, setNativeHostAllowed] = useState<boolean | null>(null);
  const [adminPreviewReq] = useState(() => parseAdminPreviewRequest());
  const [previewVerifyStatus, setPreviewVerifyStatus] = useState<"idle" | "verifying" | "authorized" | "denied">(() =>
    adminPreviewReq.isAdminPreview ? "verifying" : "idle",
  );

  useEffect(() => {
    let active = true;
    void verifyEmbeddedHostAccess().then(({ allowed }) => {
      if (active) setNativeHostAllowed(allowed);
    });
    return () => { active = false; };
  }, []);

  useEffect(() => {
    if (nativeHostAllowed !== false || !adminPreviewReq.isAdminPreview) return;
    const controller = new AbortController();
    setPreviewVerifyStatus("verifying");

    verifyAdminPreviewToken(adminPreviewReq.token, controller.signal)
      .then((result) => {
        if (controller.signal.aborted) return;
        if (result.valid) {
          markAdminPreviewAuthorized(true, adminPreviewReq.initialPreset);
          applyDocumentTheme(resolveAppDarkMode());
          setPreviewVerifyStatus("authorized");
        } else {
          markAdminPreviewAuthorized(false);
          setPreviewVerifyStatus("denied");
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          markAdminPreviewAuthorized(false);
          setPreviewVerifyStatus("denied");
        }
      });

    return () => controller.abort();
  }, [nativeHostAllowed, adminPreviewReq]);

  useEffect(() => {
    if (previewVerifyStatus !== "authorized") return;
    const onMessage = (event: MessageEvent) => {
      if (event.source !== window.parent) return;
      if (!event.data || typeof event.data !== "object") return;
      if ((event.data as { type?: unknown }).type !== PREVIEW_MESSAGE_TYPE) return;
      applyParentPreviewMessage(event.data);
      applyDocumentTheme(resolveAppDarkMode());
    };
    window.addEventListener("message", onMessage);
    return () => window.removeEventListener("message", onMessage);
  }, [previewVerifyStatus]);

  if (nativeHostAllowed === null) return null;
  if (!nativeHostAllowed && adminPreviewReq.isAdminPreview) {
    if (previewVerifyStatus === "verifying") {
      return (
        <div className="flex min-h-dvh w-full items-center justify-center bg-background text-sm text-muted">
          正在校验后台预览授权…
        </div>
      );
    }
    if (previewVerifyStatus !== "authorized") {
      return <HostBlockedScreen />;
    }
  } else if (!nativeHostAllowed) {
    return <HostBlockedScreen />;
  }

  return (
    <HashRouter>
      {isPc ? <DesktopRoutes /> : <Routes>
        <Route path="/" element={<ServiceHomePage />} />
        <Route path="/quota-rules" element={<QuotaRulesPage />} />
        <Route path="/quality" element={<QualityGuidePage />} />
        <Route path="/quota" element={<QuotaQueryPage />} />
        <Route path="/boost" element={<BoostQuotaPage />} />
        <Route path="/checkin" element={<CheckinPage />} />
        <Route path="/checkin/history" element={<CheckinHistoryPage />} />
        <Route
          path="/activity"
          element={<GenericPlaceholderPage title="活动中心" description="限时活动与福利任务说明（后续开放）。" />}
        />
        <Route path="/redeem" element={<RedeemPage />} />
        <Route path="/contact" element={<ComingSoonPage title="联系作者" />} />
        <Route path="/docs" element={<FaqListPage />} />
        <Route path="/docs/:id" element={<FaqDetailPage />} />
        <Route
          path="*"
          element={<GenericPlaceholderPage title="页面建设中" description="当前页面正在规划开发，请查看下方常用说明入口。" />}
        />
      </Routes>}
    </HashRouter>
  );
}
