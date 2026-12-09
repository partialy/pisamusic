<template>
  <section class="growth-summary">
    <div class="growth-header">
      <strong>萤火成长值</strong>
      <n-tag v-if="active" type="warning" round size="small">Lv.{{ growth.level }} · {{ growth.levelName }}</n-tag>
      <n-tag v-else round size="small">身份暂未激活</n-tag>
    </div>
    <div class="growth-value">{{ format(growth.growthValue) }} <small>成长值</small></div>
    <n-progress type="line" :percentage="Math.max(0, Math.min(100, growth.progress * 100))" :show-indicator="false" color="#e4a52e" />
    <div class="growth-description">{{ growth.isMaxLevel ? "已达最高等级" : `距离下一级还需 ${format(growth.remainingGrowth)} 成长值` }}</div>
    <div class="growth-footer">
      <span>累计贡献 {{ growth.totalRequestCount }} 次</span>
      <span>累计奖励 {{ growth.totalDownloadsEarned }} 次下载</span>
      <span v-if="growth.recheckHour != null">北京时间每日 {{ String(growth.recheckHour).padStart(2, "0") }}:00 结算</span>
    </div>
    <div v-if="!active" class="growth-description">历史成长值已保留，恢复有效投稿后重新展示等级。</div>
  </section>
</template>

<script setup lang="ts">
import { NProgress, NTag } from "naive-ui";
import type { ContributorGrowth } from "@/types/account";

defineProps<{ growth: ContributorGrowth; active: boolean }>();
const format = (value: number) => new Intl.NumberFormat("zh-CN", { maximumFractionDigits: 4 }).format(value);
</script>

<style scoped>
.growth-summary { padding: 16px; margin: 12px 0; border: 1px solid var(--border-subtle); border-radius: var(--radius-control); background: var(--surface-card); }
.growth-header, .growth-footer { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.growth-header { justify-content: space-between; }
.growth-value { font-size: 26px; font-weight: 650; margin: 8px 0; }
.growth-value small, .growth-description, .growth-footer { font-size: 12px; opacity: .72; }
.growth-description { margin-top: 6px; }
.growth-footer { margin-top: 10px; gap: 8px 16px; }
</style>
