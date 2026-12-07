import { useCallback, useEffect, useMemo, useState } from "react";
import { Button, message } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import type { AdminFaultReportDetail, AdminFaultReportFilter, AdminFaultReportListItem, FaultReportStatus } from "../types/config";
import {
  deleteAdminFaultReport, fetchAdminFaultReportDetail, fetchAdminFaultReports, updateAdminFaultReportStatus,
} from "../api/client";
import { downloadFaultReportLogJson, downloadFaultReportLogsZip } from "../utils/faultReportExport";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import FaultReportsManagementTab from "../components/tabs/FaultReportsManagementTab";
import FaultReportDetailDrawer from "../components/modals/FaultReportDetailDrawer";

const PAGE_SIZE = 20;
type Workspace = {
  filter: AdminFaultReportFilter;
  offset: number;
  listRevision: number;
  operation?: { id: string; type: "status" | "delete" };
};

export default function FaultReportsPage({ fixedScene }: { fixedScene?: "play_url" | "app_crash" } = {}) {
  const { registerPageActions, refreshCurrentPage } = useAdminLayout();
  const storeKey = fixedScene ? "clientFaultDiagnostics" : "faultReports";
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>(storeKey, { offset: 0, filter: fixedScene ? { scene: fixedScene } : {}, listRevision: 0 });
  const { filter, offset, listRevision, operation } = snapshot;
  const effectiveFilter = useMemo(
    () => (fixedScene ? { ...filter, scene: fixedScene } : filter),
    [filter, fixedScene],
  );
  const [messageApi, messageHolder] = message.useMessage();
  const [items, setItems] = useState<AdminFaultReportListItem[]>([]);
  const [total, setTotal] = useState(0);
  const [listLoading, setListLoading] = useState(true);
  const [listError, setListError] = useState<string>();
  const [selectedId, setSelectedId] = useState<string>();
  const [detail, setDetail] = useState<AdminFaultReportDetail>();
  const [detailError, setDetailError] = useState<string>();
  const [detailRevision, setDetailRevision] = useState(0);

  const refreshList = useCallback(() => { update({ listRevision: read().listRevision + 1 }); }, [read, update]);
  useEffect(() => {
    registerPageActions({ refresh: refreshList });
    return () => registerPageActions(null);
  }, [refreshList, registerPageActions]);

  useEffect(() => {
    let active = true;
    setListLoading(true);
    setListError(undefined);
    setItems([]);
    void fetchAdminFaultReports({ ...effectiveFilter, offset, limit: PAGE_SIZE }).then((data) => {
      if (!active) return;
      const lastOffset = Math.max(0, Math.ceil(data.total / PAGE_SIZE) - 1) * PAGE_SIZE;
      if (offset > lastOffset) {
        update({ offset: lastOffset });
        return;
      }
      setItems(data.list);
      setTotal(data.total);
    }).catch((error) => {
      if (active) setListError(error instanceof Error ? error.message : "故障上报读取失败");
    }).finally(() => { if (active) setListLoading(false); });
    return () => { active = false; };
  }, [effectiveFilter, offset, listRevision, update]);

  useEffect(() => {
    if (!selectedId) return;
    let active = true;
    setDetailError(undefined);
    void fetchAdminFaultReportDetail(selectedId).then((detail) => {
      if (active) setDetail(detail);
    }).catch((error) => {
      if (active) setDetailError(error instanceof Error ? error.message : "加载故障详情失败");
    });
    return () => { active = false; };
  }, [selectedId, detailRevision]);

  function openDetail(id: string) {
    if (read().operation) return;
    setDetail(undefined);
    setDetailError(undefined);
    setSelectedId(id);
  }

  function closeDetail() {
    if (read().operation) return;
    setSelectedId(undefined);
    setDetail(undefined);
  }

  async function changeStatus(status: FaultReportStatus) {
    if (!detail || read().operation || !update({ operation: { id: detail.id, type: "status" } })) return;
    try {
      const updated = await updateAdminFaultReportStatus(detail.id, status);
      setDetail((current) => current?.id === updated.id ? updated : current);
      refreshList();
      void messageApi.success(status === "processed" ? "故障已标记为已处理" : "故障已恢复为待处理");
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "状态更新失败");
    } finally {
      update({ operation: undefined });
    }
  }

  async function deleteReport(id: string) {
    if (read().operation || !update({ operation: { id, type: "delete" } })) return;
    try {
      await deleteAdminFaultReport(id);
      if (selectedId === id) {
        setDetail(undefined);
        setSelectedId(undefined);
      }
      refreshList();
      void messageApi.success("故障报告已删除");
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "删除故障报告失败");
    } finally {
      update({ operation: undefined });
    }
  }

  function exportLog(index: number) {
    if (!detail) return;
    try {
      downloadFaultReportLogJson(detail, index);
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "导出故障日志失败");
    }
  }

  function exportAll() {
    if (!detail) return;
    try {
      downloadFaultReportLogsZip(detail);
    } catch (error) {
      void messageApi.error(error instanceof Error ? error.message : "导出故障日志压缩包失败");
    }
  }

  return (
    <div className="pisa-page">
      {messageHolder}
      <header className="pisa-page-header">
        <div>
          <h1 className="pisa-page-title">故障管理</h1>
          <p className="pisa-page-desc">查看客户端故障报告与日志，更新处理状态或导出日志。</p>
        </div>
        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={listLoading} disabled={!!operation} onClick={refreshCurrentPage}>刷新</Button>
        </div>
      </header>
      <FaultReportsManagementTab
        items={items}
        filter={effectiveFilter}
        lockedScene={fixedScene}
        offset={offset}
        limit={PAGE_SIZE}
        total={total}
        loading={listLoading}
        error={listError}
        busy={!!operation}
        deletingId={operation?.type === "delete" ? operation.id : undefined}
        onFilterChange={(filter) => update({ filter, offset: 0 })}
        onPageChange={(offset) => update({ offset })}
        onRefresh={refreshList}
        onView={openDetail}
        onDelete={deleteReport}
      />
      {selectedId && (
        <FaultReportDetailDrawer
          key={selectedId}
          report={detail}
          error={detailError}
          busy={!!operation}
          saving={operation?.type === "status"}
          deleting={operation?.type === "delete"}
          onRetry={() => setDetailRevision((value) => value + 1)}
          onStatusChange={(status) => void changeStatus(status)}
          onExportLog={exportLog}
          onExportAll={exportAll}
          onDelete={() => deleteReport(selectedId)}
          onClose={closeDetail}
        />
      )}
    </div>
  );
}
