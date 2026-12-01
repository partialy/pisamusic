import { Route, Routes } from "react-router-dom";
import DesktopShell from "./components/DesktopShell";
import DesktopServiceHomePage from "./pages/DesktopServiceHomePage";
import DesktopQuotaRulesPage from "./pages/DesktopQuotaRulesPage";
import DesktopQualityGuidePage from "./pages/DesktopQualityGuidePage";
import DesktopQuotaQueryPage from "./pages/DesktopQuotaQueryPage";
import DesktopBoostQuotaPage from "./pages/DesktopBoostQuotaPage";
import DesktopCheckinPage from "./pages/DesktopCheckinPage";
import DesktopCheckinHistoryPage from "./pages/DesktopCheckinHistoryPage";
import DesktopRedeemPage from "./pages/DesktopRedeemPage";
import DesktopFaqListPage from "./pages/DesktopFaqListPage";
import DesktopFaqDetailPage from "./pages/DesktopFaqDetailPage";
import { DesktopGenericPlaceholderPage, DesktopComingSoonPage } from "./pages/DesktopPlaceholderPages";

export default function DesktopRoutes() {
  return (
    <Routes>
      <Route element={<DesktopShell />}>
        <Route path="/" element={<DesktopServiceHomePage />} />
        <Route path="/quota-rules" element={<DesktopQuotaRulesPage />} />
        <Route path="/quality" element={<DesktopQualityGuidePage />} />
        <Route path="/quota" element={<DesktopQuotaQueryPage />} />
        <Route path="/boost" element={<DesktopBoostQuotaPage />} />
        <Route path="/checkin" element={<DesktopCheckinPage />} />
        <Route path="/checkin/history" element={<DesktopCheckinHistoryPage />} />
        <Route path="/redeem" element={<DesktopRedeemPage />} />
        <Route path="/activity" element={<DesktopGenericPlaceholderPage title="活动中心" description="限时活动与福利任务说明（后续开放）。" />} />
        <Route path="/contact" element={<DesktopComingSoonPage title="联系作者" />} />
        <Route path="/docs" element={<DesktopFaqListPage />} />
        <Route path="/docs/:id" element={<DesktopFaqDetailPage />} />
        <Route path="*" element={<DesktopGenericPlaceholderPage title="页面建设中" description="当前页面正在规划开发，请查看下方常用说明入口。" />} />
      </Route>
    </Routes>
  );
}
