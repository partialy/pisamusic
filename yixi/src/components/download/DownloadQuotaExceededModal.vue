<template>
  <AppModal
    :show="show"
    :title="hardLimited ? '单日下载上限' : '下载配额不足'"
    :icon="AlertTriangle"
    :width="400"
    @update:show="emit('update:show', $event)" @after-leave="handleAfterLeave">
    <div class="quota-body">
      <p class="quota-lead">{{ hardLimited ? "本次下载超过单日上限，剩余下载次数不受影响。" : "下载配额不足，当前剩余：" }}</p>
      <ul class="quota-lines">
        <li v-for="(line, idx) in lines" :key="idx">{{ line }}</li>
      </ul>
      <p v-if="requiredCount > 1" class="quota-hint">本次请求下载 {{ requiredCount }} 首</p>
      <p v-if="isGuest" class="quota-guest-tip">
        当前为游客模式，登录账号即可获得更高下载配额与注册赠送次数。
      </p>
    </div>
    <template #footer>
      <n-button v-if="!isLocalMode && !hardLimited" round secondary @click="handleRedeem()">兑换码</n-button>
      <n-button
        v-if="!isLocalMode && !hardLimited"
        round
        secondary
        :loading="navigatingH5"
        @click="handleOpenH5Guide"
      >
        {{ isGuest ? "查看说明" : "提升配额" }}
      </n-button>
      <template v-if="isGuest">
        <n-button round @click="emit('update:show', false)">我知道了</n-button>
        <n-button round type="primary" @click="handleGoLogin">去登录</n-button>
      </template>
      <n-button v-else round type="primary" @click="emit('update:show', false)">我知道了</n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { NButton } from "naive-ui";
import { AlertTriangle } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import type { SongDownloadQuotaAcquireResult } from "@/types/download";
import { formatQuotaExceededLines } from "@/utils/downloadQuotaFormat";
import electronAPI from "@/utils/electron";

const props = defineProps<{
  show: boolean;
  result: SongDownloadQuotaAcquireResult | null;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
}>();

const router = useRouter();
const { openRedemptionDialog } = useRedemptionDialog();
let redeemPending = false;
function handleRedeem() {
  redeemPending = true;
  emit("update:show", false);
}
function handleAfterLeave() {
  if (!redeemPending) return;
  redeemPending = false;
  openRedemptionDialog();
}
const { openAccountLogin } = useAccountLoginDialog();
const isLocalMode = ref(false);
const navigatingH5 = ref(false);

watch(
  () => props.show,
  async (visible) => {
    if (!visible) return;
    try {
      const state = await electronAPI.getStartupServiceState?.();
      isLocalMode.value = Boolean(state?.localMode);
    } catch {
      isLocalMode.value = false;
    }
  },
  { immediate: true },
);

const hardLimited = computed(() => props.result?.reason === "DAILY_DOWNLOAD_LIMIT_EXCEEDED");
const lines = computed(() => {
  if (!props.result) return [];
  const {dailyHardLimit,deviceQuota} = props.result.quota;
  const deviceHard=deviceQuota?.dailyHardLimit;
  const hard = deviceHard && (deviceHard.remaining ?? Infinity) < (dailyHardLimit?.remaining ?? Infinity) ? deviceHard : dailyHardLimit ?? deviceHard;
  if (hardLimited.value && hard) return [`今日已下载：${hard.used} / ${hard.limit} 首`, `今日剩余：${hard.remaining ?? 0} 首（北京时间0点刷新）`];
  return formatQuotaExceededLines(props.result.quota);
});
const requiredCount = computed(() => props.result?.requiredCount ?? 0);
const isGuest = computed(() => {
  const quota = props.result?.quota;
  if (!quota) return false;
  return quota.isGuest === true || quota.subjectType === "device";
});

function handleGoLogin() {
  emit("update:show", false);
  openAccountLogin();
}

async function handleOpenH5Guide() {
  if (navigatingH5.value) return;
  navigatingH5.value = true;
  try {
    const routePath = isGuest.value ? "/quota-rules" : "/boost";
    const title = isGuest.value ? "下载配额说明" : "提升配额";
    const url = await electronAPI.resolveWebHostH5Url?.(routePath);
    if (!url) return;
    emit("update:show", false);
    await router.push({ path: "/web", query: { url, title } });
  } finally {
    navigatingH5.value = false;
  }
}
</script>

<style scoped lang="scss">
.quota-body {
  display: grid;
  gap: 10px;
  color: var(--text-primary);
}
.quota-lead {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
}
.quota-lines {
  margin: 0;
  padding-left: 18px;
  display: grid;
  gap: 6px;
  font-size: 13px;
  color: var(--text-secondary);
}
.quota-hint {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--text-muted);
}
.quota-guest-tip {
  margin: 4px 0 0;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--bg-secondary, rgba(148, 163, 184, 0.12));
  font-size: 12px;
  line-height: 1.5;
  color: var(--text-secondary);
}
</style>
