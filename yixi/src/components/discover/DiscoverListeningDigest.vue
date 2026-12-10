<template>
  <div class="listening-card">
    <div class="listening-header">
      <div class="listening-title-group">
        <span class="listening-kicker">听歌足迹 · 双端实时汇总</span>
        <div class="listening-main-row">
          <span class="listening-value">{{ mainDuration.value }}</span>
          <span class="listening-unit">{{ mainDuration.unit }}</span>
        </div>
        <span class="listening-hint">{{ hintText }}</span>
      </div>

      <n-button v-if="!isLoggedIn" size="small" type="primary" @click="openAccountLogin()">
        去登录
      </n-button>
      <n-button v-else size="small" secondary @click="router.push('/discover/listening')">
        详情 ›
      </n-button>
    </div>

    <div v-if="isLoggedIn" class="listening-metrics">
      <div class="metric-item">
        <div class="metric-value">{{ summary ? 'Lv.' + summary.level.level : '—' }}</div>
        <div class="metric-label">听歌等级</div>
      </div>
      <div class="metric-item">
        <div class="metric-value">{{ topSongTitle }}</div>
        <div class="metric-label">最常循环</div>
      </div>
      <div class="metric-item">
        <div class="metric-value">{{ topArtist }}</div>
        <div class="metric-label">偏爱歌手</div>
      </div>
    </div>

    <template v-if="isLoggedIn && sourceSegments.length > 0">
      <div class="source-bar">
        <div
          v-for="(seg, index) in sourceSegments"
          :key="seg.source"
          class="source-segment"
          :style="{ flexGrow: seg.duration, background: 'var(--text-accent)', opacity: Math.max(0.3, 1 - index * 0.16) }" />
      </div>
      <div class="source-legend">
        累计音源分布：{{ sourceSegments.map((s) => `${s.label} ${s.percent}%`).join(" · ") }}
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { useRouter } from "vue-router";
import { NButton } from "naive-ui";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { listeningSourceLabel, type ListeningSummary, type ListeningTrackStat, type ListeningInsights } from "@/types/listening";

const props = defineProps<{
  isLoggedIn: boolean;
  summary: ListeningSummary | null;
  tracks: ListeningTrackStat[];
  insights: ListeningInsights | null;
  trackCount: number | null;
}>();

const router = useRouter();
const { openAccountLogin } = useAccountLoginDialog();

const mainDuration = computed(() => {
  if (!props.isLoggedIn || !props.summary) return { value: "--", unit: "分钟" };
  const minutes = Math.max(0, props.summary?.totalMinutes ?? 0);
  if (minutes >= 60) {
    return { value: (minutes / 60).toFixed(1), unit: "小时" };
  }
  return { value: String(minutes), unit: "分钟" };
});

const topSongTitle = computed(() => props.insights?.overview.topTrack?.title || props.tracks[0]?.title || "--");

const topArtist = computed(() => props.insights?.overview.topArtist || "--");

const hintText = computed(() => {
  if (!props.isLoggedIn) return "登录后自动汇总手机与桌面端听歌时长";
  if (props.trackCount != null) return `累计记录 ${props.trackCount} 首常听曲目`;
  return "开始播放歌曲后将自动生成你的听歌足迹";
});

const sourceSegments = computed(() => (props.insights?.sources ?? []).filter(s => s.listenedMs > 0).map(s => ({
  source: s.source,
  duration: s.listenedMs,
  label: listeningSourceLabel(s.source),
  percent: Math.round(s.ratio * 100),
})));
</script>

<style scoped>
.listening-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.listening-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.listening-title-group {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.listening-kicker {
  font-size: 11px;
  font-weight: 700;
  color: var(--text-accent);
}

.listening-main-row {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.listening-value {
  font-size: 28px;
  font-weight: 700;
  color: var(--text-primary);
  line-height: 1.1;
}

.listening-unit {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-secondary);
}

.listening-hint {
  font-size: 12px;
  color: var(--text-secondary);
}

.listening-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--border-subtle);
}

.metric-item {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.metric-value {
  font-size: 14px;
  font-weight: 700;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.metric-label {
  font-size: 11px;
  color: var(--text-secondary);
}

.source-bar {
  display: flex;
  gap: 3px;
  height: 5px;
}

.source-segment {
  height: 100%;
  border-radius: var(--radius-pill);
}

.source-legend {
  font-size: 11px;
  color: var(--text-secondary);
}
</style>
