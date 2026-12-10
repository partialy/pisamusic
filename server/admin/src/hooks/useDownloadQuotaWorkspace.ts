import { useCallback, useEffect } from "react";
import { message } from "antd";
import {
  fetchGuestPlaybackPolicy,
  fetchPlaybackQualityPolicy,
  fetchSourceFallbackPolicy,
  saveGuestPlaybackPolicy,
  savePlaybackQualityPolicy,
  saveSourceFallbackPolicy,
  type GuestPlaybackPolicy,
  type PlaybackQualityPolicy,
  type PlaybackSourceFallbackPolicy,
} from "../api/songPlayback";
import { fetchTierPolicies, saveTierPolicies } from "../api/songDownloads";
import { fetchDownloadSourcePolicy, saveDownloadSourcePolicy, fetchDownloadQualityMapping, saveDownloadQualityMapping, type DownloadSourcePolicy, type DownloadQualityMappingConfig } from "../api/downloadSourcePolicy";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { AdminTierPoliciesPayload } from "../types/songDownloads";
import { useAdminWorkspaceStore } from "./useAdminWorkspaceStore";

type Sections = {
  guest: GuestPlaybackPolicy;
  quality: PlaybackQualityPolicy;
  sourceFallback: PlaybackSourceFallbackPolicy;
  downloadFallback: DownloadSourcePolicy;
  downloadMapping: DownloadQualityMappingConfig;
  tiers: AdminTierPoliciesPayload;
};
type SectionKey = keyof Sections;
type SectionState<T> = { baseline?: T; draft?: T; loading?: boolean; saving?: boolean; error?: string };
type WorkspaceState = { [K in SectionKey]: SectionState<Sections[K]> };
export type DownloadPolicyEditor<T> = SectionState<T> & {
  dirty: boolean;
  change: (draft: T) => void;
  save: (draft: T) => Promise<void>;
  reload: () => Promise<void>;
};

const endpoints: { [K in SectionKey]: { name: string; load: () => Promise<Sections[K]>; save: (draft: Sections[K]) => Promise<Sections[K]> } } = {
  guest: { name: "游客播放策略", load: fetchGuestPlaybackPolicy, save: saveGuestPlaybackPolicy },
  quality: { name: "播放音质策略", load: fetchPlaybackQualityPolicy, save: savePlaybackQualityPolicy },
  sourceFallback: { name: "自动换源策略", load: fetchSourceFallbackPolicy, save: saveSourceFallbackPolicy },
  downloadFallback: { name: "下载换源策略", load: fetchDownloadSourcePolicy, save: saveDownloadSourcePolicy },
  downloadMapping: { name: "下载音质映射", load: fetchDownloadQualityMapping, save: saveDownloadQualityMapping },
  tiers: { name: "下载配额策略", load: fetchTierPolicies, save: saveTierPolicies },
};
const sectionKeys = Object.keys(endpoints) as SectionKey[];

function isDirty<T>({ baseline, draft }: SectionState<T>) {
  return baseline !== undefined && draft !== undefined && JSON.stringify(draft) !== JSON.stringify(baseline);
}

export function useDownloadQuotaWorkspace() {
  const { setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore<WorkspaceState>("downloadQuota", {
    guest: {},
    quality: {},
    sourceFallback: {},
    downloadFallback: {},
    downloadMapping: {},
    tiers: {},
  });

  const publish = useCallback(<K extends SectionKey,>(key: K, patch: SectionState<Sections[K]>) => {
    const current = read();
    const next = { ...current, [key]: { ...current[key], ...patch } };
    if (!update(next)) return false;
    setTabDirty(
      "downloadQuota",
      isDirty(next.guest) || isDirty(next.quality) || isDirty(next.sourceFallback) || isDirty(next.downloadFallback) || isDirty(next.downloadMapping) || isDirty(next.tiers),
    );
    return true;
  }, [read, setTabDirty, update]);

  const reload = useCallback(async <K extends SectionKey,>(key: K) => {
    const current = read()[key];
    if (current.loading || current.saving) return;
    publish(key, { loading: true, error: undefined });
    try {
      const baseline = await endpoints[key].load();
      publish(key, { baseline, draft: baseline });
    } catch (reason) {
      publish(key, { error: reason instanceof Error ? reason.message : `读取${endpoints[key].name}失败` });
    } finally {
      publish(key, { loading: false });
    }
  }, [publish, read]);

  useEffect(() => {
    const { guest, quality, sourceFallback, downloadFallback, downloadMapping, tiers } = read();
    if (!isDirty(guest)) void reload("guest");
    if (!isDirty(quality)) void reload("quality");
    if (!isDirty(sourceFallback)) void reload("sourceFallback");
    if (!isDirty(downloadFallback)) void reload("downloadFallback");
    if (!isDirty(downloadMapping)) void reload("downloadMapping");
    if (!isDirty(tiers)) void reload("tiers");
  }, [read, reload]);

  const refreshAll = useCallback(async () => {
    if (sectionKeys.some((key) => read()[key].saving)) return;
    await Promise.all(sectionKeys.map((key) => reload(key)));
  }, [read, reload]);

  function editor<K extends SectionKey>(key: K): DownloadPolicyEditor<Sections[K]> {
    return {
      ...snapshot[key],
      dirty: isDirty(snapshot[key]),
      change(draft) {
        const current = read()[key];
        if (!current.baseline || current.loading || current.saving) return;
        publish(key, { draft });
      },
      async save(draft) {
        const current = read()[key];
        if (!current.baseline || current.loading || current.saving || !isDirty(current)) return;
        publish(key, { draft, saving: true, error: undefined });
        try {
          const baseline = await endpoints[key].save(draft);
          if (publish(key, { baseline, draft: baseline })) void message.success(`${endpoints[key].name}已保存`);
        } catch (reason) {
          publish(key, { error: reason instanceof Error ? reason.message : `保存${endpoints[key].name}失败` });
        } finally {
          publish(key, { saving: false });
        }
      },
      reload: () => reload(key),
    };
  }

  return {
    guest: editor("guest"),
    quality: editor("quality"),
    sourceFallback: editor("sourceFallback"),
    downloadFallback: editor("downloadFallback"),
    downloadMapping: editor("downloadMapping"),
    tiers: editor("tiers"),
    refreshAll,
  };
}
