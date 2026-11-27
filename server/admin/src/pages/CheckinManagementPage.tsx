import { useState } from "react";
import { Tabs } from "antd";
import CheckinConfigTab from "../components/checkin/CheckinConfigTab";
import CheckinLogsTab from "../components/checkin/CheckinLogsTab";

export default function CheckinManagementPage() {
  const [activeTab, setActiveTab] = useState("logs");

  return (
    <div className="space-y-4">
      <Tabs
        activeKey={activeTab}
        onChange={setActiveTab}
        items={[
          {
            key: "logs",
            label: "签到概览与记录",
            children: <CheckinLogsTab />,
          },
          {
            key: "config",
            label: "签到规则配置",
            children: <CheckinConfigTab />,
          },
        ]}
      />
    </div>
  );
}
