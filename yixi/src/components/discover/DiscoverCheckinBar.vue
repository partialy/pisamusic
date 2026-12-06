<template>
  <div class="discover-checkin-wrap">
    <!-- 已签到：40px 单行紧凑条 -->
    <button
      v-if="isLoggedIn && status?.checkedInToday"
      type="button"
      class="checkin-compact-bar"
      @click="historyVisible = true">
      <span class="compact-left">
        <span class="compact-dot">
          <Check :size="12" />
        </span>
        <span class="compact-text">已签到 {{ Math.max(1, status.currentStreak) }} 天</span>
      </span>
      <span class="compact-right">
        <span>查看记录</span>
        <ChevronRight :size="14" />
      </span>
    </button>

    <!-- 游客态 / 未签到：展开大卡 -->
    <div v-else class="checkin-expanded-card">
      <div class="checkin-icon-box">
        <CalendarCheck2 :size="20" />
      </div>

      <div class="checkin-main">
        <div class="checkin-title-row">
          <span class="checkin-title">每日签到领配额</span>
          <span v-if="isLoggedIn && (status?.currentStreak ?? 0) > 0" class="streak-badge">
            已连签 {{ status?.currentStreak }} 天
          </span>
        </div>
        <div class="checkin-sub">{{ subText }}</div>
        <div v-if="isLoggedIn && quota" class="quota-track">
          <div class="quota-fill" :style="{ width: `${quotaPercent}%` }" />
        </div>
      </div>

      <n-button
        v-if="!isLoggedIn"
        type="primary"
        size="small"
        @click="openLogin">
        去登录
      </n-button>
      <n-button
        v-else
        type="primary"
        size="small"
        :loading="submitting"
        @click="handleCheckin">
        立即签到
      </n-button>
    </div>

    <CheckinHistoryModal
      v-model:show="historyVisible"
      :rules-note="status?.rulesNote" />
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from "vue";
import { NButton } from "naive-ui";
import { CalendarCheck2, Check, ChevronRight } from "lucide-vue-next";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import type { CheckinStatus } from "@/types/discoverNative";
import type { SongDownloadQuotaSnapshot } from "@/types/download";
import CheckinHistoryModal from "./CheckinHistoryModal.vue";

const props = defineProps<{
  isLoggedIn: boolean;
  status: CheckinStatus | null;
  quota: SongDownloadQuotaSnapshot | null;
  submitting: boolean;
}>();

const emit = defineEmits<{
  checkin: [];
}>();

const { openAccountLogin } = useAccountLoginDialog();
const historyVisible = ref(false);

const quotaPercent = computed(() => {
  if (!props.quota) return 0;
  if (props.quota.overrideEnabled || props.quota.daily.limit == null) return 100;
  const limit = Math.max(1, props.quota.daily.limit);
  const remaining = Math.max(0, props.quota.daily.remaining ?? limit - props.quota.daily.used);
  return Math.min(100, Math.max(0, Math.round((remaining / limit) * 100)));
});

const subText = computed(() => {
  if (!props.isLoggedIn) {
    return "登录账号后即可每日签到领取下载配额加成";
  }
  const q = props.quota;
  if (!q) {
    return "完成今日签到即可领取下载配额加成";
  }
  const extra = Math.max(0, q.extraRemaining ?? 0);
  if (q.overrideEnabled || q.daily.limit == null) {
    return extra > 0
      ? `当前账号无每日下载上限 · 额外配额 ${extra} 首`
      : "当前账号无每日下载上限 · 签到可领加成";
  }
  const limit = Math.max(1, q.daily.limit);
  const remaining = Math.max(0, q.daily.remaining ?? limit - q.daily.used);
  return extra > 0
    ? `今日剩余 ${remaining}/${limit} 首 · 额外 +${extra} 首`
    : `今日剩余 ${remaining}/${limit} 首下载配额 · 签到可领加成`;
});

function openLogin() {
  openAccountLogin();
}

function handleCheckin() {
  emit("checkin");
}
</script>

<style scoped>
.discover-checkin-wrap {
  width: 100%;
}

.checkin-compact-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  height: 40px;
  padding: 0 14px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  cursor: pointer;
  transition: background-color 0.2s ease, border-color 0.2s ease;
}

.checkin-compact-bar:hover {
  background: var(--surface-card-hover);
  border-color: var(--border-strong);
}

.compact-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.compact-dot {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #10b981;
  color: #ffffff;
}

.compact-text {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.compact-right {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 12px;
  font-weight: 600;
  color: #10b981;
}

.checkin-expanded-card {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 14px 16px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.checkin-icon-box {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  border-radius: 10px;
  background: rgba(16, 185, 129, 0.16);
  color: #10b981;
}

.checkin-main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.checkin-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.checkin-title {
  font-size: 14px;
  font-weight: 700;
  color: var(--text-primary);
}

.streak-badge {
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: rgba(16, 185, 129, 0.14);
  color: #10b981;
  font-size: 11px;
  font-weight: 600;
}

.checkin-sub {
  font-size: 12px;
  color: var(--text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.quota-track {
  margin-top: 2px;
  width: 100%;
  max-width: 340px;
  height: 5px;
  border-radius: var(--radius-pill);
  background: var(--surface-input);
  overflow: hidden;
}

.quota-fill {
  height: 100%;
  border-radius: var(--radius-pill);
  background: #10b981;
  transition: width 0.25s ease;
}
</style>
