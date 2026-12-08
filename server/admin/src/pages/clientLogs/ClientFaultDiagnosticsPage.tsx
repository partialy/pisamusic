import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import FaultReportsPage from "../FaultReportsPage";
import PlaybackSourceTracesPage from "../PlaybackSourceTracesPage";

export default function ClientFaultDiagnosticsPage() {
  return (
    <AdminTabbedPage
      route="clientFaultDiagnostics"
      title="故障诊断"
      description="集中排查播放故障、应用崩溃与换源流程追踪记录。"
      content={{
        playbackFault: <FaultReportsPage key="play_url" fixedScene="play_url" />,
        appCrash: <FaultReportsPage key="app_crash" fixedScene="app_crash" />,
        sourceTraces: <PlaybackSourceTracesPage />,
      }}
    />
  );
}
