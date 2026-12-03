import { Alert, Button, Collapse, Descriptions, Drawer, Popconfirm, Skeleton, Tag, Typography } from "antd";
import { DeleteOutlined, DownloadOutlined } from "@ant-design/icons";
import type { AdminFaultReportDetail, FaultReportStatus } from "../../types/config";
import { FAULT_REPORT_SCENE_LABELS, FAULT_REPORT_STATUS_LABELS, formatFaultReportTime } from "../../utils/faultReports";

const { Text } = Typography;

type Props = {
  report?: AdminFaultReportDetail;
  error?: string;
  busy: boolean;
  saving: boolean;
  deleting: boolean;
  onRetry: () => void;
  onStatusChange: (status: FaultReportStatus) => void;
  onExportLog: (index: number) => void;
  onExportAll: () => void;
  onDelete: () => Promise<void>;
  onClose: () => void;
};

function LogField({ label, value }: { label: string; value: string | undefined | null }) {
  if (!value) return null;
  return (
    <div className="rounded-md border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-2.5">
      <span className="mb-1 block text-xs font-medium pisa-text-secondary">{label}</span>
      <pre className="m-0 max-h-48 overflow-auto whitespace-pre-wrap break-all pisa-mono text-xs leading-5 pisa-text-primary">
        {value}
      </pre>
    </div>
  );
}

export default function FaultReportDetailDrawer({
  report, error, busy, saving, deleting, onRetry, onStatusChange, onExportLog, onExportAll, onDelete, onClose,
}: Props) {
  const isProcessed = report?.status === "processed";
  const nextStatus: FaultReportStatus = isProcessed ? "pending" : "processed";
  const isDesktop = report?.platform === "desktop";
  const isAppCrash = report?.scene === "app_crash";
  const sceneTagColor = isAppCrash ? "red" : isDesktop ? "blue" : "cyan";

  const collapseItems = (report?.logs ?? []).map((log, index) => ({
    key: log.clientLogId || String(index),
    label: (
      <div className="flex items-center justify-between gap-3 pr-2">
        <div className="flex items-center gap-2 min-w-0">
          <Tag color="blue">#{index + 1}</Tag>
          <Text strong className="text-xs pisa-text-primary truncate">
            {log.methodName || log.failureType}
          </Text>
          <span className="text-xs pisa-text-secondary truncate hidden sm:inline">
            {isAppCrash
              ? `${formatFaultReportTime(log.occurredAt)} · ${log.failureType || "crash"} · ${log.errorType || "Throwable"}`
              : isDesktop
                ? `${formatFaultReportTime(log.occurredAt)} · ${log.requestMethod || "-"} · ${log.errorType || "network"}`
                : `${formatFaultReportTime(log.occurredAt)} · ${log.songSource || ""}/${log.songId || ""} · ${log.quality || "auto"}`}
          </span>
        </div>

        <Button
          size="small"
          type="text"
          aria-label={"导出第 " + (index + 1) + " 条日志"}
          icon={<DownloadOutlined />}
          disabled={busy}
          onClick={(e) => {
            e.stopPropagation();
            onExportLog(index);
          }}
        >
          导出单条
        </Button>
      </div>
    ),
    children: (
      <div className="space-y-2 pt-1">
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          <LogField label="失败类型" value={log.failureType} />
          {!isAppCrash && (
            <LogField
              label={isDesktop ? "HTTP 方法 / 状态码" : "HTTP / Nonce ID"}
              value={`${log.requestMethod || "-"} ${log.responseCode ?? "-"} / ${log.nonceId || "-"}`}
            />
          )}
        </div>

        {!isAppCrash && <LogField label="请求完整地址" value={log.requestUrl} />}
        {!isDesktop && !isAppCrash && <LogField label="解析音频直链" value={log.resolvedUrl} />}
        <LogField
          label={isAppCrash ? "线程上下文 (JSON)" : "请求参数 (JSON)"}
          value={log.requestParamsJson}
        />
        {!isAppCrash && <LogField label="响应体 (Response Body)" value={log.responseBody} />}
        <LogField
          label="异常信息"
          value={`${log.errorType || ""}\n${log.errorMessage || ""}`.trim()}
        />
        <LogField label="调用栈 (Stack Trace)" value={log.stackTrace} />
      </div>
    ),
  }));

  return (
    <Drawer
      open
      title={(
        <div className="flex flex-wrap items-center gap-2">
          <span>故障上报批次详情</span>
          {report && (
            <>
              <Tag color={sceneTagColor}>{FAULT_REPORT_SCENE_LABELS[report.scene] || report.scene}</Tag>
              <Tag color={isProcessed ? "success" : "warning"}>{FAULT_REPORT_STATUS_LABELS[report.status] || report.status}</Tag>
            </>
          )}
        </div>
      )}
      width="min(100vw, 850px)"
      onClose={onClose}
      closable={!busy}
      keyboard={!busy}
      maskClosable={!busy}
      footer={report && (
        <div className="flex flex-wrap justify-end gap-2">
          <Button onClick={onClose} disabled={busy}>关闭详情</Button>
          <Button icon={<DownloadOutlined />} disabled={busy} onClick={onExportAll}>导出全部日志</Button>
          <Popconfirm
            title="确认删除该故障批次？"
            description="删除后将永久清理该故障报告及其全部子日志。"
            onConfirm={onDelete}
            okText="确认删除"
            cancelText="取消"
            okButtonProps={{ danger: true }}
          >
            <Button danger disabled={busy} loading={deleting} icon={<DeleteOutlined />}>删除批次</Button>
          </Popconfirm>
          <Button type="primary" loading={saving} disabled={busy} onClick={() => onStatusChange(nextStatus)}>
            {isProcessed ? "恢复为待处理" : "标记为已处理"}
          </Button>
        </div>
      )}
    >
      {error ? (
        <Alert type="error" showIcon message={error} action={<Button size="small" onClick={onRetry}>重试</Button>} />
      ) : !report ? <Skeleton active /> : (
        <div className="space-y-4">
          <Descriptions
            bordered
            size="small"
            column={{ xs: 1, sm: 2 }}
          >
            <Descriptions.Item label="报告 ID">
              <Text copyable className="pisa-mono break-all text-xs">{report.id}</Text>
            </Descriptions.Item>
            <Descriptions.Item label="上报用户">
              {report.userId ? (
                <Text copyable={{ text: report.userId }} className="font-mono text-xs pisa-text-primary">
                  {report.userId}
                </Text>
              ) : (
                <span className="pisa-text-tertiary">匿名上报</span>
              )}
            </Descriptions.Item>
            <Descriptions.Item label="App 版本">
              <Text strong className="font-mono text-xs">
                {report.appVersion}
                {report.appVersionCode > 0 ? ` (${report.appVersionCode})` : ""}
              </Text>
            </Descriptions.Item>
            <Descriptions.Item label="系统环境">
              {isDesktop
                ? `${report.brand} ${report.osVersion}`
                : `Android ${report.osVersion} / SDK ${report.sdkInt}`}
            </Descriptions.Item>
            <Descriptions.Item label="设备型号">
              {isDesktop
                ? `${report.model} / ${report.arch}`
                : `${report.brand} ${report.model}`}
            </Descriptions.Item>
            <Descriptions.Item label="网络类型">
              {report.networkType || "-"}
            </Descriptions.Item>
            <Descriptions.Item label="提交时间">
              {formatFaultReportTime(report.createdAt)}
            </Descriptions.Item>
          </Descriptions>

          <div>
            <div className="mb-2 flex items-center justify-between">
              <span className="text-xs font-bold pisa-text-primary">
                关联故障日志 ({report.logs.length} 条)
              </span>
            </div>

            {report.logs.length === 0 ? (
              <Alert type="info" showIcon message="该报告无子日志记录" />
            ) : (
              <Collapse
                defaultActiveKey={report.logs.length > 0 ? [report.logs[0].clientLogId || "0"] : []}
                items={collapseItems}
                size="small"
              />
            )}
          </div>
        </div>
      )}
    </Drawer>
  );
}
