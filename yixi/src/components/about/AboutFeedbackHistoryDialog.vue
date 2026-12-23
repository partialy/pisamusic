<template>
  <n-modal
    :show="show"
    preset="card"
    class="feedback-history-modal"
    @update:show="emit('update:show', $event)">
    <template #header>
      <div class="history-header">
        <n-button
          v-if="mode === 'detail'"
          quaternary
          circle
          size="small"
          aria-label="返回列表"
          @click="backToList">
          <template #icon><n-icon :component="ArrowLeft" /></template>
        </n-button>
        <span>{{ mode === "detail" ? "反馈详情" : "反馈记录" }}</span>
      </div>
    </template>

    <template #header-extra>
      <n-button
        v-if="mode === 'list'"
        quaternary
        size="small"
        :loading="loading"
        @click="void loadList(true)">
        <template #icon><n-icon :component="RefreshCw" /></template>
        刷新
      </n-button>
    </template>

    <div v-if="mode === 'list'" class="history-body">
      <div v-if="loading && !items.length" class="state-box">
        <n-spin size="small" />
        <span>正在加载反馈记录…</span>
      </div>
      <div v-else-if="error && !items.length" class="state-box">
        <span class="error-text">{{ error }}</span>
        <n-button secondary size="small" @click="void loadList(true)">重试</n-button>
      </div>
      <n-empty v-else-if="!items.length" description="暂无反馈记录" />

      <div v-else class="history-list">
        <button
          v-for="item in items"
          :key="item.id"
          type="button"
          class="history-card"
          @click="void openDetail(item)">
          <div class="card-top">
            <div class="card-tags">
              <n-tag size="small" :bordered="false">{{ feedbackTypeLabel(item.feedbackType) }}</n-tag>
              <n-tag
                size="small"
                :bordered="false"
                :type="statusTagType(item.status)">
                {{ statusLabel(item.status) }}
              </n-tag>
              <n-tag v-if="hasReply(item) && !item.replyRead" size="small" :bordered="false" type="info">
                未读回复
              </n-tag>
            </div>
            <span class="card-time">{{ formatTime(item.createdAt) }}</span>
          </div>

          <div class="card-main">
            <p class="card-desc">{{ item.description }}</p>
            <img
              v-if="item.firstImageUrl"
              :src="item.firstImageUrl"
              alt="反馈图片缩略图"
              class="card-thumb" />
          </div>

          <div v-if="item.imageCount > 0" class="card-footer">
            共 {{ item.imageCount }} 张图片
          </div>
        </button>

        <div v-if="hasMore" class="load-more-row">
          <n-button secondary size="small" :loading="loadingMore" @click="void loadList(false)">
            加载更多
          </n-button>
        </div>
      </div>
    </div>

    <div v-else class="history-body">
      <div v-if="detailLoading && !detail" class="state-box">
        <n-spin size="small" />
        <span>正在加载反馈详情…</span>
      </div>
      <div v-else-if="detailError && !detail" class="state-box">
        <span class="error-text">{{ detailError }}</span>
        <n-button secondary size="small" @click="void retryDetail()">重试</n-button>
      </div>
      <div v-else-if="detail" class="detail-view">
        <div class="card-top">
          <div class="card-tags">
            <n-tag size="small" :bordered="false">{{ feedbackTypeLabel(detail.feedbackType) }}</n-tag>
            <n-tag
              size="small"
              :bordered="false"
              :type="statusTagType(detail.status)">
              {{ statusLabel(detail.status) }}
            </n-tag>
          </div>
          <span class="card-time">{{ formatTime(detail.createdAt) }}</span>
        </div>

        <n-alert v-if="detailError" type="warning" :bordered="false">{{ detailError }}</n-alert>

        <div class="detail-section">
          <div class="detail-label">问题描述</div>
          <div class="detail-text">{{ detail.description }}</div>
        </div>

        <div v-if="detail.remark" class="detail-section">
          <div class="detail-label">备注</div>
          <div class="detail-text">{{ detail.remark }}</div>
        </div>

        <div v-if="detail.repliedAt" class="detail-section">
          <div class="detail-label">回复时间</div>
          <div class="detail-text">{{ formatTime(detail.repliedAt) }}</div>
        </div>

        <div v-else-if="detail.processedAt" class="detail-section">
          <div class="detail-label">关闭时间</div>
          <div class="detail-text">{{ formatTime(detail.processedAt) }}</div>
        </div>

        <div v-if="hasReply(detail)" class="detail-section reply-section">
          <div class="detail-label">
            官方回复
            <n-tag v-if="!detail.replyRead" size="tiny" :bordered="false" type="info">未读</n-tag>
          </div>
          <div v-if="detail.replyContent" class="detail-text">{{ detail.replyContent }}</div>
          <n-image-group v-if="detail.replyImages?.length">
            <div class="detail-images">
              <n-image
                v-for="(src, idx) in detail.replyImages"
                :key="`reply-${src}-${idx}`"
                :src="src"
                width="96"
                height="96"
                object-fit="cover"
                class="detail-image-item" />
            </div>
          </n-image-group>
        </div>

        <div v-if="detail.images.length" class="detail-section">
          <div class="detail-label">截图附件（点击查看大图）</div>
          <n-image-group>
            <div class="detail-images">
              <n-image
                v-for="(src, idx) in detail.images"
                :key="`${src}-${idx}`"
                :src="src"
                width="96"
                height="96"
                object-fit="cover"
                class="detail-image-item" />
            </div>
          </n-image-group>
        </div>
      </div>
    </div>
  </n-modal>
</template>

<script setup lang="ts">
import { getUserErrorMessage } from "@/utils/userErrorMessage";
import { useUserStore } from "@/store/user";
import { ref, watch, nextTick } from "vue";
import { NAlert, NButton, NEmpty, NIcon, NImage, NImageGroup, NModal, NSpin, NTag } from "naive-ui";
import { ArrowLeft, RefreshCw } from "lucide-vue-next";
import { useFeedbackUnreadStore } from "@/store/feedbackUnread";
import electronAPI from "@/utils/electron";

defineOptions({ name: "AboutFeedbackHistoryDialog" });

const props = defineProps<{
  show: boolean;
}>();

const emit = defineEmits<{
  (event: "update:show", value: boolean): void;
}>();

type FeedbackItem = Awaited<ReturnType<ElectronIpc["getFeedbackDetail"]>>;

const PAGE_LIMIT = 20;
const { markRead, sync, generation, current, applyConfirmed } = useFeedbackUnreadStore();
const typeLabels = ref<Record<string, string>>({});

const mode = ref<"list" | "detail">("list");
const items = ref<FeedbackItem[]>([]);
const hasMore = ref(false);
const loading = ref(false);
const loadingMore = ref(false);
const error = ref("");
const detail = ref<FeedbackItem | null>(null);
const detailLoading = ref(false);
const detailError = ref("");
let activeDetailId = "";
let listRequest = 0;
let detailRequest = 0;
const userStore = useUserStore();
watch(() => userStore.userInfo.id, () => {
  activeDetailId = "";
  listRequest++;
  detailRequest++;
  loading.value = false;
  loadingMore.value = false;
  hasMore.value = false;
  items.value = [];
  detail.value = null;
  mode.value = "list";
  if (props.show) emit("update:show", false);
}, { flush: "sync" });

watch(
  () => props.show,
  (visible) => {
    if (visible) {
      mode.value = "list";
      detail.value = null;
      detailError.value = "";
      void loadTypeLabels();
      void loadList(true);
    } else {
      activeDetailId = "";
      detailRequest++;
    }
  },
  { immediate: true },
);

async function loadList(reset: boolean) {
  if (reset) {
    if (loading.value || loadingMore.value) return;
    loading.value = true;
    error.value = "";
  } else {
    if (loading.value || loadingMore.value || !hasMore.value) return;
    loadingMore.value = true;
  }

  const expected = generation();
  const request = ++listRequest;
  if (reset) void sync(false, true);
  try {
    const offset = reset ? 0 : items.value.length;
    const res = await electronAPI.listFeedback({ offset, limit: PAGE_LIMIT });
    if (!current(expected) || request !== listRequest) return;
    const rows = res.list.map(applyConfirmed);
    items.value = reset ? rows : [...items.value, ...rows];
    hasMore.value = Boolean(res.hasMore);
  } catch (cause) {
    if (!current(expected) || request !== listRequest) return;
    const message = getUserErrorMessage(cause);
    if (reset) {
      error.value = message;
    } else {
      window.$message?.error(message);
    }
  } finally {
    if (request === listRequest) {
      loading.value = false;
      loadingMore.value = false;
    }
  }
}

async function openDetail(item: FeedbackItem) {
  mode.value = "detail";
  activeDetailId = item.id;
  detail.value = applyConfirmed(item);
  detailError.value = "";
  detailLoading.value = true;
  const expected = generation();
  const request = ++detailRequest;
  const isCurrentDetail = () => current(expected) && request === detailRequest && activeDetailId === item.id && mode.value === "detail" && props.show;
  // 列表本身已包含完整回复，详情实际渲染后立即启动独立写回，不依赖弹窗存活。
  await nextTick();
  if (!isCurrentDetail()) return;
  void confirmOpenedReply(item, expected);
  try {
    const fetched = await electronAPI.getFeedbackDetail(item.id);
    if (isCurrentDetail()) {
      detail.value = applyConfirmed(fetched);
      items.value = items.value.map(row => row.id === fetched.id ? applyConfirmed(fetched) : row);
      if (fetched.replyRead) void sync(false, true);
      if (fetched.repliedAt !== item.repliedAt && !fetched.replyRead) {
        await nextTick();
        if (isCurrentDetail()) {
          void confirmOpenedReply(fetched, expected);
        }
      }
    }
  } catch (cause) {
    if (isCurrentDetail()) {
      detailError.value = getUserErrorMessage(cause);
    }
  } finally {
    if (isCurrentDetail()) {
      detailLoading.value = false;
    }
  }
}

async function confirmOpenedReply(item: FeedbackItem, expected: number) {
  if (item.status !== "replied" || item.replyRead) return;
  const confirmed = await markRead(item);
  if (!current(expected)) return;
  if (!confirmed) {
    window.$message?.warning("回复已读同步失败，请重新打开记录重试");
    return;
  }
  items.value = items.value.map(applyConfirmed);
  if (detail.value?.id === item.id) detail.value = applyConfirmed(detail.value);
}

function retryDetail() {
  if (!activeDetailId) return;
  const fallback = detail.value ?? items.value.find((entry) => entry.id === activeDetailId);
  if (fallback) {
    void openDetail(fallback);
  }
}

function backToList() {
  detailRequest++;
  activeDetailId = "";
  mode.value = "list";
  detailError.value = "";
}

async function loadTypeLabels() {
  try {
    const config = await electronAPI.getFeedbackFormConfig();
    const next: Record<string, string> = {};
    for (const item of config?.types ?? []) {
      if (item.value) next[item.value] = item.label || item.value;
    }
    typeLabels.value = next;
  } catch {
    // 配置不可用时回落内置文案
  }
}

/** 类型文案优先取后端配置，未知类型回落原始值 */
function feedbackTypeLabel(type: FeedbackItem["feedbackType"]) {
  if (typeLabels.value[type]) return typeLabels.value[type];
  switch (type) {
    case "bug":
      return "功能异常";
    case "suggestion":
      return "功能建议";
    case "account":
      return "账号问题";
    case "other":
      return "其他问题";
    default:
      return type;
  }
}

function hasReply(item: FeedbackItem): boolean {
  return Boolean(item.replyContent) || Boolean(item.replyImages?.length);
}

function statusLabel(status: FeedbackItem["status"]): string {
  if (status === "replied") return "已回复";
  if (status === "processed") return "已关闭";
  return "进行中";
}

function statusTagType(status: FeedbackItem["status"]): "default" | "info" | "success" | "warning" {
  if (status === "replied") return "info";
  if (status === "processed") return "success";
  return "warning";
}

function formatTime(raw: string) {
  const date = new Date(raw);
  return Number.isNaN(date.getTime()) ? raw : date.toLocaleString("zh-CN", { hour12: false });
}
</script>

<style scoped lang="scss">
.history-header {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.history-body {
  min-height: 220px;
  max-height: 62vh;
  overflow-y: auto;
  padding-right: 2px;
}

.state-box {
  min-height: 200px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  color: var(--text-secondary);
}

.error-text {
  font-size: 13px;
}

.history-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.history-card {
  width: 100%;
  text-align: left;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-card);
  color: var(--text-primary);
  cursor: pointer;
  transition: border-color 0.2s ease, background-color 0.2s ease;

  &:hover {
    border-color: var(--color-primary);
  }
}

.card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
}

.card-tags {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.card-time {
  color: var(--text-secondary);
  font-size: 12px;
  flex-shrink: 0;
}

.card-main {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.card-desc {
  margin: 0;
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--text-primary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}

.card-thumb {
  width: 48px;
  height: 48px;
  border-radius: 6px;
  object-fit: cover;
  flex-shrink: 0;
  border: 1px solid var(--border-subtle);
}

.card-footer {
  margin-top: 6px;
  font-size: 12px;
  color: var(--text-secondary);
}

.load-more-row {
  display: flex;
  justify-content: center;
  padding-top: 6px;
}

.detail-view {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.detail-section {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.detail-label {
  font-size: 12px;
  font-weight: 700;
  color: var(--text-secondary);
}

.detail-text {
  font-size: 13px;
  line-height: 1.6;
  color: var(--text-primary);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  user-select: text;
}

.detail-images {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.detail-image-item {
  border-radius: var(--radius-control);
  overflow: hidden;
  border: 1px solid var(--border-subtle);
}
</style>

<style lang="scss">
.feedback-history-modal {
  width: min(680px, calc(100vw - 48px));
  border-radius: var(--radius-control);
}
</style>
