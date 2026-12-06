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
      <n-button v-else size="small" secondary @click="router.push('/user/profile')">
        详情 ›
      </n-button>
    </div>

    <div v-if="isLoggedIn" class="listening-metrics">
      <div class="metric-item">
        <div class="metric-value">Lv.{{ summary?.level?.level ?? 1 }}</div>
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
          v-for="seg in sourceSegments"
          :key="seg.source"
          class="source-segment"
          :style="{ flexGrow: seg.duration, background: seg.color }" />
      </div>
      <div class="source-legend">
        音源分布：{{ sourceSegments.map((s) => `${s.label} ${s.percent}%`).join(" · ") }}
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { useRouter } from "vue-router";
import { NButton } from "naive-ui";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import type { ListeningSummary, ListeningTrackStat } from "@/types/listening";

const props = defineProps<{
  isLoggedIn: boolean;
  summary: ListeningSummary | null;
  tracks: ListeningTrackStat[];
}>();

const router = useRouter();
const { openAccountLogin } = useAccountLoginDialog();

const mainDuration = computed(() => {
  if (!props.isLoggedIn) return { value: "--", unit: "分钟" };
  const minutes = Math.max(0, props.summary?.totalMinutes ?? 0);
  if (minutes >= 60) {
    return { value: (minutes / 60).toFixed(1), unit: "小时" };
  }
  return { value: String(minutes), unit: "分钟" };
});

const topSongTitle = computed(() => props.tracks[0]?.title || "--");

const topArtist = computed(() => {
  if (!props.tracks.length) return "--";
  const map = new Map<string, number>();
  for (const track of props.tracks) {
    const artist = track.artist.trim();
    if (!artist) continue;
    map.set(artist, (map.get(artist) ?? 0) + Math.max(1, track.listenedMs));
  }
  let best = "--";
  let bestVal = 0;
  for (const [name, val] of map.entries()) {
    if (val > bestVal) {
      bestVal = val;
      best = name;
    }
  }
  return best;
});

const hintText = computed(() => {
  if (!props.isLoggedIn) return "登录后自动汇总手机与桌面端听歌时长";
  if (props.tracks.length > 0) return `累计记录 ${props.tracks.length} 首常听曲目`;
  return "开始播放歌曲后将自动生成你的听歌足迹";
});

const SOURCE_META: Record<string, { label: string; color: string }> = {
  wy: { label: "云音乐", color: "#f43f5e" },
  kg: { label: "酷狗", color: "#0ea5e9" },
  cloud: { label: "云盘", color: "#8b5cf6" },
  local: { label: "本地", color: "#10b981" },
};

const sourceSegments = computed(() => {
  if (!props.tracks.length) return [];
  const grouped = new Map<string, number>();
  let total = 0;
  for (const t of props.tracks) {
    const dur = Math.max(1, t.listenedMs);
    const key = t.source.toLowerCase();
    grouped.set(key, (grouped.get(key) ?? 0) + dur);
    total += dur;
  }
  if (total <= 0) return [];
  return Array.from(grouped.entries())
    .sort((a, b) => b[1] - a[1])
    .map(([source, duration]) => {
      const meta = SOURCE_META[source] ?? { label: source, color: "#10b981" };
      return {
        source,
        duration,
        label: meta.label,
        color: meta.color,
        percent: Math.max(1, Math.round((duration / total) * 100)),
      };
    });
});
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
  color: #8b5cf6;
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
