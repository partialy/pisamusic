import { useCallback, useEffect, useState } from "react";
import { Button, Tabs } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import SongDownloadQuotaTab, { DEFAULT_QUOTA_FILTERS } from "../components/songDownloads/SongDownloadQuotaTab";
import SongDownloadRecordsTab, { DEFAULT_RECORD_FILTERS } from "../components/songDownloads/SongDownloadRecordsTab";
import SongDownloadsOverviewTab, { DEFAULT_OVERVIEW_FILTERS } from "../components/songDownloads/SongDownloadsOverviewTab";

type View = "overview" | "records" | "quota";
const INITIAL_WORKSPACE = {
  view: "overview" as View,
  overview: DEFAULT_OVERVIEW_FILTERS,
  records: DEFAULT_RECORD_FILTERS,
  quota: DEFAULT_QUOTA_FILTERS,
};

export default function SongDownloadsPage() {
  const { themeColor, registerPageActions, refreshCurrentPage } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore("songDownloads", INITIAL_WORKSPACE);
  const [revisions, setRevisions] = useState({ overview: 0, records: 0, quota: 0 });

  const refreshActiveView = useCallback(() => {
    const { view } = read();
    setRevisions((current) => ({ ...current, [view]: current[view] + 1 }));
  }, [read]);

  useEffect(() => {
    registerPageActions({ refresh: refreshActiveView });
    return () => registerPageActions(null);
  }, [registerPageActions, refreshActiveView]);

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">歌曲下载</h1>
          <p className="pisa-page-desc">查看歌曲下载趋势、下载流水与用户和设备的配额用量。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} onClick={refreshCurrentPage}>刷新</Button>
        </div>
      </header>
      <Tabs
        activeKey={snapshot.view}
        onChange={(view) => {
          if (view === "overview" || view === "records" || view === "quota") update({ view });
        }}
        items={[
          {
            key: "overview",
            label: "概览与排行",
            children: (
              <SongDownloadsOverviewTab
                themeColor={themeColor}
                filters={snapshot.overview}
                onFiltersChange={(overview) => update({ overview })}
                refreshVersion={revisions.overview}
              />
            ),
          },
          {
            key: "records",
            label: "下载流水",
            children: (
              <SongDownloadRecordsTab
                filters={snapshot.records}
                onFiltersChange={(records) => update({ records })}
                refreshVersion={revisions.records}
              />
            ),
          },
          {
            key: "quota",
            label: "配额用量明细",
            children: (
              <SongDownloadQuotaTab
                filters={snapshot.quota}
                onFiltersChange={(quota) => update({ quota })}
                refreshVersion={revisions.quota}
              />
            ),
          },
        ]}
      />
    </div>
  );
}
