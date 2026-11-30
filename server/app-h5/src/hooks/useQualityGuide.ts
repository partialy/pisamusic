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
        const response = await fetch("/api/config/h5-music-sources", {
          headers: { Accept: "application/json" },
          credentials: "omit",
          cache: "no-store",
          signal: controller.signal,
        });
        if (!response.ok) throw new Error("音源配置加载失败");
        const body = await response.json() as { success: boolean; data?: MusicSources; msg?: string };
        const config = body.data;
        if (!body.success || !config?.sources || !config.qualities) {
          throw new Error(body.msg || "音源配置加载失败");
        }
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
