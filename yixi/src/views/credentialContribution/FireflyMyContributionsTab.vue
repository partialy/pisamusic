<template>
  <div class="mine-tab">
    <div v-if="!loggedIn" class="state-box">
      <p>登录后查看我的投稿账号、审核进度与累计贡献</p>
      <n-button type="primary" @click="emit('login')">
        <template #icon><n-icon :component="LogIn" /></template>
        立即登录
      </n-button>
    </div>

    <template v-else>
      <!-- 顶部 3 列统计卡 -->
      <section class="stats-grid" aria-label="投稿统计概览">
        <div class="stat-card stat-amber">
          <div class="stat-icon-wrap is-amber" aria-hidden="true">
            <n-icon :component="Star" :size="16" />
          </div>
          <div class="stat-body">
            <strong>{{ activeAccountText }}</strong>
            <span>有效投稿</span>
          </div>
        </div>

        <div class="stat-card stat-sky">
          <div class="stat-icon-wrap is-sky" aria-hidden="true">
            <n-icon :component="Zap" :size="16" />
          </div>
          <div class="stat-body">
            <strong>{{ todayContributionText }}</strong>
            <span>今日贡献</span>
          </div>
        </div>

        <div class="stat-card stat-emerald">
          <div class="stat-icon-wrap is-emerald" aria-hidden="true">
            <n-icon :component="Download" :size="16" />
          </div>
          <div class="stat-body">
            <strong>{{ totalEarnedText }}</strong>
            <span>累计奖励</span>
          </div>
        </div>
      </section>

      <div v-if="loading && accounts.length === 0 && submissions.length === 0" class="state-box">
        <n-spin size="medium" />
        <p>正在加载投稿记录…</p>
      </div>

      <div v-else-if="error && accounts.length === 0 && submissions.length === 0" class="state-box">
        <p>{{ error }}</p>
        <n-button secondary @click="emit('retry')">
          <template #icon><n-icon :component="RefreshCw" /></template>
          重新加载
        </n-button>
      </div>

      <template v-else>
        <!-- 已投稿账号 -->
        <section class="list-section">
          <div class="section-heading">
            <span class="section-bar is-amber" aria-hidden="true" />
            <h2>已投稿账号</h2>
            <span class="section-count">{{ accounts.length }}</span>
          </div>

          <div v-if="accounts.length === 0" class="empty-hint">
            暂无已投稿账号，点击右上角「参与萤火贡献」即可开始。
          </div>

          <div v-else class="flat-list">
            <div v-for="item in accounts" :key="item.id" class="list-row">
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

              <div class="row-main">
                <div class="row-title-line">
                  <strong>{{ getFireflySourceMeta(item.source).name }}</strong>
                  <span class="status-capsule" :class="accountStatusClass(item)">
                    {{ accountStatusText(item) }}
                  </span>
                </div>
                <div v-if="accountSubtitle(item)" class="row-sub">
                  {{ accountSubtitle(item) }}
                </div>
              </div>

              <div v-if="!item.withdrawn_at" class="row-actions">
                <n-button
                  v-if="item.enabled === 1"
                  size="small"
                  secondary
                  type="error"
                  @click="emit('withdraw', item.id)"
                >
                  <template #icon><n-icon :component="Trash2" /></template>
                  撤回
                </n-button>
                <n-button
                  v-else-if="isContributionSource(item.source)"
                  size="small"
                  secondary
                  type="warning"
                  @click="emit('update', item.source, item.id)"
                >
                  <template #icon><n-icon :component="RefreshCw" /></template>
                  更新
                </n-button>
                <n-button
                  v-if="item.enabled !== 1"
                  size="small"
                  quaternary
                  type="error"
                  @click="emit('withdraw', item.id)"
                >
                  <template #icon><n-icon :component="Trash2" /></template>
                  撤回
                </n-button>
              </div>
            </div>
          </div>
        </section>

        <!-- 审核与提交记录 -->
        <section class="list-section">
          <div class="section-heading">
            <span class="section-bar is-sky" aria-hidden="true" />
            <h2>审核与提交记录</h2>
            <span class="section-count">{{ submissions.length }}</span>
          </div>

          <div v-if="submissions.length === 0" class="empty-hint">
            暂无审核与提交记录
          </div>

          <div v-else class="flat-list">
            <div v-for="sub in submissions" :key="sub.submissionId" class="list-row">
              <span
                class="source-badge"
                :style="{
                  color: getFireflySourceMeta(sub.source).color,
                  background: getFireflySourceMeta(sub.source).bgColor,
                  borderColor: getFireflySourceMeta(sub.source).borderColor,
                }"
              >
                {{ getFireflySourceMeta(sub.source).shortLabel }}
              </span>

              <div class="row-main">
                <div class="row-title-line">
                  <strong>{{ getFireflySourceMeta(sub.source).name }}</strong>
                  <span class="status-capsule" :class="submissionStatusClass(sub.decision)">
                    {{ formatDecisionLabel(sub.decision) }}
                  </span>
                </div>
                <div v-if="sub.reason?.trim()" class="row-sub">
                  {{ sub.reason.trim() }}
                </div>
              </div>

              <div v-if="sub.decision === 'pending'" class="row-actions">
                <n-button
                  size="small"
                  secondary
                  type="error"
                  @click="emit('withdraw', sub.submissionId)"
                >
                  <template #icon><n-icon :component="Trash2" /></template>
                  撤回
                </n-button>
              </div>
            </div>
          </div>
        </section>

        <div v-if="hasMore || loading" class="load-more-bar">
          <n-button secondary :loading="loading" :disabled="!hasMore" @click="emit('load-more')">
            <template #icon><n-icon :component="ChevronDown" /></template>
            加载更多
          </n-button>
        </div>
      </template>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NIcon, NSpin } from "naive-ui";
import { ChevronDown, Download, LogIn, RefreshCw, Star, Trash2, Zap } from "lucide-vue-next";
import type {
  ContributionAccountItem,
  ContributionMineSummary,
  ContributionSource,
  ContributionSubmissionItem,
} from "@/types/credentialContribution";
import {
  formatDateTime,
  formatDecisionLabel,
  formatNumber,
  getFireflySourceMeta,
  isContributionSource,
} from "./fireflyRules";

defineOptions({ name: "FireflyMyContributionsTab" });

const props = defineProps<{
  loggedIn: boolean;
  summary: ContributionMineSummary | null;
  accounts: ContributionAccountItem[];
  submissions: ContributionSubmissionItem[];
  loading: boolean;
  error: string;
  hasMore: boolean;
}>();

const emit = defineEmits<{
  (event: "login"): void;
  (event: "retry"): void;
  (event: "load-more"): void;
  (event: "withdraw", id: string): void;
  (event: "update", source: ContributionSource, credentialId: string): void;
}>();

const activeAccountText = computed(() => {
  if (!props.summary) return "—";
  return `${formatNumber(props.summary.activeAccountCount)} 个`;
});

const todayContributionText = computed(() => {
  if (typeof props.summary?.todayContributionCount === "number") {
    return `${formatNumber(props.summary.todayContributionCount)} 次`;
  }
  if (!props.summary || props.hasMore) return "—";
  const total = props.accounts.reduce((sum, item) => sum + (Number(item.todayCount) || 0), 0);
  return `${formatNumber(total)} 次`;
});

const totalEarnedText = computed(() => {
  if (!props.summary) return "—";
  return `${formatNumber(props.summary.totalDownloadsEarned)} 次`;
});

function accountStatusText(item: ContributionAccountItem): string {
  if (item.withdrawn_at) return "已撤回";
  if (item.enabled === 1) return `生效中 · 今日 ${formatNumber(item.todayCount || 0)} 次`;
  return "已停用";
}

function accountStatusClass(item: ContributionAccountItem): string {
  if (item.withdrawn_at) return "is-muted";
  if (item.enabled === 1) return "is-active";
  return "is-warning";
}

function accountSubtitle(item: ContributionAccountItem): string {
  if (item.withdrawn_at) {
    const dt = formatDateTime(item.withdrawn_at);
    return dt ? `撤回于 ${dt}` : "";
  }
  if (item.next_check_at) {
    const dt = formatDateTime(item.next_check_at);
    return dt ? `下次复检：${dt}` : "";
  }
  if (item.enabled !== 1) {
    return "账号已停用或会员失效，点击「更新」重新授权恢复";
  }
  return "";
}

function submissionStatusClass(decision: string): string {
  if (decision === "approved") return "is-active";
  if (decision === "pending") return "is-warning";
  return "is-danger";
}
</script>

<style scoped lang="scss">
.mine-tab {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.stats-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.stat-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  min-width: 0;

  &.stat-amber {
    border-color: rgba(245, 158, 11, 0.3);
    background: linear-gradient(135deg, rgba(245, 158, 11, 0.1) 0%, var(--surface-card) 68%);
  }

  &.stat-sky {
    border-color: rgba(56, 189, 248, 0.3);
    background: linear-gradient(135deg, rgba(56, 189, 248, 0.1) 0%, var(--surface-card) 68%);
  }

  &.stat-emerald {
    border-color: rgba(16, 185, 129, 0.3);
    background: linear-gradient(135deg, rgba(16, 185, 129, 0.1) 0%, var(--surface-card) 68%);
  }
}

.stat-icon-wrap {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: #ffffff;
  flex-shrink: 0;

  &.is-amber {
    background: #f59e0b;
  }

  &.is-sky {
    background: #0ea5e9;
  }

  &.is-emerald {
    background: #10b981;
  }
}

.stat-body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;

  strong {
    font-size: 17px;
    font-weight: 700;
    color: var(--text-primary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  span {
    font-size: 12px;
    color: var(--text-secondary);
  }
}

.list-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.section-heading {
  display: flex;
  align-items: center;
  gap: 8px;

  h2 {
    margin: 0;
    font-size: 15px;
    font-weight: 700;
    color: var(--text-primary);
  }
}

.section-bar {
  width: 4px;
  height: 15px;
  border-radius: 999px;
  flex-shrink: 0;

  &.is-amber {
    background: #f59e0b;
  }

  &.is-sky {
    background: #38bdf8;
  }
}

.section-count {
  font-size: 12px;
  color: var(--text-tertiary);
}

.flat-list {
  display: flex;
  flex-direction: column;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  overflow: hidden;
}

.list-row {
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

.row-main {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.row-title-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;

  strong {
    font-size: 14px;
    font-weight: 600;
    color: var(--text-primary);
  }
}

.status-capsule {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1.4;

  &.is-active {
    background: rgba(16, 185, 129, 0.14);
    color: #059669;
  }

  &.is-warning {
    background: rgba(245, 158, 11, 0.14);
    color: #d97706;
  }

  &.is-danger {
    background: rgba(239, 68, 68, 0.14);
    color: #dc2626;
  }

  &.is-muted {
    background: var(--surface-input);
    color: var(--text-secondary);
  }
}

.row-sub {
  font-size: 12px;
  color: var(--text-secondary);
  line-height: 1.5;
  word-break: break-word;
}

.row-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.empty-hint {
  padding: 24px 16px;
  border-radius: var(--radius-control);
  border: 1px dashed var(--border-subtle);
  background: var(--surface-card);
  text-align: center;
  font-size: 13px;
  color: var(--text-secondary);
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

@media (max-width: 680px) {
  .stats-grid {
    grid-template-columns: 1fr;
  }
}
</style>
