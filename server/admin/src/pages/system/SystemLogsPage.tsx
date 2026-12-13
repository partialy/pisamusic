import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import AdminLoginLogsTab from "../../components/system/AdminLoginLogsTab";

export default function SystemLogsPage(){
  return <AdminTabbedPage route="systemLogs" title="系统日志" description="查看管理后台的安全审计记录。"
    content={{login:<AdminLoginLogsTab/>}}/>;
}
