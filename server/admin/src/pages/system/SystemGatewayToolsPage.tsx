import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import SystemGatewayPage from "./SystemGatewayPage";
import DecryptToolPage from "./DecryptToolPage";

export default function SystemGatewayToolsPage() {
  return <AdminTabbedPage route="systemGateway" title="网关与端点" description="管理网关签名、音源端点，并使用本地加解密工具。"
    content={{ gateway: <SystemGatewayPage />, decrypt: <DecryptToolPage /> }} />;
}
