import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import ClientLogEventsPanel from "../../components/clientLogs/ClientLogEventsPanel";

export default function ClientDiagnosticLogsPage() {
  return (
    <AdminTabbedPage
      route="clientDiagnosticLogs"
      title="诊断日志"
      description="按业务模块查看客户端上报的脱敏诊断事件与链路 Trace。"
      content={{
        playback: <ClientLogEventsPanel category="playback" />,
        download: <ClientLogEventsPanel category="download" />,
        search: <ClientLogEventsPanel category="search" />,
        network: <ClientLogEventsPanel category="network" />,
        system: <ClientLogEventsPanel category="system" />,
        webview: <ClientLogEventsPanel category="webview" />,
      }}
    />
  );
}
