import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Skeleton, Tag } from "antd";
import {
  ApiOutlined,
  FileSearchOutlined,
  ReloadOutlined,
} from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { useAdminConfigSection } from "../hooks/useAdminConfigSection";
import { useMusicSourcesDraft } from "../hooks/useMusicSourcesDraft";
import MusicCacheConfigCard from "../components/musicCache/MusicCacheConfigCard";
import MusicCacheEntryCard from "../components/musicCache/MusicCacheEntryCard";
import MusicCacheRuntimeCard from "../components/musicCache/MusicCacheRuntimeCard";
import MusicCacheOverviewCard from "../components/musicCache/MusicCacheOverviewCard";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
/**
 * 取链缓存管理：顶部缓存策略配置，中部命中率与取链统计图表，底部内存缓存明细。
 * 配置仍随音源配置接口提交，避免新增一套缓存策略存储。
 */
export default function MusicCacheManagementPage() {
  const { themeColor, registerPageActions, refreshCurrentPage } = useAdminLayout();
  const navigate = useNavigate();
  const { baseline, draft, dirty, loading, saving, error, setDraft, reload, save } =
    useMusicSourcesDraft("musicCache");
  const [overviewToken, setOverviewToken] = useState(0);
  const [entryToken, setEntryToken] = useState(0);
  const [nodeRole, setNodeRole] = useState<"standalone" | "master" | "worker" | undefined>();
  useAdminConfigSection(Boolean(baseline));

  const refreshAll = useCallback(() => {
    void reload();
    setOverviewToken((value) => value + 1);
    setEntryToken((value) => value + 1);
  }, [reload]);

  useEffect(() => {
    registerPageActions({ refresh: refreshAll });
    return () => registerPageActions(null);
  }, [refreshAll, registerPageActions]);

  return (
    <div className="pisa-page">
      <header className="pisa-page-header">
        <div>
          <div className="pisa-page-title-row">
            <h1 className="pisa-page-title">缓存管理</h1>
            <Tag style={{ marginInlineEnd: 0 }}>资源与文件</Tag>
            {dirty ? (
              <Tag color="warning" style={{ marginInlineEnd: 0 }}>
                有未保存修改
              </Tag>
            ) : null}
          </div>
          <p className="pisa-page-desc">
            配置取链缓存容量、TTL 与探测策略，查看分层运行状态及命中率趋势
          </p>
        </div>

        <div className="pisa-page-actions">
          <Button
            icon={<ApiOutlined />}
            onClick={() => navigate("/music-sources")}
          >
            音源配置
          </Button>
          <Button
            icon={<FileSearchOutlined />}
            onClick={() => navigate("/music-link-logs")}
          >
            取链日志
          </Button>
          <Button
            icon={<ReloadOutlined />}
            loading={loading}
            disabled={saving}
            onClick={refreshCurrentPage}
          >
            刷新全部
          </Button>
        </div>
      </header>

      {error ? (
        <Alert
          showIcon
          type="error"
          message={error}
          action={
            <Button size="small" onClick={refreshCurrentPage}>
              重试
            </Button>
          }
        />
      ) : null}

      {baseline ? (
        <div id="admin-config-cache-policy">
          <MusicCacheConfigCard
            policy={draft?.linkCache}
            nodeRole={nodeRole}
            saving={saving}
            dirty={dirty && !loading}
            onChange={(linkCache) => setDraft((current) => current && { ...current, linkCache })}
            onSave={() => void save().then(() => setEntryToken(value => value + 1))}
          />
        </div>
      ) : !error ? (
        <section className="pisa-panel">
          <div className="pisa-panel-body">
            <Skeleton active paragraph={{ rows: 4 }} />
          </div>
        </section>
      ) : null}

      <MusicCacheRuntimeCard
        reloadToken={entryToken}
        onMutated={() => setEntryToken(value => value + 1)}
        onRuntimeLoaded={(runtime) => setNodeRole(runtime.memory.role)}
      />
      <MusicCacheOverviewCard
        themeColor={themeColor}
        reloadToken={overviewToken}
      />
      <MusicCacheEntryCard
        reloadToken={entryToken}
        onMutated={() => { setOverviewToken(value => value + 1); setEntryToken(value => value + 1); }}
      />
    </div>
  );
}
