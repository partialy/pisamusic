import AdminTabbedPage from "../components/system/AdminTabbedPage";
import FeedbackManagementPage from "./FeedbackManagementPage";
import SystemFeedbackFormPage from "./system/SystemFeedbackFormPage";

export default function FeedbackPage() {
  return <AdminTabbedPage route="feedback" title="反馈管理" description="查看用户反馈、发送回复并配置客户端反馈表单。"
    content={{ records: <FeedbackManagementPage />, config: <SystemFeedbackFormPage /> }} />;
}
