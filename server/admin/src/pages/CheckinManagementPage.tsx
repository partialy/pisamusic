import { useCallback, useEffect, useState } from "react";
import { useLocation, useSearchParams } from "react-router-dom";
import { Alert, Button, ConfigProvider, Skeleton, Tabs, Tag, message } from "antd";
import { ReloadOutlined, SaveOutlined } from "@ant-design/icons";
import { fetchAdminCheckinConfig, saveAdminCheckinConfig, type CheckinConfig } from "../api/checkin";
import CheckinConfigTab from "../components/checkin/CheckinConfigTab";
import CheckinLogsTab, { DEFAULT_CHECKIN_FILTERS, type CheckinLogFilters } from "../components/checkin/CheckinLogsTab";
import { useAdminConfigSection } from "../hooks/useAdminConfigSection";
import { useAdminWorkspaceStore } from "../hooks/useAdminWorkspaceStore";
import { useAdminLayout } from "../layouts/AdminLayoutContext";

type Workspace = {
  activeTab: string;
  filters: CheckinLogFilters;
  baseline?: CheckinConfig;
  draft?: CheckinConfig;
  loading: boolean;
  saving: boolean;
  error?: string;
};

function hasDraft({ baseline, draft }: Workspace) {
  return baseline !== undefined && draft !== undefined && JSON.stringify(baseline) !== JSON.stringify(draft);
}

export default function CheckinManagementPage() {
  const { registerPageActions, refreshCurrentPage, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<Workspace>("checkin", {
    activeTab: "logs",
    filters: DEFAULT_CHECKIN_FILTERS,
    loading: false,
    saving: false,
  });
  const { activeTab, draft, loading, saving, error, filters } = snapshot;
  const [refreshVersion, setRefreshVersion] = useState(0);
  const [params] = useSearchParams();
  const { key } = useLocation();
  const section = params.get("section");
  const dirty = hasDraft(snapshot);
  const changeFilters = useCallback((filters: CheckinLogFilters) => { update({ filters }); }, [update]);

  useEffect(() => {
    if (section === "checkin-rules" || section === "checkin-rewards") update({ activeTab: "config" });
  }, [key, section, update]);

  useAdminConfigSection(activeTab === "config" && !!draft);

  const loadConfig = useCallback(async () => {
    const current = read();
    if (current.loading || current.saving || !update({ loading: true, error: undefined })) return;
    try {
      const config = await fetchAdminCheckinConfig();
      if (update({ baseline: config, draft: config })) setTabDirty("checkin", false);
    } catch (error) {
      update({ error: error instanceof Error ? error.message : "读取签到配置失败" });
    } finally {
      update({ loading: false });
    }
  }, [read, setTabDirty, update]);

  useEffect(() => {
    const state = read();
    if (activeTab === "config" && !state.draft && !state.error) void loadConfig();
  }, [activeTab, loadConfig, read]);

  useEffect(() => {
    registerPageActions({ refresh: () => {
      const current = read();
      if (current.saving) return;
      setRefreshVersion((version) => version + 1);
      if (current.activeTab === "config" || hasDraft(current)) return loadConfig();
    } });
    return () => registerPageActions(null);
  }, [loadConfig, read, registerPageActions]);

  function changeConfig(edit: (draft: CheckinConfig) => CheckinConfig) {
    const current = read();
    if (!current.draft || current.saving || current.loading) return;
    if (update({ draft: edit(current.draft), error: undefined })) setTabDirty("checkin", hasDraft(read()));
  }

  async function saveConfig() {
    const current = read();
    if (!current.draft || !hasDraft(current) || current.saving || current.loading) return;
    if (!update({ saving: true, error: undefined })) return;
    try {
      const saved = await saveAdminCheckinConfig(current.draft);
      if (update({ baseline: saved, draft: saved })) {
        setTabDirty("checkin", false);
        void message.success("签到配置已保存");
      }
    } catch (error) {
      update({ error: error instanceof Error ? error.message : "保存签到配置失败" });
    } finally {
      update({ saving: false });
    }
  }

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">签到管理</h1>
            {dirty && <Tag color="warning">有未保存修改</Tag>}
          </div>
          <p className="pisa-page-desc">查看签到和奖励发放记录，配置每日规则与七天连签奖励。</p>
        </div>
        <div className="pisa-page-actions">
          <Button
            icon={<ReloadOutlined />}
            loading={activeTab === "config" && loading}
            disabled={saving}
            onClick={activeTab === "config" ? refreshCurrentPage : () => setRefreshVersion((value) => value + 1)}
          >
            刷新
          </Button>
          {activeTab === "config" && (
            <Button type="primary" icon={<SaveOutlined />} loading={saving} disabled={!dirty || loading} onClick={() => void saveConfig()}>
              保存配置
            </Button>
          )}
        </div>
      </header>
      <Tabs
        activeKey={activeTab}
        onChange={(activeTab) => update({ activeTab })}
        items={[
          { key: "logs", label: "概览与记录", children: (
            <CheckinLogsTab filters={filters} onFiltersChange={changeFilters} refreshVersion={refreshVersion} />
          ) },
          { key: "config", label: "签到规则配置", children: (
            <div className="space-y-4">
              {error && <Alert
                type="error"
                message={error}
                showIcon
                action={!draft ? <Button size="small" onClick={() => void loadConfig()}>重试</Button> : undefined}
              />}
              {draft && activeTab === "config" ? (
                <ConfigProvider componentDisabled={loading || saving}>
                  <CheckinConfigTab config={draft} onChange={changeConfig} />
                </ConfigProvider>
              ) : !error && <section className="pisa-panel"><div className="pisa-panel-body"><Skeleton active /></div></section>}
            </div>
          ) },
        ]}
      />
    </div>
  );
}
