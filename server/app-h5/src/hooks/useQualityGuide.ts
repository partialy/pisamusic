import { requestHostPublicApi } from "../utils/hostBridge";
import { useEffect, useState } from "react";

export type SourceId = string;
export type QualityTabKey = string;
export type QualityItem = { id: string; label: string };
export type SourceMeta = {
  id: SourceId;
  tag: string;
  name: string;
  badgeClass: string;
  qualities: QualityItem[];
};

const SOURCE_META: Record<string, [string, string]> = {
  kg: ["KG", "很酷的狗"],
  wy: ["WY", "网抑"],
  kw: ["KW", "酷我"],
  qq: ["Q", "企鹅"],
  migu: ["M", "migu"],
  soda: ["S", "可乐"],
  qianqian: ["千", "千千"],
  fivesing: ["5", "5S"],
  bilibili: ["B", "小电视"],
  apple: ["A", "水果"],
  spotify: ["P", "Spo"],
  jamendo: ["JM", "Jamendo"],
  joox: ["JX", "JOOX"],
};

type MusicSources = {
  sources: Record<string, { enabled: boolean }>;
  qualities: Record<string, Array<{ key: string; label: string }>>;
};

let cachedMusicSourcesConfig: MusicSources | null = null;
let inflightMusicSourcesPromise: Promise<MusicSources> | null = null;

async function readMusicSourcesConfig(forceRefresh: boolean, signal?: AbortSignal): Promise<MusicSources> {
  if (!forceRefresh && cachedMusicSourcesConfig) {
    return cachedMusicSourcesConfig;
  }
  if (!forceRefresh && inflightMusicSourcesPromise) {
    return inflightMusicSourcesPromise;
  }
  const task = requestHostPublicApi<MusicSources>("/api/config/h5-music-sources", signal).then((config) => {
    if (config?.sources && config?.qualities) {
      cachedMusicSourcesConfig = config;
    }
    return config;
  });
  inflightMusicSourcesPromise = task;
  try {
    return await task;
  } finally {
    if (inflightMusicSourcesPromise === task) {
      inflightMusicSourcesPromise = null;
    }
  }
}

export function useQualityGuide() {
  const [sourceTab, setSourceTab] = useState<QualityTabKey>("all");
  const [sources, setSources] = useState<SourceMeta[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    setLoading(true);
    setError("");
    void (async () => {
      try {
        const config = await readMusicSourcesConfig(reloadKey > 0, controller.signal);
        if (!config?.sources || !config.qualities) throw new Error("音源配置加载失败");
        const next = Object.entries(config.sources)
          .filter(([, source]) => source.enabled === true)
          .map(([id]): SourceMeta => {
            const [tag, name] = SOURCE_META[id] ?? [id.toUpperCase(), id];
            const labels = new Set<string>();
            const qualities = (config.qualities[id] ?? []).flatMap((tier) => {
              const label = tier.label.replace(/\([^)]*\)|（[^）]*）/g, "").trim();
              if (!label || labels.has(label)) return [];
              labels.add(label);
              return [{ id: tier.key, label }];
            });
            return { id, tag, name, badgeClass: `h5-source-badge--${id}`, qualities };
          });
        if (controller.signal.aborted) return;
        setSources(next);
        setSourceTab((current) => next.some((item) => item.id === current) ? current : "all");
      } catch (err) {
        if (!controller.signal.aborted) {
          setSources([]);
          setSourceTab("all");
          setError(err instanceof Error ? err.message : "音源配置加载失败");
        }
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    })();
    return () => controller.abort();
  }, [reloadKey]);

  const tabs = [
    { id: "all", label: "全部", fullName: undefined },
    ...sources.map((item) => ({ id: item.id, label: item.tag, fullName: item.name })),
  ];
  const currentSource = sources.find((item) => item.id === sourceTab) ?? null;

  return {
    sourceTab, setSourceTab, sources, tabs, currentSource, loading, error,
    reload: () => setReloadKey((key) => key + 1),
  };
}
