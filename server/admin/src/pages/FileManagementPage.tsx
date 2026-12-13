import { useCallback, useEffect, useRef, useState } from "react";
import { message } from "antd";
import { useSearchParams } from "react-router-dom";
import type { FileRecordInfo } from "../types/config";
import { deleteFileRecord, fetchFileRecords } from "../api/client";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import FileManagementTab, { type FileFilters } from "../components/tabs/FileManagementTab";
import FileRecordDetailModal from "../components/modals/FileRecordDetailModal";
import FileMigrationHistoryDrawer from "../components/modals/FileMigrationHistoryDrawer";
import FileMigrationModal from "../components/modals/FileMigrationModal";
import FileBatchDeleteModal from "../components/modals/FileBatchDeleteModal";
import FileCompressionModal from "../components/modals/FileCompressionModal";
import FileBatchCompressionModal from "../components/modals/FileBatchCompressionModal";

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
  const [migrationFiles, setMigrationFiles] = useState<FileRecordInfo[]>([]);
  const [batchFiles, setBatchFiles] = useState<FileRecordInfo[]>([]);
  const [compressionFile, setCompressionFile] = useState<FileRecordInfo>();
  const [compressionFiles, setCompressionFiles] = useState<FileRecordInfo[]>([]);
  const loadRevision = useRef(0);
  const [searchParams, setSearchParams] = useSearchParams();
  const migrationHistory = searchParams.get("migration") === "1";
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
    const revision = ++loadRevision.current;
    setFileLoading(true);
    try {
      const result = await fetchFileRecords({
        ...fileFilters,
        offset: fileOffset,
        limit: fileLimit,
      });
      if (revision !== loadRevision.current) return;
      if (fileOffset > 0 && fileOffset >= result.total) {
        setFileOffset(Math.max(0, Math.floor((result.total - 1) / fileLimit) * fileLimit));
        return;
      }
      setFiles(result.list);
      setFileTotal(result.total);
    } catch (e) {
      if (revision === loadRevision.current) void message.error(e instanceof Error ? e.message : "加载文件记录失败");
    } finally {
      if (revision === loadRevision.current) setFileLoading(false);
    }
  }, [fileFilters, fileOffset, fileLimit]);

  useEffect(() => {
    registerPageActions({ refresh: loadFiles });
    return () => registerPageActions(null);
  }, [loadFiles, registerPageActions]);

  useEffect(() => {
    void loadFiles();
    return () => { loadRevision.current++; };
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

  const setHistoryOpen = (open: boolean) => {
    setSearchParams((previous) => {
      const next = new URLSearchParams(previous);
      if (open) next.set("migration", "1");
      else next.delete("migration");
      return next;
    }, { replace: true });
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
        onDeleteBatch={setBatchFiles}
        onCompress={setCompressionFile}
        onCompressBatch={setCompressionFiles}
        onMigrate={setMigrationFiles}
        onMigrationHistory={() => setHistoryOpen(true)}
      />

      {selectedFileRecord ? (
        <FileRecordDetailModal
          file={selectedFileRecord}
          themeColor={themeColor}
          onClose={() => setSelectedFileRecord(null)}
          onCompress={() => setCompressionFile(selectedFileRecord)}
        />
      ) : null}
      {migrationFiles.length > 0 && <FileMigrationModal files={migrationFiles}
        onClose={() => setMigrationFiles([])}
        onStarted={() => { setMigrationFiles([]); setHistoryOpen(true); }} />}
      {migrationHistory && <FileMigrationHistoryDrawer onClose={() => setHistoryOpen(false)}
        onChanged={() => { setSelectedFileRecord(null); void loadFiles(); }} />}
      {batchFiles.length > 0 && <FileBatchDeleteModal files={batchFiles}
        onClose={() => setBatchFiles([])}
        onChanged={() => { setSelectedFileRecord(null); void loadFiles(); }} />}
      {compressionFile && <FileCompressionModal key={compressionFile.id} file={compressionFile}
        onClose={() => setCompressionFile(undefined)}
        onChanged={() => {
          setSelectedFileRecord(null);
          setCompressionFile(undefined);
          void message.success("图片替换成功，可立即删除列表中的「压缩前原图」");
          void loadFiles();
        }} />}
      {compressionFiles.length > 0 && <FileBatchCompressionModal files={compressionFiles}
        onClose={() => setCompressionFiles([])}
        onChanged={() => { setSelectedFileRecord(null); void loadFiles(); }} />}
    </>
  );
}
