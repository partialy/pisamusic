import { useEffect } from "react";
import { Alert, Button, ConfigProvider, Skeleton, Tag } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { useAdminLayout } from "../../layouts/AdminLayoutContext";
import { useAdminConfigSection } from "../../hooks/useAdminConfigSection";
import { useDownloadQuotaWorkspace } from "../../hooks/useDownloadQuotaWorkspace";
import PlaybackQualityPolicySection from "../../components/songPlayback/PlaybackQualityPolicySection";
import GuestPlaybackPolicySection from "../../components/songPlayback/GuestPlaybackPolicySection";
import PlaybackSourceFallbackSection from "../../components/songPlayback/PlaybackSourceFallbackSection";
import TierPoliciesSection from "../../components/songDownloads/TierPoliciesSection";
import DownloadSourceFallbackSection from "../../components/songDownloads/DownloadSourceFallbackSection";
import DownloadQualityMappingSection from "../../components/songDownloads/DownloadQualityMappingSection";

export default function DownloadQuotaPage() {
  useAdminConfigSection();
  const { registerPageActions, refreshCurrentPage } = useAdminLayout();
  const { guest, quality, sourceFallback, downloadFallback, downloadMapping, tiers, refreshAll } = useDownloadQuotaWorkspace();
  const saving = Boolean(guest.saving || quality.saving || sourceFallback.saving || downloadFallback.saving || downloadMapping.saving || tiers.saving);

  useEffect(() => {
    registerPageActions({ refresh: refreshAll });
    return () => registerPageActions(null);
  }, [refreshAll, registerPageActions]);

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h2 className="pisa-panel-title">播放与下载配置</h2>
            <Tag style={{ marginInlineEnd: 0 }}>权限与配额</Tag>
            {(guest.dirty || quality.dirty || sourceFallback.dirty || downloadFallback.dirty || downloadMapping.dirty || tiers.dirty) && <Tag color="warning">有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">
            统一维护游客播放、非会员播放音质、自动换源与下载配额。各分组独立读取和保存。
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button icon={<ReloadOutlined />} loading={guest.loading || quality.loading || sourceFallback.loading || downloadFallback.loading || downloadMapping.loading || tiers.loading}
            disabled={saving} onClick={refreshCurrentPage}>
            刷新全部
          </Button>
        </div>
      </header>

      <div className="pisa-panel-grid-2">
        <div id="admin-config-guest-playback"><GuestPlaybackPolicySection editor={guest} /></div>
        <div id="admin-config-playback-quality"><PlaybackQualityPolicySection editor={quality} /></div>
      </div>
      <div className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,25rem),1fr))] items-stretch gap-4">
        <div id="admin-config-source-fallback"><PlaybackSourceFallbackSection editor={sourceFallback} /></div>
        <div id="admin-config-download-source-fallback"><DownloadSourceFallbackSection editor={downloadFallback} /></div>
      </div>
      <div id="admin-config-download-quality-mapping"><DownloadQualityMappingSection editor={downloadMapping}/></div>
      <div id="admin-config-download-tiers">
        {tiers.error && <Alert type="error" showIcon message={tiers.error} className="mb-3"
          action={!tiers.draft && <Button size="small" onClick={() => void tiers.reload()}>重试</Button>} />}
        {tiers.draft ? (
          <ConfigProvider componentDisabled={tiers.loading || tiers.saving}>
            <TierPoliciesSection
              policies={tiers.draft}
              loading={tiers.loading}
              saving={Boolean(tiers.saving)}
              dirty={tiers.dirty}
              onChange={tiers.change}
              onSave={() => { if (tiers.draft) void tiers.save(tiers.draft); }}
            />
          </ConfigProvider>
        ) : !tiers.error && (
          <section className="pisa-panel"><div className="pisa-panel-body"><Skeleton active paragraph={{ rows: 6 }} /></div></section>
        )}
      </div>
    </div>
  );
}
