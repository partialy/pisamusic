import { useEffect, useState } from "react";
import { Spin, Tabs, message } from "antd";
import { fetchTierPolicies, saveTierPolicies } from "../api/songDownloads";
import TierPoliciesSection from "../components/songDownloads/TierPoliciesSection";
import UserDownloadPermissionsTab from "../components/userPermissions/UserDownloadPermissionsTab";
import type { AdminTierPoliciesPayload } from "../types/songDownloads";

const DEFAULT_TIER_POLICIES: AdminTierPoliciesPayload = {
  guest: { daily: 2, weekly: 10, monthly: 30, total: 30 },
  standard: { daily: 10, weekly: 100, monthly: 1000, total: null },
  standardBatchLimit: 10,
  registerGiftExtraCount: 10,
  vipTiers: [{ level: 1, name: "VIP 1档", daily: null, weekly: null, monthly: null, total: null, batchLimit: 100 }],
};

function DownloadPoliciesTab() {
  const [policies, setPolicies] = useState<AdminTierPoliciesPayload>(DEFAULT_TIER_POLICIES);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    fetchTierPolicies()
      .then(setPolicies)
      .catch((err) => message.error(err instanceof Error ? err.message : "读取下载配额策略失败"))
      .finally(() => setLoading(false));
  }, []);

  const handleSave = async () => {
    setSaving(true);
    try {
      const saved = await saveTierPolicies(policies);
      setPolicies(saved);
      message.success("四档下载配额策略已保存");
    } catch (err) {
      message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  if (loading) {
    return (
      <div className="py-12 flex justify-center">
        <Spin />
      </div>
    );
  }

  return (
    <TierPoliciesSection
      policies={policies}
      saving={saving}
      onChange={setPolicies}
      onSave={() => void handleSave()}
    />
  );
}

export default function UserPermissionsPage() {
  return (
    <div className="space-y-4">
      <Tabs
        defaultActiveKey="permissions"
        items={[
          {
            key: "permissions",
            label: "下载权限",
            children: <UserDownloadPermissionsTab />,
          },
          {
            key: "policies",
            label: "下载配额策略",
            children: <DownloadPoliciesTab />,
          },
        ]}
      />
    </div>
  );
}
