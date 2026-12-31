<template>
  <n-modal :show="visible" preset="card" title="我的投稿" style="width:min(660px,92vw)" @update:show="emit('update:show', $event)">
    <n-spin :show="busy">
      <div v-if="page" class="space-y-4">
        <div class="tw-flex tw-flex-wrap tw-items-center tw-gap-3 tw-rounded-xl tw-border tw-border-black/5 tw-bg-black/[0.02] tw-p-3">
          <n-tag :type="page.summary.isContributor ? 'info' : 'default'" round size="small">
            {{ page.summary.isContributor ? "投稿人身份有效" : "当前无有效投稿账号" }}
          </n-tag>
          <span class="tw-text-xs">有效账号：{{ page.summary.activeAccountCount }} 个</span>
          <span class="tw-text-xs">累计奖励：{{ page.summary.totalDownloadsEarned }} 次下载</span>
          <span v-if="page.summary.todayContributionCount != null" class="tw-text-xs">今日贡献：{{ page.summary.todayContributionCount }} 次</span>
        </div>

        <ContributorGrowthSummary v-if="page.summary.contributorGrowth" :growth="page.summary.contributorGrowth" :active="page.summary.isContributor" />

        <div>
          <div class="tw-mb-2 tw-text-xs tw-font-semibold tw-opacity-70">投稿账号与待审核申请</div>
          <div v-if="rows.length" class="tw-divide-y tw-divide-black/5">
            <div v-for="entry in rows" :key="entry.id" class="tw-flex tw-items-center tw-justify-between tw-gap-3 tw-py-2.5">
              <div class="tw-min-w-0">
                <div class="tw-text-sm tw-font-medium">{{ entry.label }}</div>
                <div v-if="entry.sub" class="tw-text-xs tw-opacity-60">{{ entry.sub }}</div>
              </div>
              <n-button size="small" secondary type="error" @click="emit('withdraw', entry.id)">撤回</n-button>
            </div>
          </div>
          <p v-else class="tw-py-3 tw-text-xs tw-opacity-60">暂无投稿记录</p>
        </div>

        <div v-if="page.rewards?.length">
          <div class="tw-mb-2 tw-text-xs tw-font-semibold tw-opacity-70">近期奖励发放记录</div>
          <div class="tw-divide-y tw-divide-black/5">
            <div v-for="r in page.rewards.slice(0, 10)" :key="`${r.credential_id}-${r.day_key}`" class="tw-flex tw-items-center tw-justify-between tw-py-2 tw-text-xs">
              <span>{{ r.day_key }} · {{ getSourceTagLabel(r.source) }} · 有效 {{ r.eligible_count }} 次</span>
              <span>+{{ r.amount }} 次（{{ rewardStatusLabels[r.status] ?? r.status }}）</span>
            </div>
          </div>
        </div>

        <div class="tw-flex tw-justify-end tw-gap-2">
          <n-button v-if="offset > 0" size="small" @click="emit('page', Math.max(0, offset - 100))">上一页</n-button>
          <n-button v-if="page.hasMore" size="small" @click="emit('page', offset + 100)">下一页</n-button>
        </div>
      </div>
      <p v-else-if="!busy" class="tw-py-4 tw-text-xs tw-opacity-60">暂无数据</p>
    </n-spin>
  </n-modal>
</template>

<script setup lang="ts">
import { getSourceDisplayName, getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";
import { computed } from "vue";
import ContributorGrowthSummary from "@/components/user/ContributorGrowthSummary.vue";
import { NButton, NModal, NSpin, NTag } from "naive-ui";

type PageData = Awaited<ReturnType<typeof window.electronAPI.listMyCookieContributions>>;
const props = defineProps<{ visible: boolean; busy: boolean; offset: number; page?: PageData }>();
const emit = defineEmits<{ (e: "update:show", v: boolean): void; (e: "withdraw", id: string): void; (e: "page", offset: number): void }>();

const rewardStatusLabels: Record<string, string> = {
  granted: "已发放",
  zero: "未达发放阈值",
  failed: "发放失败",
  skipped: "已跳过",
  pending: "待结算",
};
const formatNextCheck = (ts?: number | null) => ts ? `下次复检：${new Date(ts).toLocaleString("zh-CN", { hour12: false })}` : "";

const rows = computed(() => [
  ...(props.page?.list ?? [])
    .filter((r) => r.withdrawn_at == null)
    .map((r) => ({
      id: r.id,
      label: `${getSourceDisplayName(r.source)} · ${r.enabled ? "已启用" : "已停用"} · 今日 ${r.todayCount} 次`,
      sub: formatNextCheck(r.next_check_at),
    })),
  ...(props.page?.submissions ?? [])
    .filter((s) => s.decision === "pending")
    .map((s) => ({
      id: s.submissionId,
      label: `${getSourceDisplayName(s.source)} · 待审核`,
      sub: s.reason || "",
    })),
]);
</script>
