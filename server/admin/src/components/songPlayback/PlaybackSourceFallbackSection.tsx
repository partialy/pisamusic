import { useNavigate } from "react-router-dom";
import { Button } from "antd";
import { FileSearchOutlined } from "@ant-design/icons";
import type {
  PlaybackSourceFallbackPolicy,
  PlaybackSourceFallbackRule,
} from "../../api/songPlayback";
import type { DownloadPolicyEditor } from "../../hooks/useDownloadQuotaWorkspace";
import SourceFallbackPolicyCard, { ALL_CANDIDATE_SOURCES, type SharedFallbackRule } from "./SourceFallbackPolicyCard";

const DEFAULT_PLAYBACK_RULE: PlaybackSourceFallbackRule = {
  enabled: false,
  mode: "prefer",
  sources: [...ALL_CANDIDATE_SOURCES],
  minMatchScore: 0.85,
  maxDurationDiffSec: 5,
  searchLimit: 10,
  matchCacheTtlSec: 604800,
  negativeCacheTtlSec: 600,
};

function toShared(rule: PlaybackSourceFallbackRule): SharedFallbackRule {
  return {
    enabled: rule.enabled,
    mode: rule.mode,
    candidateSources: rule.sources,
    minMatchScore: rule.minMatchScore,
    maxDurationDiffSec: rule.maxDurationDiffSec,
    searchLimit: rule.searchLimit,
    matchCacheTtlSec: rule.matchCacheTtlSec,
    negativeCacheTtlSec: rule.negativeCacheTtlSec,
  };
}

function fromShared(next: SharedFallbackRule): PlaybackSourceFallbackRule {
  return {
    enabled: next.enabled,
    mode: next.mode,
    sources: next.candidateSources,
    minMatchScore: next.minMatchScore,
    maxDurationDiffSec: next.maxDurationDiffSec,
    searchLimit: next.searchLimit,
    matchCacheTtlSec: next.matchCacheTtlSec,
    negativeCacheTtlSec: next.negativeCacheTtlSec,
  };
}

export default function PlaybackSourceFallbackSection({
  editor,
}: {
  editor: DownloadPolicyEditor<PlaybackSourceFallbackPolicy>;
}) {
  const navigate = useNavigate();
  const { loading, draft, saving, error, dirty, change, save, reload } = editor;

  const commit = (nextRule: PlaybackSourceFallbackRule, persist: boolean) => {
    if (!draft) return;
    const nextPolicy: PlaybackSourceFallbackPolicy = {
      ...draft,
      rules: { ...draft.rules, kg: nextRule },
    };
    if (persist) void save(nextPolicy);
    else change(nextPolicy);
  };

  return (
    <SourceFallbackPolicyCard
      title="播放换源策略"
      revision={draft?.revision}
      rule={draft ? toShared(draft.rules.kg) : undefined}
      loading={loading}
      saving={saving}
      dirty={dirty}
      error={error}
      infoBanner="随客户端下一次启动配置刷新生效，不会强制打断当前正在播放的歌曲。"
      enabledLabel="启用播放换源"
      enabledExtra="关闭时保留已配置排序与参数，客户端仅使用原源播放。"
      originSourceExtra="第一期仅对酷狗（KG）在线播放生效；一起听房间内禁用换源。"
      priorityLabel="候选音源优先级排序"
      saveButtonText="保存播放换源"
      extraHeaderActions={
        <Button icon={<FileSearchOutlined />} onClick={() => navigate("/client-logs/diagnostics?tab=playback")}>
          查看播放错误
        </Button>
      }
      onChange={(next) => commit(fromShared(next), false)}
      onResetDefault={() =>
        commit({ ...DEFAULT_PLAYBACK_RULE, sources: [...DEFAULT_PLAYBACK_RULE.sources] }, false)
      }
      onSave={(next) => commit(fromShared(next), true)}
      onReload={() => void reload()}
    />
  );
}
