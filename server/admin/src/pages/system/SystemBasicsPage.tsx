import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import SystemAvailabilityPage from "./SystemAvailabilityPage";
import SystemEmailPage from "./SystemEmailPage";
import SystemBootstrapPage from "./SystemBootstrapPage";
import SystemDiscoverPage from "./SystemDiscoverPage";
import RuntimeConfigTab from "../../components/tabs/RuntimeConfigTab";

export default function SystemBasicsPage() {
  return <AdminTabbedPage route="systemBasics" title="基础配置" description="管理客户端可用性、邮件服务、启动更新、发现页与数据同步。"
    content={{
      availability: <SystemAvailabilityPage />,
      email: <SystemEmailPage />,
      bootstrap: <SystemBootstrapPage />,
      discover: <SystemDiscoverPage />,
      sync: <RuntimeConfigTab scope="systemSync" embedded />,
    }} />;
}
