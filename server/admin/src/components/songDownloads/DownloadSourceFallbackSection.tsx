import { Tag } from "antd";
import type { DownloadSource, DownloadSourcePolicy, DownloadSourceRule } from "../../api/downloadSourcePolicy";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";
import { FALLBACK_SOURCE_COLORS } from "../../constants/musicSourceMeta";
import SourceFallbackPolicyCard, {
  ALL_CANDIDATE_SOURCES,
  type FallbackCandidateSource,
  type SharedFallbackRule,
} from "../songPlayback/SourceFallbackPolicyCard";

export const DOWNLOAD_SOURCE_COLORS: Record<DownloadSource, string> = FALLBACK_SOURCE_COLORS;

const DEFAULT_DOWNLOAD_RULE: DownloadSourceRule = {
  enabled: false,
  mode: "prefer",
  sources: [...ALL_CANDIDATE_SOURCES, "kg"],
  allowQualityDowngrade: true,
  minMatchScore: 0.85,
  maxDurationDiffSec: 5,
  searchLimit: 10,
  matchCacheTtlSec: 604800,
  negativeCacheTtlSec: 600,
};

function toShared(rule: DownloadSourceRule): SharedFallbackRule {
  return {
    enabled: rule.enabled,
    mode: rule.mode,
    candidateSources: rule.sources.filter((s): s is FallbackCandidateSource => s !== "kg"),
    allowQualityDowngrade: rule.allowQualityDowngrade,
    minMatchScore: rule.minMatchScore,
    maxDurationDiffSec: rule.maxDurationDiffSec,
    searchLimit: rule.searchLimit,
    matchCacheTtlSec: rule.matchCacheTtlSec,
    negativeCacheTtlSec: rule.negativeCacheTtlSec,
  };
}

function fromShared(next: SharedFallbackRule): DownloadSourceRule {
  return {
    enabled: next.enabled,
    mode: next.mode,
    sources: [...next.candidateSources, "kg"],
    allowQualityDowngrade: next.allowQualityDowngrade ?? true,
    minMatchScore: next.minMatchScore,
    maxDurationDiffSec: next.maxDurationDiffSec,
    searchLimit: next.searchLimit,
    matchCacheTtlSec: next.matchCacheTtlSec,
    negativeCacheTtlSec: next.negativeCacheTtlSec,
  };
}

export default function DownloadSourceFallbackSection({
  editor,
}: {
  editor: DownloadPolicyEditor<DownloadSourcePolicy>;
}) {
  const { loading, draft, saving, error, dirty, change, save, reload } = editor;

  const commit = (nextRule: DownloadSourceRule, persist: boolean) => {
    if (!draft) return;
    const nextPolicy: DownloadSourcePolicy = {
      ...draft,
      rules: { kg: nextRule },
    };
    if (persist) void save(nextPolicy);
    else change(nextPolicy);
  };

  return (
    <SourceFallbackPolicyCard
      title="下载换源策略"
      revision={draft?.revision}
      rule={draft ? toShared(draft.rules.kg) : undefined}
      loading={loading}
      saving={saving}
      dirty={dirty}
      error={error}
      infoBanner={
        <span>
          仅作用于 <Tag color="blue" style={{ marginInlineEnd: 2 }}>KG</Tag> 普通在线歌曲下载。音质优先，同档按音源顺序尝试；不影响播放策略。
        </span>
      }
      enabledLabel="启用下载换源"
      enabledExtra="关闭时保留已配置排序与参数，仅使用原源下载。"
      originSourceExtra="仅对酷狗（KG）在线下载生效，同档候选末尾固定由原源兜底。"
      priorityLabel="音源优先级排序（同档）"
      showQualityDowngrade
      showOriginFallbackRow
      saveButtonText="保存下载换源"
      onChange={(next) => commit(fromShared(next), false)}
      onResetDefault={() =>
        commit({ ...DEFAULT_DOWNLOAD_RULE, sources: [...DEFAULT_DOWNLOAD_RULE.sources] }, false)
      }
      onSave={(next) => commit(fromShared(next), true)}
      onReload={() => void reload()}
    />
  );
}
