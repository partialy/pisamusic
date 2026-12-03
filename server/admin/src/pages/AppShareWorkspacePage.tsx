import AdminTabbedPage from "../components/system/AdminTabbedPage";
import AppShareRecordsPage from "./AppShareRecordsPage";
import AppSharePage from "./AppSharePage";

export default function AppShareWorkspacePage() {
  return <AdminTabbedPage route="appShareRecords" title="分享记录" description="查看 App 推广统计并维护分享配置。"
    content={{ records: <AppShareRecordsPage />, config: <AppSharePage /> }} />;
}
