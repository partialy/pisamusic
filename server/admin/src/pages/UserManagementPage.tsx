import AdminTabbedPage from "../components/system/AdminTabbedPage";
import UserListPage from "./users/UserListPage";
import BenefitGrantHistoryTab from "../components/benefitGrants/BenefitGrantHistoryTab";
export default function UserManagementPage(){return <AdminTabbedPage route="users" title="用户管理" description="管理用户账号与权益发放记录" content={{users:<UserListPage/>,benefitGrants:<BenefitGrantHistoryTab/>}}/>;}