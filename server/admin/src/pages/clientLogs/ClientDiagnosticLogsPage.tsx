import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import ClientLogEventsPanel from "../../components/clientLogs/ClientLogEventsPanel";
import ClientLogBatchesPage from "./ClientLogBatchesPage";

export default function ClientDiagnosticLogsPage() {
  return (
    <AdminTabbedPage
      route="clientDiagnosticLogs"
      title="诊断日志"
      description="集中查看与管理客户端上报的四类诊断日志（网络请求、代码报错、播放错误、下载错误）及上报批次。"
      content={{
        all: <ClientLogEventsPanel key="all" />,
        network: <ClientLogEventsPanel key="network" category="network" />,
        crash: <ClientLogEventsPanel key="crash" category="crash" />,
        playback: <ClientLogEventsPanel key="playback" category="playback" />,
        download: <ClientLogEventsPanel key="download" category="download" />,
        batches: <ClientLogBatchesPage embedded />,
      }}
    />
  );
}
