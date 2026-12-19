<template>
  <AppModal
    :show="show"
    :title="modalTitle"
    :icon="modalIcon"
    :width="520"
    :close-disabled="busy"
    @update:show="handleCloseRequest"
    @after-leave="handleAfterLeave"
  >
    <template v-if="!activePreview">
      <div class="cs-import-body">
        <AppSegmentedControl
          v-if="!lockMethod"
          v-model="method"
          label="导入方式"
          block
          :options="methodOptions"
        />

        <div v-if="method === 'file'" class="cs-import-pane">
          <div class="cs-file-card">
            <FileCode2 :size="26" class="cs-file-icon" aria-hidden="true" />
            <div class="cs-file-title">
              {{ updateTarget ? `选择本地 JS 文件以更新「${updateTarget.name || "未命名音源"}」` : "选择本地 JS 音源脚本" }}
            </div>
            <div class="cs-file-hint">仅支持 UTF-8 编码的 .js 文件，最大 5 MB；预览阶段不会执行脚本。</div>
            <n-button type="primary" :loading="previewLoading" :disabled="busy" @click="handlePickFile">
              <template #icon><FolderOpen :size="15" /></template>
              选择 JS 文件
            </n-button>
          </div>
        </div>

        <div v-else class="cs-import-pane">
          <div class="cs-field-label">HTTPS 脚本地址</div>
          <n-input
            v-model:value="urlInput"
            placeholder="请输入以 https:// 开头的脚本地址"
            clearable
            :disabled="busy"
            @keydown.enter="handleFetchUrl"
          />
          <div v-if="urlError" class="cs-field-error">{{ urlError }}</div>
          <div class="cs-field-hint">仅允许 HTTPS 地址，不附加登录凭据并自动拦截内网地址；预览阶段不会执行脚本。</div>
        </div>
      </div>
    </template>

    <template v-if="activePreview">
      <div class="cs-preview-body">
        <div class="cs-preview-grid">
          <div class="cs-preview-cell">
            <span>名称</span>
            <strong>{{ activePreview.preview.metadata.name || "未命名音源" }}</strong>
          </div>
          <div class="cs-preview-cell">
            <span>版本</span>
            <strong>{{ activePreview.preview.metadata.version || "-" }}</strong>
          </div>
          <div v-if="activePreview.preview.metadata.author" class="cs-preview-cell">
            <span>作者</span>
            <strong>{{ activePreview.preview.metadata.author }}</strong>
          </div>
          <div class="cs-preview-cell">
            <span>文件大小</span>
            <strong>{{ formatScriptBytes(activePreview.preview.bytes) }}</strong>
          </div>
          <div v-if="activePreview.sourceUrl" class="cs-preview-cell is-wide">
            <span>导入地址</span>
            <strong class="cs-mono">{{ activePreview.sourceUrl }}</strong>
          </div>
          <div class="cs-preview-cell is-wide">
            <span>SHA-256</span>
            <strong class="cs-mono">{{ activePreview.preview.sha256 }}</strong>
          </div>
          <div v-if="activePreview.preview.metadata.description" class="cs-preview-cell is-wide">
            <span>描述</span>
            <p class="cs-preview-desc">{{ activePreview.preview.metadata.description }}</p>
          </div>
        </div>

        <div class="cs-risk-box">
          <ShieldAlert :size="17" class="cs-risk-icon" aria-hidden="true" />
          <div class="cs-risk-text">
            <strong>第三方脚本安全提示</strong>
            <p>
              仅导入可信来源脚本；脚本可能在网络请求中向第三方发送歌曲信息。预览阶段未执行任何代码，点击确认后将进入隔离初始化与能力校验。
              <template v-if="isNewImport">新导入音源默认保持停用。</template>
            </p>
          </div>
        </div>
      </div>
    </template>

    <template #footer>
      <template v-if="!activePreview">
        <n-button secondary :disabled="busy" @click="handleCloseRequest(false)">
          <template #icon><X :size="15" /></template>
          取消
        </n-button>
        <n-button
          v-if="method === 'url'"
          type="primary"
          :loading="previewLoading"
          :disabled="busy || !urlInput.trim()"
          @click="handleFetchUrl"
        >
          <template #icon><Link2 :size="15" /></template>
          获取并预览
        </n-button>
      </template>

      <template v-if="activePreview">
        <n-button secondary :disabled="confirming" @click="handleCancelPreview">
          <template #icon><X :size="15" /></template>
          取消
        </n-button>
        <n-button type="primary" :loading="confirming" :disabled="confirming" @click="handleConfirm">
          <template #icon><Check :size="15" /></template>
          {{ confirmButtonText }}
        </n-button>
      </template>
    </template>
  </AppModal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { NButton, NInput } from "naive-ui";
import { Check, FileCode2, FolderOpen, Globe, Link2, RotateCcw, ShieldAlert, X } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import { useCustomSourceStore } from "@/store/customSourceStore";
import {
  formatScriptBytes,
  validateHttpsScriptUrl,
  type CustomSourceRecord,
} from "@/types/customSource";

const props = withDefaults(
  defineProps<{
    show: boolean;
    initialMethod?: "file" | "url";
    lockMethod?: boolean;
    updateTarget?: CustomSourceRecord | null;
  }>(),
  {
    initialMethod: "file",
    lockMethod: false,
    updateTarget: null,
  }
);

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
  (event: "confirmed", record: CustomSourceRecord): void;
  (event: "afterLeave"): void;
}>();

const store = useCustomSourceStore();
const method = ref<"file" | "url">(props.initialMethod);
const urlInput = ref("");
const urlError = ref("");

const methodOptions = [
  { value: "file" as const, label: "本地 JS 文件", icon: FolderOpen },
  { value: "url" as const, label: "HTTPS 链接", icon: Globe },
];

const activePreview = computed(() => store.activePreview);
const previewLoading = computed(() => store.previewLoading);
const confirming = computed(() => store.confirming);
const busy = computed(() => store.previewLoading || confirming.value);
const isNewImport = computed(
  () => activePreview.value?.intent === "import_file" || activePreview.value?.intent === "import_url"
);

const modalIcon = computed(() => {
  if (activePreview.value?.intent === "rollback") return RotateCcw;
  return method.value === "url" ? Globe : FileCode2;
});

const modalTitle = computed(() => {
  const intent = activePreview.value?.intent;
  if (intent === "rollback") return "确认回滚上一版本";
  if (intent === "check_update") return "发现可更新版本";
  if (intent === "update_file" || intent === "update_url") return "确认更新音源";
  if (props.updateTarget) return method.value === "url" ? "HTTPS 链接更新" : "本地文件更新";
  return activePreview.value ? "确认导入音源" : "导入自定义音源";
});

const confirmButtonText = computed(() => {
  const intent = activePreview.value?.intent;
  if (intent === "rollback") return "确认回滚";
  if (intent === "check_update" || intent === "update_file" || intent === "update_url") {
    return "确认更新";
  }
  return "确认导入";
});

watch(
  () => props.show,
  (visible) => {
    if (!visible) return;
    method.value = props.initialMethod;
    urlInput.value = props.updateTarget?.importUrl ?? "";
    urlError.value = "";
  }
);

watch(urlInput, () => {
  if (urlError.value) urlError.value = "";
});

async function handlePickFile() {
  await store.previewFile(props.updateTarget);
}

async function handleFetchUrl() {
  const error = validateHttpsScriptUrl(urlInput.value);
  if (error) {
    urlError.value = error;
    return;
  }
  urlError.value = "";
  await store.previewUrl(urlInput.value, props.updateTarget);
}

async function handleConfirm() {
  const intent = activePreview.value?.intent;
  const record = await store.confirmActivePreview();
  if (!record) return;
  const message =
    intent === "rollback"
      ? "已回滚至上一版本"
      : intent === "check_update" || intent === "update_file" || intent === "update_url"
        ? "音源更新完成"
        : "音源已导入（默认停用）";
  window.$message?.success(message);
  emit("confirmed", record);
  emit("update:show", false);
}

async function handleCancelPreview() {
  await store.cancelActivePreview();
  emit("update:show", false);
}

function handleCloseRequest(nextShow: boolean) {
  if (nextShow || busy.value) return;
  void store.cancelActivePreview();
  emit("update:show", false);
}

function handleAfterLeave() {
  urlError.value = "";
  emit("afterLeave");
}
</script>

<style scoped lang="scss">
.cs-import-body,
.cs-preview-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.cs-import-pane {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cs-file-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 10px;
  padding: 24px 18px;
  border-radius: var(--radius-control);
  border: 1px dashed var(--border-strong);
  background: var(--surface-input);
}

.cs-file-icon {
  color: var(--text-accent);
}

.cs-file-title {
  color: var(--text-primary);
  font-size: 14px;
  font-weight: 600;
}

.cs-file-hint,
.cs-field-hint {
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.55;
}

.cs-field-label {
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 600;
}

.cs-field-error {
  color: #ef4444;
  font-size: 12px;
}

.cs-preview-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
}

.cs-preview-cell {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.cs-preview-cell.is-wide {
  grid-column: 1 / -1;
}

.cs-preview-cell span {
  color: var(--text-secondary);
  font-size: 12px;
}

.cs-preview-cell strong {
  color: var(--text-primary);
  font-size: 13px;
  font-weight: 600;
  word-break: break-word;
}

.cs-mono {
  font-family: Consolas, "Cascadia Mono", monospace;
  font-size: 12px;
  word-break: break-all;
}

.cs-preview-desc {
  margin: 0;
  color: var(--text-primary);
  font-size: 13px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
}

.cs-risk-box {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  border: 1px solid rgba(245, 158, 11, 0.35);
  background: rgba(245, 158, 11, 0.08);
}

.cs-risk-icon {
  color: #d97706;
  flex-shrink: 0;
  margin-top: 2px;
}

.cs-risk-text {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.cs-risk-text strong {
  color: var(--text-primary);
  font-size: 13px;
}

.cs-risk-text p {
  margin: 0;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.55;
}
</style>
