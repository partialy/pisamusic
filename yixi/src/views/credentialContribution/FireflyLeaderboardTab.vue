<template>
  <div class="leaderboard-tab">
    <ContributorGrowthSummary
      :growth="effectiveGrowth"
      :active="effectiveContributorActive"
      :logged-in="loggedIn"
      :active-account-count="summary?.activeAccountCount ?? null"
      :total-downloads-earned="summary?.totalDownloadsEarned ?? null"
      :recheck-hour="summary?.recheckHour ?? null"
      :show-action="true"
      @login="emit('login')"
      @participate="emit('participate')"
    />

    <div v-if="!loggedIn" class="state-box">
      <p>登录后查看萤火贡献榜排名与个人成长进度</p>
      <n-button type="primary" @click="emit('login')">
        <template #icon><n-icon :component="LogIn" /></template>
        立即登录
      </n-button>
    </div>

    <div v-else-if="loading && rows.length === 0" class="state-box">
      <n-spin size="medium" />
      <p>正在加载萤火贡献榜…</p>
    </div>

    <div v-else-if="unavailable" class="state-box">
      <p>当前服务端暂未开放萤火贡献榜</p>
      <n-button secondary @click="emit('go-mine')">
        <template #icon><n-icon :component="FolderHeart" /></template>
        查看我的投稿
      </n-button>
    </div>

    <div v-else-if="error && rows.length === 0" class="state-box">
      <p>{{ error }}</p>
      <n-button secondary @click="emit('retry')">
        <template #icon><n-icon :component="RefreshCw" /></template>
        重新加载
      </n-button>
    </div>

    <div v-else-if="leaderboard && leaderboard.enabled === false" class="state-box">
      <p>贡献榜暂未展示，可前往「我的投稿」查看个人投稿与奖励。</p>
      <n-button secondary @click="emit('go-mine')">
        <template #icon><n-icon :component="FolderHeart" /></template>
        查看我的投稿
      </n-button>
    </div>

    <div v-else-if="rows.length === 0" class="state-box">
      <p>暂无上榜记录，快来成为首批萤火贡献者吧</p>
      <n-button type="warning" @click="emit('participate')">
        <template #icon><n-icon :component="Sparkles" /></template>
        参与萤火贡献
      </n-button>
    </div>

    <template v-else>
      <!-- TOP 3 领奖台（左 2 中 1 右 3） -->
      <section class="podium-grid" aria-label="贡献榜前三名">
        <div
          v-for="slot in podiumSlots"
          :key="slot.rank"
          class="podium-column"
          :class="[`rank-${slot.rank}`, { 'is-self': slot.item?.isSelf }]"
        >
          <div class="podium-crown-slot" aria-hidden="true">
            <n-icon v-if="slot.rank === 1 && slot.item" :component="Crown" :size="20" class="crown-icon" />
          </div>

          <div class="podium-avatar-wrap" :class="`rank-${slot.rank}`">
            <img
              v-if="slot.item?.avatarUrl && !failedAvatars[slot.item.rank]"
              :src="slot.item.avatarUrl"
              alt=""
              class="avatar-img"
              referrerpolicy="no-referrer"
              @error="markAvatarFailed(slot.item.rank)"
            />
            <span v-else class="avatar-anon" aria-hidden="true">
              <n-icon :component="UserRound" :size="slot.rank === 1 ? 26 : 22" />
            </span>
            <span class="podium-rank-badge">{{ slot.rank }}</span>
          </div>

          <div class="podium-pedestal" :class="`rank-${slot.rank}`">
            <template v-if="slot.item">
              <div class="podium-name-row">
                <span class="podium-name" :title="slot.item.displayName">{{ slot.item.displayName }}</span>
                <span v-if="slot.item.isSelf" class="self-pill">我</span>
              </div>
              <div class="podium-level">
                {{ formatRankLevelLabel(slot.item) || (slot.item.isContributor ? "" : "历史贡献者") }}
              </div>
              <div class="podium-reward">
                <strong>{{ formatRankRewardDisplay(slot.item) }}</strong>
                <span>次</span>
              </div>
            </template>
            <span v-else class="podium-empty">虚位以待</span>
          </div>
        </div>
      </section>

      <!-- 4..N 名列表 -->
      <section v-if="restRows.length > 0" class="rank-list" aria-label="更多排名">
        <div
          v-for="item in restRows"
          :key="item.rank"
          class="rank-row"
          :class="{ 'is-self': item.isSelf }"
        >
          <span class="rank-index">{{ String(item.rank).padStart(2, "0") }}</span>

          <div class="row-avatar">
            <img
              v-if="item.avatarUrl && !failedAvatars[item.rank]"
              :src="item.avatarUrl"
              alt=""
              class="avatar-img"
              referrerpolicy="no-referrer"
              @error="markAvatarFailed(item.rank)"
            />
            <span v-else class="avatar-anon" aria-hidden="true">
              <n-icon :component="UserRound" :size="18" />
            </span>
          </div>

          <div class="row-main">
            <div class="row-name-line">
              <strong class="row-name" :title="item.displayName">{{ item.displayName }}</strong>
              <span v-if="item.isSelf" class="self-pill">我</span>
            </div>
            <span
              v-if="formatRankLevelLabel(item) || !item.isContributor"
              class="row-sub"
              :class="{ 'is-level': Boolean(formatRankLevelLabel(item)) }"
            >
              {{ formatRankLevelLabel(item) || "历史贡献者" }}
            </span>
          </div>

          <div class="row-reward">
            <strong>{{ formatRankRewardDisplay(item) }}</strong>
            <span>次</span>
          </div>
        </div>
      </section>

      <p v-if="rankGapHint" class="rank-gap-hint">
        {{ rankGapHint }}
      </p>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, watch } from "vue";
import { NButton, NIcon, NSpin } from "naive-ui";
import { Crown, FolderHeart, LogIn, RefreshCw, Sparkles, UserRound } from "lucide-vue-next";
import ContributorGrowthSummary from "@/components/user/ContributorGrowthSummary.vue";
import type { ContributorGrowth } from "@/types/account";
import type {
  ContributionLeaderboard,
  ContributionMineSummary,
  ContributionRankItem,
} from "@/types/credentialContribution";
import {
  formatRankGapText,
  formatRankLevelLabel,
  formatRankRewardDisplay,
  normalizeLeaderboardRows,
} from "./fireflyRules";

defineOptions({ name: "FireflyLeaderboardTab" });

const props = defineProps<{
  loggedIn: boolean;
  growth: ContributorGrowth | null;
  isContributorActive: boolean;
  summary: ContributionMineSummary | null;
  leaderboard: ContributionLeaderboard | null;
  loading: boolean;
  unavailable: boolean;
  error: string;
}>();

const emit = defineEmits<{
  (event: "login"): void;
  (event: "participate"): void;
  (event: "retry"): void;
  (event: "go-mine"): void;
}>();

const failedAvatars = reactive<Record<number, boolean>>({});

watch(
  () => props.leaderboard,
  () => {
    for (const key of Object.keys(failedAvatars)) {
      delete failedAvatars[Number(key)];
    }
  },
);

function markAvatarFailed(rank: number) {
  failedAvatars[rank] = true;
}

const effectiveGrowth = computed(() => props.growth ?? props.summary?.contributorGrowth ?? null);

const effectiveContributorActive = computed(
  () => props.summary?.isContributor ?? props.isContributorActive,
);

const rows = computed(() => normalizeLeaderboardRows(props.leaderboard));

const podiumSlots = computed<{ rank: 1 | 2 | 3; item: ContributionRankItem | null }[]>(() => {
  const byRank = new Map(rows.value.filter((item) => item.rank <= 3).map((item) => [item.rank, item]));
  return [
    { rank: 2, item: byRank.get(2) ?? null },
    { rank: 1, item: byRank.get(1) ?? null },
    { rank: 3, item: byRank.get(3) ?? null },
  ];
});

const restRows = computed(() => rows.value.filter((item) => item.rank >= 4));

const rankGapHint = computed(() => {
  if (!props.leaderboard || props.leaderboard.enabled === false) return null;
  return formatRankGapText(props.leaderboard.rankGap, props.leaderboard.limit);
});
</script>

<style scoped lang="scss">
.leaderboard-tab {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.podium-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  align-items: end;
  gap: 12px;
  padding: 16px 16px 6px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
}

.podium-column {
  display: flex;
  flex-direction: column;
  align-items: center;
  min-width: 0;
}

.podium-crown-slot {
  height: 24px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.crown-icon {
  color: #f59e0b;
}

.podium-avatar-wrap {
  position: relative;
  width: 56px;
  height: 56px;
  border-radius: 50%;
  padding: 2px;
  border: 2px solid var(--border-strong);
  background: var(--surface-input);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 10px;

  &.rank-1 {
    width: 66px;
    height: 66px;
    border-color: rgba(245, 158, 11, 0.78);
    background: rgba(245, 158, 11, 0.14);
  }

  &.rank-2 {
    border-color: rgba(148, 163, 184, 0.72);
    background: rgba(148, 163, 184, 0.14);
  }

  &.rank-3 {
    border-color: rgba(217, 119, 6, 0.65);
    background: rgba(217, 119, 6, 0.12);
  }
}

.podium-rank-badge {
  position: absolute;
  bottom: -6px;
  left: 50%;
  transform: translateX(-50%);
  min-width: 20px;
  height: 18px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: #d97706;
  color: #ffffff;
  font-size: 11px;
  font-weight: 700;
  line-height: 18px;
  text-align: center;
}

.podium-pedestal {
  width: 100%;
  min-height: 102px;
  padding: 12px 10px 10px;
  border-radius: var(--radius-control) var(--radius-control) 6px 6px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-start;
  gap: 4px;
  text-align: center;
  background: linear-gradient(180deg, rgba(148, 163, 184, 0.16) 0%, transparent 100%);

  &.rank-1 {
    min-height: 122px;
    background: linear-gradient(180deg, rgba(245, 158, 11, 0.22) 0%, transparent 100%);
  }

  &.rank-2 {
    min-height: 106px;
    background: linear-gradient(180deg, rgba(148, 163, 184, 0.2) 0%, transparent 100%);
  }

  &.rank-3 {
    min-height: 94px;
    background: linear-gradient(180deg, rgba(217, 119, 6, 0.18) 0%, transparent 100%);
  }
}

.podium-column.is-self .podium-pedestal {
  box-shadow: inset 0 1px 0 rgba(245, 158, 11, 0.45);
}

.podium-name-row {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  max-width: 100%;
}

.podium-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.podium-level {
  min-height: 16px;
  font-size: 11px;
  color: var(--text-secondary);
}

.podium-reward {
  margin-top: 2px;
  display: inline-flex;
  align-items: baseline;
  gap: 3px;

  strong {
    font-size: 18px;
    font-weight: 700;
    color: #d97706;
  }

  span {
    font-size: 11px;
    color: var(--text-secondary);
  }
}

.podium-empty {
  margin-top: 18px;
  font-size: 12px;
  color: var(--text-tertiary);
}

.rank-list {
  display: flex;
  flex-direction: column;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  overflow: hidden;
}

.rank-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border-subtle);
  transition: background-color 0.16s ease;

  &:last-child {
    border-bottom: none;
  }

  &:hover {
    background: var(--surface-row-hover);
  }

  &.is-self {
    background: linear-gradient(90deg, rgba(245, 158, 11, 0.14) 0%, rgba(245, 158, 11, 0.05) 100%);
    box-shadow: inset 3px 0 0 #f59e0b;
  }
}

.rank-index {
  width: 28px;
  font-size: 13px;
  font-weight: 700;
  color: var(--text-secondary);
  text-align: center;
  flex-shrink: 0;
}

.row-avatar {
  width: 38px;
  height: 38px;
  border-radius: 50%;
  overflow: hidden;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.avatar-img {
  width: 100%;
  height: 100%;
  border-radius: 50%;
  object-fit: cover;
  display: block;
}

.avatar-anon {
  width: 100%;
  height: 100%;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--text-secondary);
  background: var(--surface-input);
}

.row-main {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.row-name-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.row-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-sub {
  font-size: 12px;
  color: var(--text-tertiary);

  &.is-level {
    color: #d97706;
  }
}

.self-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: rgba(245, 158, 11, 0.18);
  border: 1px solid rgba(245, 158, 11, 0.45);
  color: #d97706;
  font-size: 11px;
  font-weight: 700;
  line-height: 1.4;
  flex-shrink: 0;
}

.row-reward {
  display: inline-flex;
  align-items: baseline;
  gap: 3px;
  flex-shrink: 0;

  strong {
    font-size: 16px;
    font-weight: 700;
    color: #d97706;
  }

  span {
    font-size: 11px;
    color: var(--text-secondary);
  }
}

.rank-gap-hint {
  margin: 0;
  text-align: center;
  font-size: 12px;
  color: var(--text-secondary);
}

.state-box {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding: 40px 20px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-secondary);
  font-size: 13px;

  p {
    margin: 0;
  }
}
</style>
