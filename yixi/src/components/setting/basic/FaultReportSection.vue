<template>
  <SettingSection title="故障上报" description="上报 PC 主进程网络请求失败信息，帮助定位服务和音源连接问题。">
    <template #actions><span class="privacy-badge">已脱敏</span></template>

    <div v-if="loadError" class="load-error">
      <div>
        <strong>故障统计加载失败</strong>
        <p>{{ loadError }}</p>
      </div>
      <n-button secondary size="small" @click="loadStats">重试</n-button>
    </div>

    <template v-else>
      <div class="stats-grid" :class="{ loading }">
        <div v-for="item in statItems" :key="item.label" class="stat-item">
          <span>{{ item.label }}</span>
          <strong>{{ item.value }}</strong>
        </div>
      </div>

      <div class="report-meta">
        <div>
          <span>上报场景</span>
          <strong>PC 网络请求{{ (stats?.pendingTraceCount ?? 0) > 0 ? `（含待上报换源 ${stats?.pendingTraceCount} 条）` : "" }}</strong>
        </div>
        <div>
          <span>上次上报</span>
          <strong>{{ formatDateTime(stats?.lastReportedAt) }}</strong>
        </div>
      </div>

      <div class="report-action">
        <div class="privacy-note">
          <n-icon :component="LockKeyhole" />
          <p>
            仅上传经过脱敏的请求地址、参数、响应摘要和系统版本，不包含 Cookie、账号密码和本地文件。
          </p>
        </div>
        <n-button type="primary" :loading="submitting" :disabled="!canSubmit" @click="reportConfirmVisible=true">
          <template #icon>
            <n-icon :component="CloudUpload" />
          </template>
          {{ submitText }}
        </n-button>
      </div>
    </template>
  </SettingSection>
  <AppConfirmDialog
    v-model:show="reportConfirmVisible"
    content="将上报当前待处理的脱敏故障信息，单次最多 300 条。是否继续？"
    confirm-text="确认上报"
    cancel-text="取消"
    confirm-type="primary"
    @confirm="submitReport"
  />
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import SettingSection from "../SettingSection.vue";
import AppConfirmDialog from "@/components/common/AppConfirmDialog.vue";
import { computed, onMounted, onUnmounted, ref } from "vue";
import { NButton, NIcon } from "naive-ui";
import { CloudUpload, LockKeyhole } from "lucide-vue-next";
import electronAPI from "@/utils/electron";

defineOptions({ name: "FaultReportSection" });

const loggedIn=ref(false);
let accountCleanup:(()=>void)|undefined;
const loading = ref(false);
const submitting = ref(false);
const reportConfirmVisible = ref(false);
const loadError = ref("");
type FaultReportStats = Awaited<ReturnType<typeof window.electronAPI.getFaultReportStats>>;
const stats = ref<FaultReportStats | null>(null);

const statItems = computed(() => [
  { label: "累计错误", value: loading.value ? "..." : String(stats.value?.totalCount ?? 0) },
  { label: "最近 7 天", value: loading.value ? "..." : String(stats.value?.recentSevenDaysCount ?? 0) },
  { label: "待上报", value: loading.value ? "..." : String(stats.value?.pendingCount ?? 0) },
  { label: "最近错误", value: loading.value ? "..." : formatDateTime(stats.value?.latestOccurredAt, true) },
]);

const canSubmit = computed(
  () =>
    loggedIn.value && !loading.value &&
    !submitting.value &&
    ((stats.value?.pendingCount ?? 0) + (stats.value?.pendingTraceCount ?? 0)) > 0,
);
const submitText = computed(() => {
  if (submitting.value) return "正在上报";
  const count = stats.value?.pendingCount ?? 0;
  const traceCount = stats.value?.pendingTraceCount ?? 0;
  if (count > 0 && traceCount > 0) {
    return `立即上报（${Math.min(count, 300)} + 换源 ${traceCount}）`;
  }
  if (count > 0) return `立即上报（${Math.min(count, 300)}）`;
  if (traceCount > 0) return `上报换源日志（${traceCount}）`;
  return "暂无待上报信息";
});

onMounted(()=>{void loadStats();accountCleanup=electronAPI.onAccountIdentityChanged?.(()=>{loggedIn.value=false;void loadStats();});});
onUnmounted(()=>accountCleanup?.());

async function loadStats() {
  loading.value = true;
  loadError.value = "";
  try {
    const [report,diagnostic]=await Promise.all([electronAPI.getFaultReportStats(),electronAPI.getClientLogStats()]);stats.value=report;loggedIn.value=diagnostic.loggedIn;
  } catch (error) {
    loadError.value = getUserErrorMessage(error);
  } finally {
    loading.value = false;
  }
}

async function submitReport() {
  if (!canSubmit.value) return;
  submitting.value = true;
  try {
    const result = await electronAPI.submitPendingFaultReport();
    const traceCount = result.uploadedTraceCount ?? 0;
    const summaryParts: string[] = [];
    if (result.receivedCount > 0) summaryParts.push(`${result.receivedCount} 条故障信息`);
    if (traceCount > 0) summaryParts.push(`${traceCount} 条换源日志`);
    const summaryText = summaryParts.length > 0 ? summaryParts.join("、") : "待上报记录";
    window.$notification?.success({
      title: "上报成功",
      content: result.remainingCount > 0
        ? `本批已处理 ${summaryText}，仍有 ${result.remainingCount} 条故障待上报`
        : `已处理 ${summaryText}`,
      duration: 2600,
    });
    await loadStats();
  } catch (error) {
    window.$message.error(getUserErrorMessage(error));
  } finally {
    submitting.value = false;
  }
}

function formatDateTime(value?: number | null, compact = false) {
  if (!value) return "从未";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "-";
  return date.toLocaleString("zh-CN", compact
    ? { month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false }
    : { hour12: false });
}

</script>

<style lang="scss" scoped>
@use "../settingLayout.scss";
.report-action, .privacy-note, .load-error { display: flex; align-items: center; }
.report-action, .load-error { justify-content: space-between; gap: 20px; flex-wrap: wrap; }
.load-error p { margin-top: 5px; color: var(--text-secondary); font-size: 12px; }
.privacy-badge {
  flex-shrink: 0;
  padding: 4px 9px;
  border-radius: 999px;
  color: var(--color-primary);
  background: var(--surface-input);
  font-size: 11px;
  font-weight: 700;
}

.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  transition: opacity 0.18s ease;

  &.loading {
    opacity: 0.6;
  }
}

.stat-item,
.report-meta > div {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.stat-item {
  min-width: 0;
  padding: 13px 14px;
  border-radius: var(--radius-control);
  background: var(--surface-control-hover);

  span,
  strong {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  span {
    color: var(--text-secondary);
    font-size: 11px;
  }

  strong {
    color: var(--text-primary);
    font-size: 17px;
    font-weight: 680;
  }
}

.report-meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-top: 10px;
  padding: 12px 14px;
  border-top: 1px solid var(--border-subtle);
  border-bottom: 1px solid var(--border-subtle);

  span {
    color: var(--text-secondary);
    font-size: 11px;
  }

  strong {
    color: var(--text-primary);
    font-size: 13px;
    font-weight: 600;
  }
}

.report-action {
  margin-top: 16px;
}

.privacy-note {
  min-width: 0;
  max-width: 680px;
  align-items: flex-start;
  gap: 8px;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.55;

  .n-icon {
    flex: 0 0 auto;
    margin-top: 2px;
    color: var(--color-primary);
  }
}

.load-error {
  margin-top: 18px;
  padding: 14px;
  border-radius: var(--radius-control);
  color: var(--text-primary);
  background: var(--surface-input);
}

@media (max-width: 900px) {
  .stats-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .report-action {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
