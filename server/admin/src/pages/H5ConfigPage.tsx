import AdminTabbedPage from "../components/system/AdminTabbedPage";
import BusinessPagesPage from "./BusinessPagesPage";
import H5ApiProxyPage from "./system/H5ApiProxyPage";

export default function H5ConfigPage() {
  return <AdminTabbedPage route="businessPages" title="H5配置" description="管理 H5 业务域名、页面导航、实时预览与请求代理规则。"
    content={{ pages: <BusinessPagesPage />, proxy: <H5ApiProxyPage /> }} />;
}
