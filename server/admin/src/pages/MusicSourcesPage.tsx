import { useEffect, useState } from "react";
import { Alert, Button, Card, ConfigProvider, Input, InputNumber, Space, Spin, Switch, Table, Typography } from "antd";
import { SaveOutlined } from "@ant-design/icons";
import { requestMusicSources, saveMusicSources } from "../api/musicSources";
import EndpointDomainReplaceForm from "../components/tabs/EndpointDomainReplaceForm";
import MusicQualityCatalogTable from "../components/musicSources/MusicQualityCatalogTable";
import MusicLinkCacheStatsDialog from "../components/musicSources/MusicLinkCacheStatsDialog";
import {
  musicCapabilityLabels, musicEndpointKeys, musicSourceIds, musicSourceNames, type MusicCapability, type MusicSourceConfig,
  type MusicSourceId, type MusicSourcesConfig, type MusicSourcesResponse,
} from "../types/musicSources";

const capabilityKeys = Object.keys(musicCapabilityLabels) as MusicCapability[];
const legacyKeys: Partial<Record<MusicSourceId, readonly (typeof musicEndpointKeys[number])[]>> = {
  kg: ["kgBaseUrl", "kgSongUrl", "kgProxyUrl"],
  wy: ["wyBaseUrl", "wySongUrl", "wySongUrlV1", "wyProxyUrl"],
  kw: ["kwBaseUrl", "kwProxyUrl"],
};

function addresses(config: MusicSourcesConfig): Record<string, string> {
  return Object.fromEntries(Object.entries({
    ...config.legacyEndpoints, msBaseUrl: config.serviceBaseUrl,
    ...Object.fromEntries(musicSourceIds.flatMap(id => {
      const url = config.sources[id]?.serviceBaseUrl;
      return url ? [[id, url]] : [];
    })),
  }).filter(([, url]) => url?.trim()));
}

export default function MusicSourcesPage() {
  const [baseline, setBaseline] = useState<MusicSourcesResponse>();
  const [draft, setDraft] = useState<MusicSourcesConfig>();
  const [attempt, setAttempt] = useState(0);
  const [saving, setSaving] = useState(false);
  const [feedback, setFeedback] = useState<{ type: "success" | "error"; text: string }>();

  useEffect(() => {
    const controller = new AbortController();
    requestMusicSources({ signal: controller.signal }).then(result => {
      if (controller.signal.aborted) return;
      setBaseline(result);
      setDraft(result.config);
      setFeedback(undefined);
    }).catch((error: Error) => {
      if (!controller.signal.aborted) setFeedback({ type: "error", text: error.message });
    });
    return () => controller.abort();
  }, [attempt]);

  if (!draft || !baseline) {
    return feedback ? <Alert showIcon type="error" message={feedback.text}
      action={<Button onClick={() => setAttempt(value => value + 1)}>重试</Button>} /> : <Spin />;
  }

  const availableSources = musicSourceIds.filter(id => draft.sources[id] && baseline.supported[id]);
  const changed = JSON.stringify(draft) !== JSON.stringify(baseline.config);
  const linkCache = draft.linkCache;
  function updateSourceCache(id: MusicSourceId | "cloud", minutes: number | null) {
    if (!draft || !linkCache) return;
    const sourceMinutes = { ...linkCache.sourceMinutes };
    if (minutes === null) delete sourceMinutes[id];
    else sourceMinutes[id] = minutes;
    setDraft({ ...draft, linkCache: { ...linkCache, sourceMinutes } });
  }
  const updateSource = (id: MusicSourceId, patch: Partial<MusicSourceConfig>) => {
    setDraft({ ...draft, sources: { ...draft.sources, [id]: { ...draft.sources[id], ...patch } } });
  };
  const updateLegacy = (key: string, value: string) =>
    setDraft({ ...draft, legacyEndpoints: { ...draft.legacyEndpoints, [key]: value } });
  const before = addresses(baseline.config);
  const after = addresses(draft);
  const changedAddressKeys = Array.from(new Set([...Object.keys(before), ...Object.keys(after)]))
    .filter(key => before[key] !== after[key]);

  async function save(config: MusicSourcesConfig, revision: string) {
    setSaving(true);
    setFeedback(undefined);
    try {
      const result = await saveMusicSources(config, revision);
      setDraft(result.config);
      setBaseline(result);
      setFeedback({ type: "success", text: "音源配置已保存" });
    } catch (error) {
      setFeedback({ type: "error", text: error instanceof Error ? error.message : "保存失败" });
    } finally {
      setSaving(false);
    }
  }

  return <ConfigProvider componentDisabled={saving}>
    <Space direction="vertical" size="middle" className="w-full">
      <Card title="音源配置" extra={<Space>
        <Button onClick={() => setAttempt(value => value + 1)}>重新加载</Button>
        <Button type="primary" icon={<SaveOutlined />} disabled={!changed} loading={saving}
          onClick={() => void save(draft, baseline.revision)}>保存音源配置</Button>
      </Space>}>
        {feedback && <Alert showIcon type={feedback.type} message={feedback.text} className="mb-4" />}
        <Space direction="vertical" className="w-full" size="middle">
          <label className="block">公共 music-service 地址
            <Input value={draft.serviceBaseUrl} placeholder="https://gateway.partialy.cn/music-service/"
              onChange={event => setDraft({ ...draft, serviceBaseUrl: event.target.value })} />
          </label>
          <label className="block">旧版共用代理地址
            <Input value={draft.legacyEndpoints.proxyBaseUrl ?? ""} onChange={event => updateLegacy("proxyBaseUrl", event.target.value)} />
          </label>
          {linkCache && <section aria-label="取链缓存">
            <div className="mb-2">
              <Space wrap>
                <Typography.Text strong>取链缓存</Typography.Text>
                <MusicLinkCacheStatsDialog />
              </Space>
            </div>
            <Space wrap size="middle">
              <label>默认缓存（分钟）{" "}
                <InputNumber min={1} max={1440} precision={0} value={linkCache.defaultMinutes}
                  onChange={value => value !== null && setDraft({ ...draft, linkCache: { ...linkCache, defaultMinutes: value } })} />
              </label>
              <label>酷狗持久化刷新（天）{" "}
                <InputNumber min={1} max={90} precision={0} value={linkCache.kgRefreshDays}
                  onChange={value => value !== null && setDraft({ ...draft, linkCache: { ...linkCache, kgRefreshDays: value } })} />
              </label>
              <label>网盘取链缓存（分钟）{" "}
                <InputNumber min={1} max={1440} precision={0} value={linkCache.sourceMinutes.cloud ?? null}
                  placeholder={String(linkCache.defaultMinutes)} onChange={value => updateSourceCache("cloud", value)} />
              </label>
            </Space>
          </section>}
        </Space>
      </Card>
      <Card title="能力矩阵">
        <Table<MusicSourceId> size="small" rowKey={id => id} pagination={false} dataSource={availableSources}
          scroll={{ x: 960 }}
          expandable={{ expandedRowRender: id => <Space direction="vertical" className="w-full">
            {linkCache && id !== "kg" && <label>取链缓存（分钟）{" "}
              <InputNumber min={1} max={1440} precision={0} value={linkCache.sourceMinutes[id] ?? null}
                placeholder={String(linkCache.defaultMinutes)}
                onChange={value => updateSourceCache(id, value)} />
              <Typography.Text type="secondary"> 留空继承默认值</Typography.Text>
            </label>}
            {legacyKeys[id]?.map(key => <label key={key} className="block">{key}
              <Input value={draft.legacyEndpoints[key] ?? ""} onChange={event => updateLegacy(key, event.target.value)} />
            </label>)}
            {id !== "kg" && id !== "wy" && <label className="block">music-service 地址覆盖
              <Input allowClear value={draft.sources[id].serviceBaseUrl ?? ""} placeholder={draft.serviceBaseUrl || "继承公共地址"}
                onChange={event => updateSource(id, { serviceBaseUrl: event.target.value || undefined })} />
            </label>}
            <label className="block">试运行标签文案
              <Input allowClear maxLength={16} placeholder="试运行"
                value={draft.sources[id].trialLabel ?? ""}
                onChange={event => updateSource(id, { trialLabel: event.target.value })} />
            </label>
            {id === "kw" && <Space wrap>
              <label>旧搜索 W <Switch checked={draft.kuwo.legacySearch}
                onChange={legacySearch => setDraft({ ...draft, kuwo: { ...draft.kuwo, legacySearch } })} /></label>
              <label>新搜索 WN <Switch checked={draft.kuwo.musicServiceSearch}
                onChange={musicServiceSearch => setDraft({ ...draft, kuwo: { ...draft.kuwo, musicServiceSearch } })} /></label>
              <Typography.Text type="secondary">W 和 WN 的播放与下载均通过 WN 取链</Typography.Text>
            </Space>}
          </Space> }}
          columns={[
            { title: "音源", render: (_, id) => musicSourceNames[id] },
            { title: "启用", render: (_, id) => <Switch size="small" aria-label={`启用${musicSourceNames[id]}`}
              checked={draft.sources[id].enabled} disabled={baseline.supported[id].length === 0}
              onChange={enabled => updateSource(id, { enabled })} /> },
            { title: "试运行", render: (_, id) => <Switch size="small" aria-label={`${musicSourceNames[id]}试运行`}
              checked={draft.sources[id].trial} onChange={trial => updateSource(id, { trial })} /> },
            ...capabilityKeys.map(capability => ({
              title: musicCapabilityLabels[capability],
              render: (_: unknown, id: MusicSourceId) => {
                if (!baseline.supported[id].includes(capability)) return <Typography.Text type="secondary">未接入</Typography.Text>;
                const disabled = draft.sources[id].disabledCapabilities;
                return <Switch size="small" aria-label={`${musicSourceNames[id]}${musicCapabilityLabels[capability]}`}
                  checked={!disabled.includes(capability)} disabled={saving || !draft.sources[id].enabled}
                  onChange={enabled => updateSource(id, { disabledCapabilities: enabled
                    ? disabled.filter(key => key !== capability) : [...disabled, capability] })} />;
              },
            })),
            { title: "服务地址", ellipsis: true, render: (_, id) => id === "kg" || id === "wy"
              ? draft.legacyEndpoints[id === "kg" ? "kgBaseUrl" : "wyBaseUrl"] || "—"
              : draft.sources[id].serviceBaseUrl || draft.serviceBaseUrl || "—" },
          ]} />
      </Card>
      {baseline.qualityDefaults && <MusicQualityCatalogTable
        defaults={baseline.qualityDefaults}
        overrides={draft.qualityOverrides}
        onChange={qualityOverrides => setDraft(current => current && {
          ...current,
          qualityOverrides: Object.keys(qualityOverrides).length || baseline.config.qualityOverrides ? qualityOverrides : undefined,
        })}
      />}
      <EndpointDomainReplaceForm endpoints={after} themeColor="" saveLabel="保存音源配置" onReplace={replaced => {
        setDraft({
          ...draft, serviceBaseUrl: replaced.msBaseUrl ?? draft.serviceBaseUrl,
          legacyEndpoints: { ...draft.legacyEndpoints, ...Object.fromEntries(musicEndpointKeys.flatMap(key =>
            replaced[key] ? [[key, replaced[key]]] : [])) },
          sources: { ...draft.sources, ...Object.fromEntries(availableSources.flatMap(id =>
            replaced[id] ? [[id, { ...draft.sources[id], serviceBaseUrl: replaced[id] }]] : [])) },
        });
      }} />
      {changedAddressKeys.length > 0 && <Card size="small" title="地址修改预览">
        {changedAddressKeys.map(key => <div key={key} className="break-all">
          {key} <Typography.Text type="secondary" delete>{before[key] || "空"}</Typography.Text> → {after[key] || "空"}
        </div>)}
      </Card>}
    </Space>
  </ConfigProvider>;
}
