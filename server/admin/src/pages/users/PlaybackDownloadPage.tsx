import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import DownloadQuotaPage from "./DownloadQuotaPage";
import DownloadPermissionsPage from "./DownloadPermissionsPage";
import SongDownloadsPage from "../SongDownloadsPage";
import ExtraQuotaLedgerTab from "../../components/songDownloads/ExtraQuotaLedgerTab";

export default function PlaybackDownloadPage() {
  return <AdminTabbedPage route="downloadQuota" title="播放与下载" description="管理播放与下载策略、用户权限、下载统计与配额用量。"
    content={{
      policy: <DownloadQuotaPage />,
      permissions: <DownloadPermissionsPage />,
      overview: <SongDownloadsPage view="overview" />,
      leaderboard: <SongDownloadsPage view="leaderboard" />,
      records: <SongDownloadsPage view="records" />,
      quota: <SongDownloadsPage view="quota" />,
      extraLedger: <ExtraQuotaLedgerTab />,
    }} />;
}
