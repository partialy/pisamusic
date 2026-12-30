import { useCallback, useEffect, useState } from "react";
import { Button } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import SongDownloadQuotaTab, { DEFAULT_QUOTA_FILTERS } from "../components/songDownloads/SongDownloadQuotaTab";
import SongDownloadRecordsTab, { DEFAULT_RECORD_FILTERS } from "../components/songDownloads/SongDownloadRecordsTab";
import SongDownloadsOverviewTab, { DEFAULT_OVERVIEW_FILTERS } from "../components/songDownloads/SongDownloadsOverviewTab";
import DownloadLeaderboardTab, { DEFAULT_LEADERBOARD_FILTERS } from "../components/songDownloads/DownloadLeaderboardTab";

type View = "overview" | "leaderboard" | "records" | "quota";
const INITIAL_WORKSPACE = {
  overview: DEFAULT_OVERVIEW_FILTERS,
  leaderboard: DEFAULT_LEADERBOARD_FILTERS,
  records: DEFAULT_RECORD_FILTERS,
  quota: DEFAULT_QUOTA_FILTERS,
};
const LABELS: Record<View, { title: string; description: string }> = {
  overview: { title: "概览与排行", description: "查看歌曲下载趋势与排行。" },
  leaderboard: { title: "下载排行榜", description: "查看账号与游客设备的下载次数、活跃天数及批次排行。" },
  records: { title: "下载流水", description: "查看歌曲下载记录。" },
  quota: { title: "配额用量明细", description: "查看用户和设备的配额用量。" },
};

export default function SongDownloadsPage({ view }: { view: View }) {
  const { themeColor, registerPageActions, refreshCurrentPage } = useAdminLayout();
  const { snapshot, update } = useAdminWorkspaceStore("songDownloads", INITIAL_WORKSPACE);
  const [revision, setRevision] = useState(0);
  const refreshActiveView = useCallback(() => setRevision(current => current + 1), []);

  useEffect(() => {
    registerPageActions({ refresh: refreshActiveView });
    return () => registerPageActions(null);
  }, [registerPageActions, refreshActiveView]);

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <h2 className="pisa-panel-title">{LABELS[view].title}</h2>
          <p className="pisa-page-desc">{LABELS[view].description}</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} onClick={refreshCurrentPage}>刷新</Button>
        </div>
      </header>
      {view === "overview" && <SongDownloadsOverviewTab themeColor={themeColor} filters={snapshot.overview}
        onFiltersChange={(overview) => update({ overview })} refreshVersion={revision} />}
      {view === "leaderboard" && <DownloadLeaderboardTab filters={snapshot.leaderboard}
        onFiltersChange={(leaderboard) => update({ leaderboard })} refreshVersion={revision} />}
      {view === "records" && <SongDownloadRecordsTab filters={snapshot.records}
        onFiltersChange={(records) => update({ records })} refreshVersion={revision} />}
      {view === "quota" && <SongDownloadQuotaTab filters={snapshot.quota}
        onFiltersChange={(quota) => update({ quota })} refreshVersion={revision} />}
    </div>
  );
}
