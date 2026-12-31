import AdminTabbedPage from "../../components/system/AdminTabbedPage";
import DefaultPermissionsTab from "../../components/permissions/DefaultPermissionsTab";
import VipPrivilegesTab from "../../components/permissions/VipPrivilegesTab";
import UserPermissionsOverviewTab from "../../components/permissions/UserPermissionsOverviewTab";

export default function PermissionCenterPage() {
  return (
    <AdminTabbedPage
      route="permissions"
      title="权限配置"
      description="统一管理默认权限、VIP 特权与用户单独权限（开 = 允许，关 = 不允许）。"
      content={{
        defaults: <DefaultPermissionsTab />,
        vip: <VipPrivilegesTab />,
        users: <UserPermissionsOverviewTab />,
      }}
    />
  );
}
