<template>
  <AppModal
    :show="show"
    :title="record?.name || '音源详情'"
    :icon="Plug"
    :width="580"
    :close-disabled="busy"
    :mask-closable="true"
    @update:show="(val) => emit('update:show', val)"
    @after-leave="emit('afterLeave')"
  >
    <div v-if="record" class="cs-detail">
      <div class="cs-detail-top">
        <div class="cs-detail-badges">
          <n-tag size="small" :bordered="false" :type="record.enabled ? 'success' : 'default'">
            {{ record.enabled ? "已启用" : "已停用" }}
          </n-tag>
          <n-tag size="small" :bordered="false">优先级 #{{ record.priority + 1 }}</n-tag>
          <n-tag v-if="record.version" size="small" :bordered="false">v{{ record.version }}</n-tag>
          <span v-if="record.author" class="cs-detail-author">{{ record.author }}</span>
        </div>
        <n-switch
          :value="record.enabled"
          :loading="busyAction === 'toggle'"
          :disabled="busy"
          @update:value="handleToggle"
        />
      </div>

      <p v-if="record.description" class="cs-detail-desc">{{ record.description }}</p>

      <div class="cs-block">
        <div class="cs-block-title">支持平台与音质</div>
        <div class="cs-cap-list">
          <div v-for="cap in sortedCapabilities" :key="cap.source" class="cs-cap-row">
            <n-tag size="tiny" class="cs-platform-tag" :color="platformColor(cap.source)">
              {{ getCustomSourcePlatformLabel(cap.source) }}
            </n-tag>
            <div class="cs-cap-qualities">
              <span v-for="q in cap.qualities" :key="q" class="cs-quality-pill">
                {{ getCustomSourceQualityLabel(q, true) }}
              </span>
            </div>
          </div>
        </div>
      </div>

      <div class="cs-meta-grid">
        <div class="cs-meta-cell">
          <span>导入时间</span>
          <strong>{{ formatCustomSourceTime(record.importedAt) }}</strong>
        </div>
        <div class="cs-meta-cell">
          <span>更新时间</span>
          <strong>{{ formatCustomSourceTime(record.updatedAt) }}</strong>
        </div>
        <div v-if="record.importUrl" class="cs-meta-cell is-wide">
          <div class="cs-meta-head">
            <span>导入地址</span>
            <button type="button" class="cs-copy-link" @click="copyText(record.importUrl, '导入地址')">
              <Copy :size="12" aria-hidden="true" />
              复制
            </button>
          </div>
          <strong class="cs-mono">{{ record.importUrl }}</strong>
        </div>
        <div class="cs-meta-cell is-wide">
          <div class="cs-meta-head">
            <span>SHA-256</span>
            <button type="button" class="cs-copy-link" @click="copyText(record.sha256, 'SHA-256')">
              <Copy :size="12" aria-hidden="true" />
              复制
            </button>
          </div>
          <strong class="cs-mono">{{ record.sha256 }}</strong>
        </div>
      </div>

      <div v-if="testResult" class="cs-test-card" :class="testResult.ok ? 'is-ok' : 'is-fail'">
        <div class="cs-test-head">
          <CheckCircle2 v-if="testResult.ok" :size="16" aria-hidden="true" />
          <XCircle v-else :size="16" aria-hidden="true" />
          <strong>{{ testResult.ok ? "隔离初始化与能力验证通过" : "隔离初始化验证失败" }}</strong>
          <span class="cs-test-time">{{ formatCustomSourceTime(testResult.testedAt) }}</span>
        </div>
        <p>{{ testResult.message }}</p>
      </div>

      <div class="cs-ops">
        <n-button secondary size="small" :loading="busyAction === 'test'" :disabled="busy" @click="emit('test', record)">
          <template #icon><FlaskConical :size="14" /></template>
          测试音源
        </n-button>
        <n-button
          v-if="record.importUrl"
          secondary
          size="small"
          :loading="previewBusy"
          :disabled="busy || previewBusy"
          @click="emit('checkUpdate', record)"
        >
          <template #icon><RefreshCw :size="14" /></template>
          检查更新
        </n-button>
        <n-button
          secondary
          size="small"
          :disabled="busy || previewBusy"
          @click="emit('updateFile', record)"
        >
          <template #icon><FolderUp :size="14" /></template>
          本地文件更新
        </n-button>
        <n-button
          secondary
          size="small"
          :disabled="busy || previewBusy"
          @click="emit('updateUrl', record)"
        >
          <template #icon><Globe :size="14" /></template>
          HTTPS 更新
        </n-button>
        <n-button
          v-if="record.previousSha256"
          secondary
          size="small"
          :disabled="busy || previewBusy"
          @click="emit('rollback', record)"
        >
          <template #icon><RotateCcw :size="14" /></template>
          回滚上一版本
        </n-button>
        <n-button
          secondary
          size="small"
          :loading="busyAction === 'code'"
          :disabled="busy"
          @click="emit('viewCode', record)"
        >
          <template #icon><FileCode2 :size="14" /></template>
          查看源码
        </n-button>
        <n-button
          secondary
          size="small"
          :loading="busyAction === 'export'"
          :disabled="busy"
          @click="emit('exportScript', record)"
        >
          <template #icon><Download :size="14" /></template>
          导出脚本
        </n-button>
        <n-button
          type="error"
          secondary
          size="small"
          :loading="busyAction === 'delete'"
          :disabled="busy"
          @click="emit('deleteScript', record)"
        >
          <template #icon><Trash2 :size="14" /></template>
          删除音源
        </n-button>
      </div>
    </div>

    <template #footer>
      <n-button secondary :disabled="busy" @click="emit('update:show', false)">
        <template #icon><X :size="15" /></template>
        关闭
      </n-button>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed } from "vue";
import { NButton, NSwitch, NTag } from "naive-ui";
import {
  CheckCircle2,
  Copy,
  Download,
  FileCode2,
  FlaskConical,
  FolderUp,
  Globe,
  Plug,
  RefreshCw,
  RotateCcw,
  Trash2,
  X,
  XCircle,
} from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import {
  formatCustomSourceTime,
  getCustomSourcePlatformColor,
  getCustomSourcePlatformLabel,
  getCustomSourceQualityLabel,
  sortCapabilities,
  type CustomSourceRecord,
  type CustomSourceTestResult,
} from "@/types/customSource";

const props = defineProps<{
  show: boolean;
  record: CustomSourceRecord | null;
  busy: boolean;
  busyAction: string;
  previewBusy: boolean;
  testResult: CustomSourceTestResult | null;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
  (event: "afterLeave"): void;
  (event: "toggle", id: string, enabled: boolean): void;
  (event: "test", record: CustomSourceRecord): void;
  (event: "checkUpdate", record: CustomSourceRecord): void;
  (event: "updateFile", record: CustomSourceRecord): void;
  (event: "updateUrl", record: CustomSourceRecord): void;
  (event: "rollback", record: CustomSourceRecord): void;
  (event: "viewCode", record: CustomSourceRecord): void;
  (event: "exportScript", record: CustomSourceRecord): void;
  (event: "deleteScript", record: CustomSourceRecord): void;
}>();

function handleToggle(value: boolean) {
  if (props.record) emit("toggle", props.record.id, value);
}

const sortedCapabilities = computed(() =>
  props.record ? sortCapabilities(props.record.capabilities) : []
);

function platformColor(source: string) {
  const color = getCustomSourcePlatformColor(source);
  return { textColor: color, borderColor: color, color: "transparent" };
}

async function copyText(value: string, label: string) {
  try {
    await navigator.clipboard.writeText(value);
    window.$message?.success(`${label}已复制`);
  } catch {
    window.$message?.error("复制失败");
  }
}
</script>

<style scoped lang="scss">
.cs-detail {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.cs-detail-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.cs-detail-badges {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.cs-detail-author {
  color: var(--text-secondary);
  font-size: 12.5px;
}

.cs-detail-desc {
  margin: 0;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
}

.cs-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cs-block-title {
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
}

.cs-cap-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
}

.cs-cap-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.cs-platform-tag {
  border-radius: 4px;
  font-weight: 700;
  min-width: 34px;
  justify-content: center;
}

.cs-cap-qualities {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.cs-quality-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 7px;
  border-radius: 4px;
  font-size: 11.5px;
  color: var(--text-secondary);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.cs-meta-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
}

.cs-meta-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.cs-meta-cell.is-wide {
  grid-column: 1 / -1;
}

.cs-meta-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.cs-meta-cell span {
  color: var(--text-secondary);
  font-size: 12px;
}

.cs-meta-cell strong {
  color: var(--text-primary);
  font-size: 12.5px;
  font-weight: 600;
}

.cs-mono {
  font-family: Consolas, "Cascadia Mono", monospace;
  font-size: 12px;
  word-break: break-all;
}

.cs-copy-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  padding: 2px 6px;
  border-radius: 6px;
  background: transparent;
  color: var(--text-accent);
  font-size: 11.5px;
  cursor: pointer;
  transition: background-color 160ms ease;
}

.cs-copy-link:hover {
  background: var(--surface-control-hover);
}

.cs-test-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  font-size: 12px;
}

.cs-test-card.is-ok {
  border: 1px solid rgba(34, 197, 94, 0.35);
  background: rgba(34, 197, 94, 0.08);
  color: var(--text-primary);
}

.cs-test-card.is-fail {
  border: 1px solid rgba(239, 68, 68, 0.35);
  background: rgba(239, 68, 68, 0.08);
  color: var(--text-primary);
}

.cs-test-head {
  display: flex;
  align-items: center;
  gap: 6px;
}

.cs-test-time {
  margin-left: auto;
  color: var(--text-tertiary);
  font-size: 11.5px;
}

.cs-test-card p {
  margin: 0;
  color: var(--text-secondary);
  line-height: 1.5;
}

.cs-ops {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
</style>
