<template>
  <div class="cs-settings">
    <SettingSection
      title="自定义音源"
      description="自定义音源仅参与音频资源解析，不替换现有搜索、歌词、评论等功能。"
    >
      <template #actions>
        <n-tag size="small" :bordered="false" type="warning">服务宕机时依旧可播放</n-tag>
      </template>

      <SettingRow
        title="启用自定义音源"
        description="默认关闭；关闭后保留已导入音源与原配置，不删除已有脚本。"
      >
        <n-switch
          :value="store.registry.enabled"
          :loading="store.savingConfig"
          :disabled="store.savingConfig || store.loading"
          aria-label="启用自定义音源"
          @update:value="handleToggleEnabled"
        />
      </SettingRow>

      <SettingRow
        title="播放取链策略"
        description="按选择的优先级串行取链，服务宕机时依旧可播放。"
      >
        <n-select
          :value="store.registry.playbackMode"
          :options="modeSelectOptions"
          :disabled="store.savingConfig || store.loading"
          aria-label="播放取链策略"
          @update:value="handleModeChange"
        />
      </SettingRow>
      <SettingRow title="下载取链策略" description="服务宕机时依旧可播放，仅 Server 代理成功计次。">
        <n-select :value="store.registry.downloadMode ?? 'builtin'" :options="modeSelectOptions" :disabled="store.savingConfig || store.loading" aria-label="下载取链策略" @update:value="handleDownloadModeChange" />
      </SettingRow>
    </SettingSection>

    <SettingSection
      :title="`音源管理（${store.scripts.length}）`"
      :description="listDescription"
    >
      <template #actions>
        <div class="cs-header-actions">
          <n-button
            quaternary
            circle
            size="small"
            title="刷新列表"
            aria-label="刷新列表"
            :loading="store.loading"
            @click="store.load()"
          >
            <template #icon><RefreshCw :size="15" /></template>
          </n-button>
          <n-button
            type="primary"
            size="small"
            :disabled="store.previewLoading || store.confirming"
            @click="openNewImport"
          >
            <template #icon><Plus :size="15" /></template>
            导入音源
          </n-button>
        </div>
      </template>

      <CustomSourceList
        :scripts="store.scripts"
        :master-enabled="store.registry.enabled"
        :loading="store.loading"
        :load-error="store.loadError"
        :reordering="store.reordering"
        :is-script-busy="store.isScriptBusy"
        :get-script-busy-action="store.getScriptBusyAction"
        :get-test-result="store.getTestResult"
        @open-detail="openDetail"
        @toggle="handleScriptToggle"
        @reorder="handleReorder"
        @open-import="openNewImport"
        @retry="store.load()"
      />
    </SettingSection>

    <CustomSourceImportModal
      v-model:show="importModalVisible"
      :initial-method="importMethod"
      :lock-method="importMethodLocked"
      :update-target="importUpdateTarget"
      @after-leave="resetImportContext"
    />

    <CustomSourceDetailModal
      v-model:show="detailModalVisible"
      :record="selectedRecord"
      :busy="selectedRecord ? store.isScriptBusy(selectedRecord.id) : false"
      :busy-action="selectedRecord ? store.getScriptBusyAction(selectedRecord.id) : ''"
      :preview-busy="store.previewLoading || store.confirming"
      :test-result="selectedRecord ? store.getTestResult(selectedRecord) : null"
      @after-leave="handleDetailAfterLeave"
      @toggle="handleScriptToggle"
      @test="handleTest"
      @check-update="handleCheckUpdate"
      @update-file="handleUpdateFile"
      @update-url="handleUpdateUrl"
      @rollback="handleRollback"
      @view-code="handleViewCode"
      @export-script="handleExport"
      @delete-script="handleDelete"
    />

    <CustomSourceCodeModal
      v-model:show="codeModalVisible"
      :source-name="codeModalTitle"
      :code="codeModalContent"
      @after-leave="resetCodeModal"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { NButton, NSelect, NSwitch, NTag } from "naive-ui";
import { Plus, RefreshCw } from "lucide-vue-next";
import SettingSection from "@/components/setting/SettingSection.vue";
import SettingRow from "@/components/setting/SettingRow.vue";
import { useCustomSourceStore } from "@/store/customSourceStore";
import {
  PROVIDER_MODE_OPTIONS,
  type CustomSourceMode,
  type CustomSourceRecord,
} from "@/types/customSource";
import CustomSourceList from "./CustomSourceList.vue";
import CustomSourceImportModal from "./CustomSourceImportModal.vue";
import CustomSourceDetailModal from "./CustomSourceDetailModal.vue";
import CustomSourceCodeModal from "./CustomSourceCodeModal.vue";

const store = useCustomSourceStore();

const importModalVisible = ref(false);
const importMethod = ref<"file" | "url">("file");
const importMethodLocked = ref(false);
const importUpdateTarget = ref<CustomSourceRecord | null>(null);

const detailModalVisible = ref(false);
const selectedScriptId = ref<string | null>(null);
const pendingAfterDetailLeave = ref<(() => void) | null>(null);

const codeModalVisible = ref(false);
const codeModalTitle = ref("");
const codeModalContent = ref("");

let unsubscribe: (() => void) | null = null;

const modeSelectOptions = PROVIDER_MODE_OPTIONS.map((item) => ({
  label: item.label,
  value: item.value,
}));

const listDescription = computed(() => {
  if (store.scripts.length > 1) {
    return "支持多个音源同时启用，按优先级从上到下依次尝试，拖动调整顺序。";
  }
  return "支持多个音源同时启用；平台仅支持 KG / WY / QQ / KW / MG。";
});

const selectedRecord = computed(() =>
  selectedScriptId.value ? store.findScript(selectedScriptId.value) : null
);

onMounted(() => {
  unsubscribe = store.subscribe();
  void store.load();
});

onBeforeUnmount(() => {
  unsubscribe?.();
  unsubscribe = null;
  void store.cancelActivePreview();
});

async function handleToggleEnabled(enabled: boolean) {
  const ok = await store.configure(enabled, store.registry.playbackMode);
  if (ok) {
    window.$message?.success(enabled ? "已开启自定义音源配置（服务宕机时依旧可播放）" : "已关闭自定义音源");
  }
}

async function handleDownloadModeChange(mode:CustomSourceMode){await store.configure(store.registry.enabled,store.registry.playbackMode,mode);}
async function handleModeChange(mode: CustomSourceMode) {
  const ok = await store.configure(store.registry.enabled, mode);
  if (ok) {
    window.$message?.success("播放取链策略已保存");
  }
}

async function handleScriptToggle(id: string, enabled: boolean) {
  await store.setEnabled(id, enabled);
}

async function handleReorder(ids: string[]) {
  const ok = await store.reorder(ids);
  if (ok) window.$message?.success("优先级排序已保存");
}

function openNewImport() {
  importMethod.value = "file";
  importMethodLocked.value = false;
  importUpdateTarget.value = null;
  importModalVisible.value = true;
}

function resetImportContext() {
  importUpdateTarget.value = null;
  importMethodLocked.value = false;
}

function openDetail(record: CustomSourceRecord) {
  selectedScriptId.value = record.id;
  detailModalVisible.value = true;
}

function handleDetailAfterLeave() {
  const next = pendingAfterDetailLeave.value;
  pendingAfterDetailLeave.value = null;
  if (!next) {
    selectedScriptId.value = null;
    return;
  }
  next();
}

function switchFromDetail(action: () => void) {
  pendingAfterDetailLeave.value = action;
  detailModalVisible.value = false;
}

async function handleTest(record: CustomSourceRecord) {
  const result = await store.testSource(record);
  if (!result) return;
  if (result.ok) {
    window.$message?.success("隔离初始化与能力校验通过");
  } else {
    window.$message?.error(result.message);
  }
}

async function handleCheckUpdate(record: CustomSourceRecord) {
  const preview = await store.checkUpdate(record);
  if (!preview) return;
  switchFromDetail(() => {
    importMethod.value = "url";
    importMethodLocked.value = true;
    importUpdateTarget.value = record;
    importModalVisible.value = true;
  });
}

async function handleUpdateFile(record: CustomSourceRecord) {
  const preview = await store.previewFile(record);
  if (!preview) return;
  switchFromDetail(() => {
    importMethod.value = "file";
    importMethodLocked.value = true;
    importUpdateTarget.value = record;
    importModalVisible.value = true;
  });
}

function handleUpdateUrl(record: CustomSourceRecord) {
  switchFromDetail(() => {
    importMethod.value = "url";
    importMethodLocked.value = true;
    importUpdateTarget.value = record;
    importModalVisible.value = true;
  });
}

async function handleRollback(record: CustomSourceRecord) {
  const preview = await store.previewRollback(record);
  if (!preview) return;
  switchFromDetail(() => {
    importMethod.value = "file";
    importMethodLocked.value = true;
    importUpdateTarget.value = record;
    importModalVisible.value = true;
  });
}

async function handleViewCode(record: CustomSourceRecord) {
  const code = await store.readCode(record.id);
  if (code == null) return;
  switchFromDetail(() => {
    codeModalTitle.value = record.name || "未命名音源";
    codeModalContent.value = code;
    codeModalVisible.value = true;
  });
}

function resetCodeModal() {
  codeModalTitle.value = "";
  codeModalContent.value = "";
}

async function handleExport(record: CustomSourceRecord) {
  await store.exportSource(record.id);
}

function handleDelete(record: CustomSourceRecord) {
  window.$dialog?.warning({
    title: "删除自定义音源",
    content: `确定删除「${record.name || "未命名音源"}」吗？本地脚本文件将被移除，此操作不可撤销。`,
    positiveText: "确认删除",
    negativeText: "取消",
    onPositiveClick: async () => {
      const ok = await store.deleteSource(record.id);
      if (ok) {
        detailModalVisible.value = false;
        selectedScriptId.value = null;
      }
      return ok;
    },
  });
}
</script>

<style scoped lang="scss">
@use "../setting/settingLayout.scss";

.cs-settings {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

.cs-header-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
</style>
