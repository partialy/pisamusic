<template>
  <div class="rewards-tab">
    <div v-if="!loggedIn" class="state-box">
      <p>登录后查看已发放的萤火下载次数奖励明细</p>
      <n-button type="primary" @click="emit('login')">
        <template #icon><n-icon :component="LogIn" /></template>
        立即登录
      </n-button>
    </div>

    <template v-else>
      <AppSegmentedControl
        :model-value="sourceFilter"
        label="奖励音源筛选"
        :options="filterOptions"
        size="compact"
        @update:model-value="emit('select-source', $event)"
      />

      <div v-if="loading && filteredItems.length === 0" class="state-box">
        <n-spin size="medium" />
        <p>正在加载奖励明细…</p>
      </div>

      <div v-else-if="error && filteredItems.length === 0" class="state-box">
        <p>{{ error }}</p>
        <n-button secondary @click="emit('retry')">
          <template #icon><n-icon :component="RefreshCw" /></template>
          重新加载
        </n-button>
      </div>

      <div v-else-if="filteredItems.length === 0" class="state-box">
        <p>暂无已发放的奖励记录</p>
      </div>

      <div v-else class="rewards-list">
        <div
          v-for="item in filteredItems"
          :key="`${item.credential_id}:${item.day_key}`"
          class="reward-row"
        >
          <span
            class="source-badge"
            :style="{
              color: getFireflySourceMeta(item.source).color,
              background: getFireflySourceMeta(item.source).bgColor,
              borderColor: getFireflySourceMeta(item.source).borderColor,
            }"
          >
            {{ getFireflySourceMeta(item.source).shortLabel }}
          </span>

          <div class="reward-main">
            <div class="reward-title">
              <strong>{{ item.day_key }}</strong>
              <span class="reward-source-name">{{ getFireflySourceMeta(item.source).name }}</span>
            </div>
            <div class="reward-sub">
              <span>有效请求 {{ formatNumber(item.eligible_count) }} 次</span>
              <span v-if="formatGrantedAt(item)">发放于 {{ formatGrantedAt(item) }}</span>
            </div>
          </div>

          <div class="reward-amount">
            <strong :class="{ 'is-positive': item.amount > 0 }">
              {{ item.amount > 0 ? "+" : "" }}{{ formatNumber(item.amount) }} 次
            </strong>
            <span>{{ formatDecisionLabel(item.status) }}</span>
          </div>
        </div>
      </div>

      <div v-if="filteredItems.length > 0 && (hasMore || loading)" class="load-more-bar">
        <n-button secondary :loading="loading" :disabled="!hasMore" @click="emit('load-more')">
          <template #icon><n-icon :component="ChevronDown" /></template>
          加载更多
        </n-button>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NIcon, NSpin } from "naive-ui";
import { ChevronDown, LogIn, RefreshCw } from "lucide-vue-next";
import AppSegmentedControl, { type SegmentedTagStyle } from "@/components/common/AppSegmentedControl.vue";
import type { ContributionReward } from "@/types/credentialContribution";
import {
  FIREFLY_SOURCES,
  formatDateTime,
  formatDecisionLabel,
  formatNumber,
  getFireflySourceMeta,
  type RewardSourceFilter,
} from "./fireflyRules";

defineOptions({ name: "FireflyRewardsTab" });

const props = defineProps<{
  loggedIn: boolean;
  items: ContributionReward[];
  sourceFilter: RewardSourceFilter;
  loading: boolean;
  error: string;
  hasMore: boolean;
}>();

const emit = defineEmits<{
  (event: "login"): void;
  (event: "select-source", source: RewardSourceFilter): void;
  (event: "load-more"): void;
  (event: "retry"): void;
}>();

const filteredItems = computed(() =>
  props.sourceFilter
    ? props.items.filter((item) => item.source === props.sourceFilter)
    : props.items,
);

const filterOptions: { value: RewardSourceFilter; label: string; tagStyle?: SegmentedTagStyle }[] = [
  { value: "", label: "全部" },
  ...FIREFLY_SOURCES.map((s) => ({
    value: s.id,
    label: s.shortLabel,
    tagStyle: { color: s.color, bgColor: s.bgColor, borderColor: s.borderColor },
  })),
];

function formatGrantedAt(item: ContributionReward): string {
  return formatDateTime(item.updated_at > 0 ? item.updated_at : item.created_at);
}
</script>

<style scoped lang="scss">
.rewards-tab {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.rewards-list {
  display: flex;
  flex-direction: column;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  overflow: hidden;
}

.reward-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-bottom: 1px solid var(--border-subtle);
  transition: background-color 0.16s ease;

  &:last-child {
    border-bottom: none;
  }

  &:hover {
    background: var(--surface-row-hover);
  }
}

.source-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 40px;
  height: 26px;
  padding: 0 8px;
  border-radius: 7px;
  border: 1px solid transparent;
  font-size: 12px;
  font-weight: 700;
  flex-shrink: 0;
}

.reward-main {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.reward-title {
  display: flex;
  align-items: center;
  gap: 8px;

  strong {
    font-size: 14px;
    font-weight: 600;
    color: var(--text-primary);
  }
}

.reward-source-name {
  font-size: 12px;
  color: var(--text-secondary);
}

.reward-sub {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 14px;
  font-size: 12px;
  color: var(--text-secondary);
}

.reward-amount {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;

  strong {
    font-size: 16px;
    font-weight: 700;
    color: var(--text-secondary);

    &.is-positive {
      color: #d97706;
    }
  }

  span {
    font-size: 11px;
    color: var(--text-tertiary);
  }
}

.load-more-bar {
  display: flex;
  justify-content: center;
  padding: 4px 0 8px;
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
