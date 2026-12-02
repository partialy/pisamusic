import { useCallback, useEffect, useState } from "react";
import { Alert, Button, Skeleton, Tag, message } from "antd";
import {
  ApiOutlined,
  FileSearchOutlined,
  ReloadOutlined,
} from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { requestMusicSources, saveMusicSources } from "../api/musicSources";
import MusicCacheConfigCard from "../components/musicCache/MusicCacheConfigCard";
import MusicCacheEntryCard from "../components/musicCache/MusicCacheEntryCard";
import MusicCacheOverviewCard from "../components/musicCache/MusicCacheOverviewCard";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type {
  MusicLinkCachePolicy,
  MusicSourcesResponse,
} from "../types/musicSources";

/**
 * 取链缓存管理：顶部缓存策略配置，中部命中率与取链统计图表，底部内存缓存明细。
 * 配置仍随音源配置接口提交，避免新增一套缓存策略存储。
 */
export default function MusicCacheManagementPage() {
  const { themeColor, registerPageActions, setTabDirty } = useAdminLayout();
  const navigate = useNavigate();
  const [baseline, setBaseline] = useState<MusicSourcesResponse>();
  const [policy, setPolicy] = useState<MusicLinkCachePolicy>();
  const [attempt, setAttempt] = useState(0);
  const [overviewToken, setOverviewToken] = useState(0);
  const [entryToken, setEntryToken] = useState(0);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string>();

  const refreshAll = useCallback(() => {
    setAttempt((value) => value + 1);
    setOverviewToken((value) => value + 1);
    setEntryToken((value) => value + 1);
  }, []);

  useEffect(() => {
    registerPageActions({ refresh: refreshAll });
    return () => registerPageActions(null);
  }, [refreshAll, registerPageActions]);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    requestMusicSources({ signal: controller.signal })
      .then((result) => {
        if (controller.signal.aborted) return;
        setBaseline(result);
        setPolicy(result.config.linkCache);
        setError(undefined);
      })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted) {
          setError(
            reason instanceof Error ? reason.message : "加载音源配置失败",
          );
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [attempt]);

  const patch = (next: MusicLinkCachePolicy) => {
    setPolicy(next);
  };

  const dirty =
    baseline != null &&
    JSON.stringify(policy ?? null) !==
      JSON.stringify(baseline.config.linkCache ?? null);

  useEffect(() => {
    setTabDirty("musicCache", dirty);
    return () => setTabDirty("musicCache", false);
  }, [dirty, setTabDirty]);

  async function save() {
    if (!baseline) return;
    setSaving(true);
    try {
      const result = await saveMusicSources(
        { ...baseline.config, linkCache: policy },
        baseline.revision,
      );
      setBaseline(result);
      setPolicy(result.config.linkCache);
      void message.success("缓存配置已保存");
    } catch (reason) {
      void message.error(
        reason instanceof Error ? reason.message : "保存缓存配置失败",
      );
    } finally {
      setSaving(false);
    }
  }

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
            配置取链缓存 TTL 与直链探测策略，统计命中率趋势并管理当前进程内存缓存条目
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
            onClick={refreshAll}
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
            <Button size="small" onClick={refreshAll}>
              重试
            </Button>
          }
        />
      ) : null}

      {baseline ? (
        <MusicCacheConfigCard
          policy={policy}
          saving={saving}
          dirty={dirty}
          onChange={patch}
          onSave={() => void save()}
        />
      ) : !error ? (
        <section className="pisa-panel">
          <div className="pisa-panel-body">
            <Skeleton active paragraph={{ rows: 4 }} />
          </div>
        </section>
      ) : null}

      <MusicCacheOverviewCard
        themeColor={themeColor}
        reloadToken={overviewToken}
      />
      <MusicCacheEntryCard
        reloadToken={entryToken}
        onMutated={() => setOverviewToken((value) => value + 1)}
      />
    </div>
  );
}
