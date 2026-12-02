import { useCallback, useEffect, useState } from "react";
import { message } from "antd";
import type { FileRecordInfo } from "../types/config";
import { deleteFileRecord, fetchFileRecords } from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import FileManagementTab, { type FileFilters } from "../components/tabs/FileManagementTab";
import FileRecordDetailModal from "../components/modals/FileRecordDetailModal";

type FilesTabState = {
  filters: FileFilters;
  offset: number;
};

const DEFAULT_FILTERS: FileFilters = {
  status: "uploaded",
  usageType: "all",
  provider: "all",
  keyword: "",
};

export default function FileManagementPage() {
  const { themeColor, registerPageActions, getTabState, setTabState } = useAdminLayout();
  const savedState = getTabState<FilesTabState>("files");

  const [files, setFiles] = useState<FileRecordInfo[]>([]);
  const [fileTotal, setFileTotal] = useState(0);
  const [fileOffset, setFileOffset] = useState<number>(() => savedState?.offset ?? 0);
  const [fileLimit] = useState(20);
  const [fileLoading, setFileLoading] = useState(false);
  const [deletingFileId, setDeletingFileId] = useState<string | null>(null);
  const [selectedFileRecord, setSelectedFileRecord] = useState<FileRecordInfo | null>(null);
  const [fileFilters, setFileFilters] = useState<FileFilters>(
    () => savedState?.filters ?? DEFAULT_FILTERS,
  );

  useEffect(() => {
    setTabState<FilesTabState>("files", {
      filters: fileFilters,
      offset: fileOffset,
    });
  }, [fileFilters, fileOffset, setTabState]);

  const loadFiles = useCallback(async () => {
    setFileLoading(true);
    try {
      const result = await fetchFileRecords({
        ...fileFilters,
        offset: fileOffset,
        limit: fileLimit,
      });
      setFiles(result.list);
      setFileTotal(result.total);
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "加载文件记录失败");
    } finally {
      setFileLoading(false);
    }
  }, [fileFilters, fileOffset, fileLimit]);

  useEffect(() => {
    registerPageActions({ refresh: loadFiles });
    return () => registerPageActions(null);
  }, [loadFiles, registerPageActions]);

  useEffect(() => {
    void loadFiles();
  }, [loadFiles]);

  const handleFileFilterChange = (next: FileFilters) => {
    setFileFilters(next);
    setFileOffset(0);
  };

  const handleDeleteFileRecord = async (file: FileRecordInfo) => {
    setDeletingFileId(file.id);
    try {
      const result = await deleteFileRecord(file.id);
      void message.success(result.msg || `已删除 ${file.fileName}`);
      if (selectedFileRecord?.id === file.id) {
        setSelectedFileRecord(null);
      }
      await loadFiles();
    } catch (e) {
      void message.error(e instanceof Error ? e.message : "删除文件失败");
    } finally {
      setDeletingFileId(null);
    }
  };

  return (
    <>
      <FileManagementTab
        files={files}
        total={fileTotal}
        offset={fileOffset}
        limit={fileLimit}
        filters={fileFilters}
        loading={fileLoading}
        deletingId={deletingFileId}
        themeColor={themeColor}
        onFilterChange={handleFileFilterChange}
        onPageChange={setFileOffset}
        onRefresh={() => void loadFiles()}
        onView={setSelectedFileRecord}
        onDelete={(file) => void handleDeleteFileRecord(file)}
      />

      {selectedFileRecord ? (
        <FileRecordDetailModal
          file={selectedFileRecord}
          themeColor={themeColor}
          onClose={() => setSelectedFileRecord(null)}
        />
      ) : null}
    </>
  );
}
