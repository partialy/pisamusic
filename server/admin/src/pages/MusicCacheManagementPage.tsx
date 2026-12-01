import { useEffect, useState } from "react";
import { Alert, Button, Card, Space, Spin } from "antd";
import { ReloadOutlined } from "@ant-design/icons";
import { useNavigate } from "react-router-dom";
import { requestMusicSources, saveMusicSources } from "../api/musicSources";
import MusicCacheConfigCard from "../components/musicCache/MusicCacheConfigCard";
import MusicCacheEntryCard from "../components/musicCache/MusicCacheEntryCard";
import MusicCacheOverviewCard from "../components/musicCache/MusicCacheOverviewCard";
import { adminCardClasses } from "../constants/theme";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { MusicLinkCachePolicy, MusicSourcesResponse } from "../types/musicSources";

/**
 * 取链缓存管理：顶部缓存策略配置，中部命中率与取链统计图表，底部内存缓存明细。
 * 配置仍随音源配置接口提交，避免新增一套缓存策略存储。
 */
export default function MusicCacheManagementPage() {
  const { themeColor } = useAdminLayout();
  const navigate = useNavigate();
  const [baseline, setBaseline] = useState<MusicSourcesResponse>();
  const [policy, setPolicy] = useState<MusicLinkCachePolicy>();
  const [attempt, setAttempt] = useState(0);
  const [overviewToken, setOverviewToken] = useState(0);
  const [entryToken, setEntryToken] = useState(0);
  const [saving, setSaving] = useState(false);
  const [feedback, setFeedback] = useState<{ type: "success" | "error"; text: string }>();

  useEffect(() => {
    const controller = new AbortController();
    requestMusicSources({ signal: controller.signal })
      .then(result => {
        if (controller.signal.aborted) return;
        setBaseline(result);
        setPolicy(result.config.linkCache);
      })
      .catch((reason: unknown) => {
        if (!controller.signal.aborted) {
          setFeedback({ type: "error", text: reason instanceof Error ? reason.message : "加载音源配置失败" });
        }
      });
    return () => controller.abort();
  }, [attempt]);

  const patch = (next: MusicLinkCachePolicy) => {
    setPolicy(next);
    setFeedback(undefined);
  };

  const dirty = baseline != null && JSON.stringify(policy ?? null) !== JSON.stringify(baseline.config.linkCache ?? null);

  async function save() {
    if (!baseline) return;
    setSaving(true);
    setFeedback(undefined);
    try {
      const result = await saveMusicSources({ ...baseline.config, linkCache: policy }, baseline.revision);
      setBaseline(result);
      setPolicy(result.config.linkCache);
      setFeedback({ type: "success", text: "缓存配置已保存" });
    } catch (reason) {
      setFeedback({ type: "error", text: reason instanceof Error ? reason.message : "保存缓存配置失败" });
    } finally {
      setSaving(false);
    }
  }

  return <Space direction="vertical" size="middle" className="w-full">
    <Card className={adminCardClasses} size="small">
      <Space wrap className="w-full justify-between">
        <Space direction="vertical" size={0}>
          <span className="text-base font-semibold">取链缓存</span>
          <span className="text-xs text-slate-500 dark:text-slate-400">
            统计命中率与取链次数，并查看当前进程内存中的全部缓存条目。
          </span>
        </Space>
        <Space>
          <Button onClick={() => navigate("/music-sources")}>前往音源配置</Button>
          <Button onClick={() => navigate("/music-link-logs")}>取链日志</Button>
          <Button icon={<ReloadOutlined />} onClick={() => {
            setAttempt(value => value + 1);
            setOverviewToken(value => value + 1);
            setEntryToken(value => value + 1);
          }}>刷新全部</Button>
        </Space>
      </Space>
    </Card>
    {feedback && <Alert showIcon type={feedback.type} message={feedback.text} closable
      onClose={() => setFeedback(undefined)} />}
    {baseline
      ? <MusicCacheConfigCard policy={policy} saving={saving} dirty={dirty} onChange={patch} onSave={() => void save()} />
      : feedback?.type === "error" ? null : <Card className={adminCardClasses}><Spin /></Card>}
    <MusicCacheOverviewCard themeColor={themeColor} reloadToken={overviewToken} />
    <MusicCacheEntryCard reloadToken={entryToken} onMutated={() => setOverviewToken(value => value + 1)} />
  </Space>;
}
