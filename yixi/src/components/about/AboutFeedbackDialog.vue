<template>
  <n-modal
    :show="show"
    preset="card"
    title="意见反馈"
    class="about-feedback-dialog"
    :mask-closable="false"
    @update:show="handleVisibleChange">
    <template #header-extra>
      <n-button quaternary size="small" @click="openHistory">反馈记录</n-button>
    </template>
    <div class="feedback-form">
      <div class="form-field">
        <div class="field-inline">
          <span>反馈类型</span>
          <n-select
            v-model:value="feedbackType"
            :options="typeOptions"
            placeholder="请选择反馈类型"
            class="field-inline-control" />
        </div>
        <small v-if="typeHint" class="type-hint">{{ typeHint }}</small>
      </div>

      <label class="form-field">
        <span>问题描述</span>
        <n-input
          v-model:value="description"
          type="textarea"
          :autosize="{ minRows: 5, maxRows: 8 }"
          :maxlength="config.maxDescriptionLength"
          show-count
          placeholder="请详细描述遇到的问题或建议"
        />
      </label>

      <div class="form-field">
        <span>图片 <small>选填，最多 {{ config.maxImages }} 张，单张压缩后不超过 {{ maxImageText }}（点击缩略图可再编辑）</small></span>
        <div class="image-list">
          <div v-for="item in images" :key="item.id" class="image-item">
            <img :src="item.previewUrl" :alt="item.file.name" style="cursor: pointer" title="点击编辑图片" @click="editExistingImage(item.id)" />
            <button type="button" aria-label="移除图片" @click="removeImage(item.id)">×</button>
          </div>
          <button v-if="images.length < config.maxImages" type="button" class="pick-image" @click="pickImages">
            <span>+</span>
            上传
          </button>
        </div>
        <input
          ref="fileInput"
          class="file-input"
          type="file"
          accept="image/jpeg,image/png,image/webp"
          multiple
          @change="handleFileChange"
        />
      </div>

      <label class="form-field">
        <span>备注 <small>选填</small></span>
        <n-input
          v-model:value="remark"
          type="textarea"
          :autosize="{ minRows: 2, maxRows: 4 }"
          maxlength="500"
          show-count
          placeholder="可选备注其他信息"
        />
      </label>

      <n-checkbox v-model:checked="includeDiagnosticLogs">同时上报最多 30 条脱敏诊断日志（选填，不包含搜索词、凭据及文件路径）</n-checkbox>
      <div class="dialog-actions">
        <n-button :disabled="submitting" @click="emit('update:show', false)">取消</n-button>
        <n-button type="primary" :loading="submitting" @click="submit">提交反馈</n-button>
      </div>
    </div>
  </n-modal>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { NButton, NCheckbox, NInput, NModal, NSelect, type SelectOption } from "naive-ui";
import { useFeedbackHistoryDialog } from "@/composables/useFeedbackHistoryDialog";
import { useFeedbackLoginGate } from "@/composables/useFeedbackLoginGate";
import { openImageEditor } from "@/components/imageEditor/useImageEditor";
import { formatFileSize } from "@/utils/formatFileSize";
import electronAPI from "@/utils/electron";

defineOptions({ name: "AboutFeedbackDialog" });

type FeedbackImagePayloadValue = {
  name: string;
  type: string;
  size: number;
  data: ArrayBuffer;
};

type FeedbackImageItem = {
  id: string;
  file: File;
  previewUrl: string;
};

type FeedbackFormConfig = Awaited<ReturnType<ElectronIpc["getFeedbackFormConfig"]>>;

const DEFAULT_CONFIG: FeedbackFormConfig = {
  types: [
    { value: "bug", label: "功能异常", hint: "播放中断、崩溃、卡顿等问题，请尽量说明出现场景" },
    { value: "suggestion", label: "功能建议", hint: "希望新增或改进的功能，欢迎描述使用场景" },
    { value: "account", label: "账号问题", hint: "登录、同步、会员权限等账号相关问题" },
    { value: "other", label: "其他问题", hint: "以上都不符合时选择，请尽量描述清楚" },
  ],
  maxDescriptionLength: 500,
  maxImageBytes: 5 * 1024 * 1024,
  maxImages: 3,
};

const props = withDefaults(
  defineProps<{
    show: boolean;
    appVersion: string;
    initialType?: string;
  }>(),
  {
    initialType: "bug",
  },
);

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
}>();

const { openFeedbackHistory } = useFeedbackHistoryDialog();
const { requireLogin } = useFeedbackLoginGate();

const allowedTypes = new Set(["image/jpeg", "image/png", "image/webp"]);

const config = ref<FeedbackFormConfig>(DEFAULT_CONFIG);
const feedbackType = ref<string>(props.initialType);
const description = ref("");
const remark = ref("");
const images = ref<FeedbackImageItem[]>([]);
const submitting = ref(false);
const includeDiagnosticLogs=ref(false);
const fileInput = ref<HTMLInputElement | null>(null);

const typeOptions = computed<SelectOption[]>(() =>
  config.value.types.map((item) => ({ label: item.label, value: item.value })),
);

const typeHint = computed(
  () => config.value.types.find((item) => item.value === feedbackType.value)?.hint?.trim() || "",
);

const maxImageText = computed(() => formatFileSize(Math.min(config.value.maxImageBytes, 1024 * 1024)));

watch(
  () => props.show,
  async (visible) => {
    if (!visible) return;
    feedbackType.value = props.initialType;
    await refreshConfig();
  },
);

async function refreshConfig() {
  try {
    const remote = await electronAPI.getFeedbackFormConfig();
    if (remote?.types?.length) {
      config.value = remote;
    }
    if (!config.value.types.some((item) => item.value === feedbackType.value)) {
      feedbackType.value = config.value.types[0]?.value ?? "bug";
    }
  } catch {
    // 配置读取失败时使用内置默认值
  }
}

function openHistory() {
  requireLogin(() => openFeedbackHistory());
}

function handleVisibleChange(value: boolean) {
  if (submitting.value) return;
  emit("update:show", value);
}

function pickImages() {
  fileInput.value?.click();
}

async function handleFileChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const selected = Array.from(input.files ?? []);
  input.value = "";
  if (!selected.length) return;

  const remain = Math.max(0, config.value.maxImages - images.value.length);
  if (remain <= 0) {
    window.$message?.warning(`最多只能上传 ${config.value.maxImages} 张图片`);
    return;
  }

  const validFiles: File[] = [];
  for (const file of selected) {
    if (validFiles.length >= remain) {
      window.$message?.warning(`最多只能上传 ${config.value.maxImages} 张图片`);
      break;
    }
    if (!allowedTypes.has(file.type)) {
      window.$message?.warning(`${file.name} 格式不支持`);
      continue;
    }
    if (file.size > 32 * 1024 * 1024) {
      window.$message?.warning(`${file.name} 原图超过 32 MiB`);
      continue;
    }
    validFiles.push(file);
  }
  if (!validFiles.length) return;

  const edited = await openImageEditor({
    files: validFiles,
    maxCount: remain,
    allowAdd: remain > 1,
    allowOriginalToggle: false,
    confirmText: "添加",
    accept: "image/jpeg,image/png,image/webp",
  });
  if (!edited?.items.length) return;

  const next: FeedbackImageItem[] = [];
  for (const item of edited.items) {
    if (images.value.length + next.length >= config.value.maxImages) break;
    next.push({
      id: `${item.file.name}-${item.file.size}-${item.file.lastModified}-${crypto.randomUUID()}`,
      file: item.file,
      previewUrl: URL.createObjectURL(item.file),
    });
  }
  images.value = [...images.value, ...next];
}

async function editExistingImage(id: string) {
  const idx = images.value.findIndex((image) => image.id === id);
  if (idx < 0) return;
  const target = images.value[idx];
  const edited = await openImageEditor({
    files: [target.file],
    maxCount: 1,
    allowAdd: false,
    allowOriginalToggle: false,
    confirmText: "保存",
    accept: "image/jpeg,image/png,image/webp",
  });
  const nextFile = edited?.items[0]?.file;
  if (!nextFile) return;
  URL.revokeObjectURL(target.previewUrl);
  const copy = [...images.value];
  copy[idx] = {
    id: `${nextFile.name}-${nextFile.size}-${nextFile.lastModified}-${crypto.randomUUID()}`,
    file: nextFile,
    previewUrl: URL.createObjectURL(nextFile),
  };
  images.value = copy;
}

function removeImage(id: string) {
  const item = images.value.find((image) => image.id === id);
  if (item) URL.revokeObjectURL(item.previewUrl);
  images.value = images.value.filter((image) => image.id !== id);
}

function submit() {
  requireLogin(() => {
    void doSubmit();
  });
}

async function doSubmit() {
  const text = description.value.trim();
  if (!text) {
    window.$message?.warning("请填写问题描述");
    return;
  }
  if (text.length > config.value.maxDescriptionLength) {
    window.$message?.warning(`问题描述不能超过 ${config.value.maxDescriptionLength} 字`);
    return;
  }
  if (remark.value.trim().length > 500) {
    window.$message?.warning("备注不能超过 500 字");
    return;
  }
  if (!feedbackType.value) {
    window.$message?.warning("请选择反馈类型");
    return;
  }
  submitting.value = true;
  try {
    const result=await electronAPI.submitFeedback({
      includeDiagnosticLogs:includeDiagnosticLogs.value,
      feedback_type: feedbackType.value,
      description: text,
      remark: remark.value.trim() || undefined,
      device: buildDeviceMeta(),
      images: await readImages(),
    });
    if(result.diagnosticStatus==="failed")window.$message?.warning("反馈已提交，但诊断日志未能上报");
    else window.$message?.success("反馈已提交");
    resetForm();
    emit("update:show", false);
  } catch (error) {
    window.$message?.error(getUserErrorMessage(error));
    // 服务端可能刚调整过表单限制，强制刷新一次配置后让用户重试（草稿保留）
    await refreshConfig();
    void electronAPI.reportError(error, {
      scope: "about",
      action: "submitFeedback",
    });
  } finally {
    submitting.value = false;
  }
}

async function readImages(): Promise<FeedbackImagePayloadValue[]> {
  return Promise.all(
    images.value.map(async ({ file }) => ({
      name: file.name,
      type: file.type,
      size: file.size,
      data: await file.arrayBuffer(),
    }))
  );
}

function buildDeviceMeta() {
  return {
    platform: navigator.platform,
    userAgent: navigator.userAgent,
    appVersion: props.appVersion,
    source: "desktop",
  };
}

function resetForm() {
  feedbackType.value = config.value.types[0]?.value ?? "bug";
  description.value = "";
  remark.value = "";
  includeDiagnosticLogs.value=false;
  images.value.forEach((image) => URL.revokeObjectURL(image.previewUrl));
  images.value = [];
}

onBeforeUnmount(() => {
  images.value.forEach((image) => URL.revokeObjectURL(image.previewUrl));
});
</script>

<style scoped lang="scss">
.feedback-form {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.form-field {
  display: flex;
  flex-direction: column;
  gap: 8px;

  > span {
    color: var(--color-text);
    font-size: 13px;
    font-weight: 800;
  }

  small {
    color: var(--color-text-3);
    font-size: 12px;
    font-weight: 500;
  }
}

.field-inline {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;

  > span {
    flex-shrink: 0;
  }
}

.field-inline-control {
  width: min(320px, 62%);
}

.type-hint {
  color: var(--color-text-3);
  font-size: 12px;
  line-height: 1.5;
}

.image-list {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.image-item,
.pick-image {
  width: 82px;
  height: 82px;
  border-radius: var(--radius-control);
}

.image-item {
  position: relative;
  overflow: hidden;
  border: 1px solid var(--color-border);
  background: var(--color-bg-default);

  img {
    width: 100%;
    height: 100%;
    display: block;
    object-fit: cover;
  }

  button {
    position: absolute;
    top: 5px;
    right: 5px;
    width: 22px;
    height: 22px;
    border: 0;
    border-radius: 999px;
    background: rgba(0, 0, 0, 0.56);
    color: #fff;
    cursor: pointer;
    line-height: 20px;
  }
}

.pick-image {
  border: 1px dashed var(--color-border);
  background: var(--color-bg-default);
  color: var(--color-text-2);
  cursor: pointer;
  font-size: 12px;

  span {
    display: block;
    font-size: 24px;
    line-height: 24px;
  }
}

.file-input {
  display: none;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 4px;
}
</style>

<style lang="scss">
.about-feedback-dialog {
  width: min(680px, calc(100vw - 48px));
  border-radius: var(--radius-control);
}
</style>
