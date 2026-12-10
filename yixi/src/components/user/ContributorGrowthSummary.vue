<template>
  <section class="growth-summary" :class="`state-${cardState}`">
    <div class="growth-header">
      <div class="growth-title-group">
        <span class="firefly-dot" aria-hidden="true" />
        <strong>萤火成长值</strong>
        <n-tag
          v-if="cardState === 'upgrading' || cardState === 'max'"
          type="warning"
          round
          size="small"
          :bordered="false"
        >
          {{ levelLabel }}
        </n-tag>
        <span v-else-if="cardState === 'inactive'" class="status-pill is-muted">
          历史成长值已保留
        </span>
        <span v-else-if="cardState === 'legacy-active'" class="status-pill is-amber">
          投稿人已生效
        </span>
      </div>

      <div class="growth-header-right">
        <span v-if="settlementText" class="settlement-pill">{{ settlementText }}</span>
        <n-button
          v-if="showAction && cardState === 'guest'"
          size="small"
          type="primary"
          @click="emit('login')"
        >
          <template #icon><n-icon :component="LogIn" /></template>
          立即登录
        </n-button>
        <n-button
          v-else-if="showAction && cardState === 'unjoined'"
          size="small"
          type="warning"
          @click="emit('participate')"
        >
          <template #icon><n-icon :component="Sparkles" /></template>
          参与萤火贡献
        </n-button>
      </div>
    </div>

    <!-- 未登录态 -->
    <template v-if="cardState === 'guest'">
      <p class="growth-lead">
        登录后参与萤火计划，授权会员账号并通过审核后可累计成长值并每日结算额外下载次数。
      </p>
    </template>

    <!-- 未参与引导态 -->
    <template v-else-if="cardState === 'unjoined'">
      <p class="growth-lead">
        暂未开启萤火成长。首次完成三方会员账号授权并通过审核后，将自动点亮 Lv.1 萤火等级并每日结算奖励。
      </p>
      <div v-if="hasExtraStats" class="growth-footer">
        <span v-if="effectiveActiveAccounts != null">有效投稿 {{ format(effectiveActiveAccounts) }} 个</span>
        <span v-if="effectiveTotalEarned != null">累计奖励 {{ format(effectiveTotalEarned) }} 次下载</span>
      </div>
    </template>

    <!-- 旧版 Server 无 growth 但已是有效投稿人 -->
    <template v-else-if="cardState === 'legacy-active'">
      <p class="growth-lead">
        投稿人身份已生效，当前服务端版本暂未下发成长值明细。
      </p>
      <div v-if="hasExtraStats" class="growth-footer">
        <span v-if="effectiveActiveAccounts != null">有效投稿 {{ format(effectiveActiveAccounts) }} 个</span>
        <span v-if="effectiveTotalEarned != null">累计奖励 {{ format(effectiveTotalEarned) }} 次下载</span>
      </div>
    </template>

    <!-- 升级中 / 满级 / 历史失效（有 growth 数据） -->
    <template v-else-if="growth">
      <div class="growth-metrics">
        <div class="growth-value">
          <span>{{ format(growth.growthValue) }}</span>
          <small>
            成长值<template v-if="!growth.isMaxLevel && growth.nextLevelGrowth != null">
              / {{ format(growth.nextLevelGrowth) }}
            </template>
          </small>
        </div>
        <span class="growth-progress-hint">
          <template v-if="growth.isMaxLevel">已达最高等级 Lv.{{ growth.maxLevel }}</template>
          <template v-else>
            距 Lv.{{ growth.nextLevel ?? growth.level + 1 }} 还需 {{ format(growth.remainingGrowth) }} 成长值
          </template>
        </span>
      </div>

      <n-progress
        type="line"
        :percentage="progressPercent"
        :show-indicator="false"
        :height="8"
        color="#e4a52e"
        rail-color="var(--slider-rail)"
      />

      <div class="growth-footer">
        <span>累计贡献 {{ format(growth.totalRequestCount) }} 次</span>
        <span>累计奖励 {{ format(effectiveTotalEarned ?? growth.totalDownloadsEarned) }} 次下载</span>
        <span v-if="effectiveActiveAccounts != null">有效投稿 {{ format(effectiveActiveAccounts) }} 个</span>
      </div>

      <p v-if="cardState === 'inactive'" class="growth-inactive-note">
        所有投稿账号均已失效或撤回，等级标签已自动隐藏；恢复有效投稿后将重新展示对应等级。
      </p>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NIcon, NProgress, NTag } from "naive-ui";
import { LogIn, Sparkles } from "lucide-vue-next";
import type { ContributorGrowth } from "@/types/account";

defineOptions({ name: "ContributorGrowthSummary" });

const props = withDefaults(
  defineProps<{
    growth?: ContributorGrowth | null;
    active: boolean;
    loggedIn?: boolean;
    activeAccountCount?: number | null;
    totalDownloadsEarned?: number | null;
    recheckHour?: number | null;
    showAction?: boolean;
  }>(),
  {
    growth: null,
    loggedIn: true,
    activeAccountCount: null,
    totalDownloadsEarned: null,
    recheckHour: null,
    showAction: false,
  },
);

const emit = defineEmits<{
  (event: "login"): void;
  (event: "participate"): void;
}>();

const cardState = computed<"guest" | "unjoined" | "legacy-active" | "inactive" | "max" | "upgrading">(() => {
  if (props.loggedIn === false) return "guest";
  if (!props.growth) return props.active ? "legacy-active" : "unjoined";
  if (!props.active) return "inactive";
  return props.growth.isMaxLevel ? "max" : "upgrading";
});

const levelLabel = computed(() => {
  if (!props.growth) return "";
  const name = props.growth.levelName?.trim() || "萤火";
  return `Lv.${props.growth.level} · ${name}`;
});

const progressPercent = computed(() => {
  if (!props.growth) return 0;
  if (props.growth.isMaxLevel) return 100;
  const raw = Number.isFinite(props.growth.progress) ? props.growth.progress : 0;
  return Math.max(0, Math.min(100, raw * 100));
});

const effectiveRecheckHour = computed(() => {
  const hour = props.recheckHour ?? props.growth?.recheckHour;
  return typeof hour === "number" && Number.isInteger(hour) && hour >= 0 && hour <= 23 ? hour : null;
});

const settlementText = computed(() => {
  if (effectiveRecheckHour.value == null) return "";
  return `每日 ${String(effectiveRecheckHour.value).padStart(2, "0")}:00 结算`;
});

const effectiveActiveAccounts = computed(() =>
  typeof props.activeAccountCount === "number" && Number.isFinite(props.activeAccountCount)
    ? props.activeAccountCount
    : null,
);

const effectiveTotalEarned = computed(() => {
  if (typeof props.totalDownloadsEarned === "number" && Number.isFinite(props.totalDownloadsEarned)) {
    return props.totalDownloadsEarned;
  }
  if (typeof props.growth?.totalDownloadsEarned === "number" && Number.isFinite(props.growth.totalDownloadsEarned)) {
    return props.growth.totalDownloadsEarned;
  }
  return null;
});

const hasExtraStats = computed(
  () => effectiveActiveAccounts.value != null || effectiveTotalEarned.value != null,
);

const format = (value: number) =>
  new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 4 }).format(value);
</script>

<style scoped lang="scss">
.growth-summary {
  padding: 18px 20px;
  border: 1px solid rgba(228, 165, 46, 0.28);
  border-radius: var(--radius-control);
  background: linear-gradient(
    135deg,
    rgba(245, 158, 11, 0.1) 0%,
    var(--surface-card) 56%
  );
  display: flex;
  flex-direction: column;
  gap: 10px;
  color: var(--text-primary);
}

.growth-summary.state-guest,
.growth-summary.state-unjoined {
  border-color: var(--border-subtle);
}

.growth-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}

.growth-title-group {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;

  strong {
    font-size: 15px;
    font-weight: 700;
    color: var(--text-primary);
  }
}

.firefly-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: #f59e0b;
  box-shadow: 0 0 8px rgba(245, 158, 11, 0.65);
  flex-shrink: 0;
}

.growth-header-right {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.status-pill,
.settlement-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  line-height: 1.5;
}

.status-pill.is-muted {
  background: var(--surface-input);
  color: var(--text-secondary);
}

.status-pill.is-amber,
.settlement-pill {
  background: rgba(245, 158, 11, 0.14);
  color: #d97706;
  font-weight: 500;
}

.growth-metrics {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.growth-value {
  display: inline-flex;
  align-items: baseline;
  gap: 6px;
  font-size: 26px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--text-primary);

  small {
    font-size: 12px;
    font-weight: 500;
    color: var(--text-secondary);
  }
}

.growth-progress-hint {
  font-size: 12px;
  color: #d97706;
  font-weight: 500;
}

.growth-lead {
  margin: 0;
  font-size: 13px;
  line-height: 1.65;
  color: var(--text-secondary);
}

.growth-footer {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 18px;
  font-size: 12px;
  color: var(--text-secondary);
}

.growth-inactive-note {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--text-secondary);
}
</style>
