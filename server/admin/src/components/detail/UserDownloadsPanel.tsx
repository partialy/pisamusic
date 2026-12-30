import { useState } from "react";
import SongDownloadRecordsTab, { DEFAULT_RECORD_FILTERS } from "../songDownloads/SongDownloadRecordsTab";

export default function UserDownloadsPanel({ userId }: { userId: string }) {
  const [filters, setFilters] = useState(DEFAULT_RECORD_FILTERS);
  return <SongDownloadRecordsTab
    filters={filters}
    onFiltersChange={setFilters}
    refreshVersion={0}
    fixedUserId={userId}
  />;
}
