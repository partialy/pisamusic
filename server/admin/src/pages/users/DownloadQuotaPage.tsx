import { useCallback, useEffect, useState } from "react";
import { Button, Tag, message } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { fetchTierPolicies, saveTierPolicies } from "../../api/songDownloads";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useAdminConfigSection } from "../../hooks/useAdminConfigSection";
import PlaybackQualityPolicySection from "../../components/songPlayback/PlaybackQualityPolicySection";
import GuestPlaybackPolicySection from "../../components/songPlayback/GuestPlaybackPolicySection";
import TierPoliciesSection from "../../components/songDownloads/TierPoliciesSection";
import type { AdminTierPoliciesPayload } from "../../types/songDownloads";

const DEFAULT_TIER_POLICIES: AdminTierPoliciesPayload = {
  guest: { daily: 2, weekly: 10, monthly: 30, total: 30 },
  standard: { daily: 10, weekly: 100, monthly: 1000, total: null },
  standardBatchLimit: 10,
  registerGiftExtraCount: 10,
  vipTiers: [
    {
      level: 1,
      name: "VIP 1档",
      daily: null,
      weekly: null,
      monthly: null,
      total: null,
      batchLimit: 100,
    },
  ],
};

export default function DownloadQuotaPage() {
  useAdminConfigSection();
  const { registerPageActions } = useAdminLayout();
  const [policies, setPolicies] = useState<AdminTierPoliciesPayload>(DEFAULT_TIER_POLICIES);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [refreshKey, setRefreshKey] = useState(0);

  const loadTierPolicies = useCallback(async () => {
    setLoading(true);
    try {
      setPolicies(await fetchTierPolicies());
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "读取下载配额策略失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadTierPolicies();
  }, [loadTierPolicies, refreshKey]);

  const handleRefreshAll = useCallback(() => {
    setRefreshKey((k) => k + 1);
  }, []);

  useEffect(() => {
    registerPageActions({ refresh: handleRefreshAll });
    return () => registerPageActions(null);
  }, [handleRefreshAll, registerPageActions]);

  const handleSave = async () => {
    setSaving(true);
    try {
      const saved = await saveTierPolicies(policies);
      setPolicies(saved);
      void message.success("四档下载配额策略已保存");
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">播放与下载</h1>
            <Tag style={{ marginInlineEnd: 0 }}>权限与配额</Tag>
          </div>
          <p className="pisa-page-desc">
            统一维护游客播放次数、非会员音质路由与四级下载配额策略；三个分组独立取数与保存
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={loading} onClick={handleRefreshAll}>
            刷新全部
          </Button>
        </div>
      </header>

      <div className="pisa-panel-grid-2">
        <div id="admin-config-guest-playback"><GuestPlaybackPolicySection refreshKey={refreshKey} /></div>
        <div id="admin-config-playback-quality"><PlaybackQualityPolicySection refreshKey={refreshKey} /></div>
      </div>
      <div id="admin-config-download-tiers">
        <TierPoliciesSection
          policies={policies}
          loading={loading}
          saving={saving}
          onChange={setPolicies}
          onSave={() => void handleSave()}
        />
      </div>
    </div>
  );
}
