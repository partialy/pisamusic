<template>
  <AppModal
    :show="show"
    title="本地词图任务中心"
    :icon="Sparkles"
    :width="760"
    @update:show="emit('update:show', $event)"
  >
    <div class="media-modal-shell">
      <div class="modal-nav">
        <AppSegmentedControl
          v-model="activeTab"
          label="词图任务中心视图切换"
          :options="tabOptions"
          size="compact"
        />
        <span v-if="task" class="nav-status-pill" :class="`is-${task.state}`">
          <span class="status-dot" />
          {{ stateLabel[task.state] }} · {{ done }}/{{ task.items.length }}
        </span>
      </div>

      <!-- 视图一：匹配任务 -->
      <div v-if="activeTab === 'task'" class="tab-panel">
        <!-- 新建任务配置卡 -->
        <section v-if="canCreateTask" class="surface-card">
          <div class="card-header">
            <div class="card-title-group">
              <h3 class="card-title">新建匹配任务</h3>
              <span class="card-subtitle">优先按标题、歌手与时长匹配，不改写音频及已有手动词图</span>
            </div>
            <span class="count-pill">{{ count }} 首待匹配</span>
          </div>

          <div class="scope-grid" role="radiogroup" aria-label="匹配范围">
            <button
              v-for="item in scopeCards"
              :key="item.value"
              type="button"
              role="radio"
              class="scope-card"
              :class="{ 'is-active': scope === item.value }"
              :aria-checked="scope === item.value"
              :disabled="item.disabled"
              @click="scope = item.value"
            >
              <div class="scope-card-top">
                <span class="scope-card-label">{{ item.label }}</span>
                <span class="scope-card-radio" />
              </div>
              <div class="scope-card-count">
                <strong>{{ item.localCount }}</strong>
                <span>首本地歌曲</span>
              </div>
            </button>
          </div>

          <div class="config-bar">
            <div class="config-options">
              <n-checkbox v-model:checked="lyrics">匹配歌词</n-checkbox>
              <n-checkbox v-model:checked="cover">匹配封面</n-checkbox>
              <n-checkbox v-model:checked="replaceAuto">重新匹配已有自动资源</n-checkbox>
            </div>
            <div class="concurrency-control">
              <span class="concurrency-label">并发数</span>
              <AppSegmentedControl
                v-model="concurrencyModel"
                label="并发数"
                :options="concurrencyOptions"
                size="compact"
              />
            </div>
          </div>

          <div class="card-footer">
            <span class="footer-hint">
              {{ !lyrics && !cover ? "请至少勾选歌词或封面中的一项" : !count ? "当前范围内暂无可匹配的本地歌曲" : "任务支持随时暂停、继续与断点恢复" }}
            </span>
            <n-button
              type="primary"
              round
              :disabled="busy || snapshot?.busy || !count || (!lyrics && !cover)"
              @click="start"
            >
              <template #icon><Play :size="16" /></template>
              开始匹配 {{ count }} 首
            </n-button>
          </div>
        </section>

        <!-- 当前任务进度仪表卡 -->
        <section v-if="task" class="surface-card">
          <div class="card-header">
            <div class="card-title-group">
              <div class="task-title-row">
                <h3 class="card-title">当前任务</h3>
                <span class="state-badge" :class="`is-${task.state}`">
                  <span class="status-dot" />
                  {{ stateLabel[task.state] }}
                </span>
              </div>
              <span class="card-subtitle">
                已完成 {{ done }} / {{ task.items.length }} 首（{{ progressPercent }}%）
              </span>
            </div>
            <div class="task-controls">
              <n-button
                v-if="task.state === 'running'"
                round
                size="small"
                :disabled="busy"
                @click="control('pause')"
              >
                <template #icon><Pause :size="15" /></template>
                暂停
              </n-button>
              <n-button
                v-if="task.state === 'paused'"
                type="primary"
                round
                size="small"
                :disabled="busy || snapshot?.draining || snapshot?.busy"
                @click="control('resume')"
              >
                <template #icon><Play :size="15" /></template>
                继续
              </n-button>
              <n-button
                v-if="task.state === 'running' || task.state === 'paused'"
                round
                size="small"
                secondary
                type="error"
                :disabled="busy"
                @click="cancel"
              >
                <template #icon><Square :size="14" /></template>
                取消
              </n-button>
              <n-button
                v-if="counts.failed && task.state !== 'running' && task.state !== 'paused'"
                round
                size="small"
                secondary
                type="primary"
                :disabled="busy || snapshot?.draining || snapshot?.busy"
                @click="control('retry')"
              >
                <template #icon><RefreshCw :size="15" /></template>
                重试失败项
              </n-button>
            </div>
          </div>

          <n-progress
            type="line"
            :percentage="progressPercent"
            :show-indicator="false"
            :processing="task.state === 'running'"
            :status="progressStatus"
            :height="8"
            border-radius="999px"
          />

          <div class="kpi-grid">
            <div class="kpi-cell is-success">
              <span class="kpi-value">{{ counts.matched }}</span>
              <span class="kpi-label">匹配成功</span>
            </div>
            <div class="kpi-cell">
              <span class="kpi-value">{{ counts.skipped }}</span>
              <span class="kpi-label">已跳过</span>
            </div>
            <div class="kpi-cell is-warning">
              <span class="kpi-value">{{ counts.review }}</span>
              <span class="kpi-label">待人工确认</span>
            </div>
            <div class="kpi-cell is-error">
              <span class="kpi-value">{{ counts.failed }}</span>
              <span class="kpi-label">匹配失败</span>
            </div>
            <div class="kpi-cell">
              <span class="kpi-value">{{ counts.pending + counts.running }}</span>
              <span class="kpi-label">待执行</span>
            </div>
          </div>

          <div v-if="snapshot?.draining" class="draining-banner">
            正在收尾已发出的请求，检查点已保存，稍后可继续或清理。
          </div>

          <div v-if="exceptionCount > 0" class="exception-section">
            <div class="exception-header">
              <span class="exception-title">需处理项</span>
              <span class="exception-meta">待确认 {{ counts.review }} · 失败 {{ counts.failed }}</span>
            </div>
            <div class="exception-list">
              <div v-for="item in exceptions" :key="item.id" class="exception-row">
                <div class="exception-info">
                  <div class="exception-song-line">
                    <strong class="exception-song">{{ item.name }}</strong>
                    <span class="exception-tag" :class="item.state === 'review' ? 'is-warning' : 'is-error'">
                      {{ item.state === "review" ? "待确认" : "失败" }}
                    </span>
                  </div>
                  <span class="exception-sub">
                    {{ item.singer || "未知歌手" }}{{ item.message ? ` · ${item.message}` : "" }}
                  </span>
                </div>
                <n-button
                  v-if="item.state === 'review'"
                  round
                  size="small"
                  secondary
                  type="primary"
                  :disabled="task.state === 'running' || busy || snapshot?.draining || snapshot?.busy"
                  @click="openReview(item)"
                >
                  <template #icon><CheckCircle2 :size="15" /></template>
                  人工确认
                </n-button>
              </div>
            </div>
            <div v-if="exceptionCount > exceptionLimit" class="load-more-wrap">
              <n-button round size="small" quaternary @click="exceptionLimit += 50">
                查看更多（剩余 {{ exceptionCount - exceptionLimit }} 项）
              </n-button>
            </div>
          </div>
        </section>
      </div>

      <!-- 视图二：存储与历史 -->
      <div v-else class="tab-panel">
        <section class="surface-card">
          <div class="card-header">
            <div class="card-title-group">
              <h3 class="card-title">匹配资源存储</h3>
              <span class="card-subtitle">清理仅删除自动匹配资源，不影响手动匹配、音频标签及原侧车文件</span>
            </div>
            <div class="storage-actions">
              <n-button round size="small" quaternary :disabled="busy" @click="loadStorage">
                <template #icon><RefreshCw :size="15" /></template>
                刷新统计
              </n-button>
              <n-button
                round
                size="small"
                type="error"
                secondary
                :disabled="busy || snapshot?.busy || snapshot?.draining || task?.state === 'running' || task?.state === 'paused'"
                @click="clearStorage"
              >
                <template #icon><Trash2 :size="15" /></template>
                清理自动词图
              </n-button>
            </div>
          </div>

          <div v-if="storage" class="kpi-grid">
            <div class="kpi-cell">
              <span class="kpi-value">{{ storage.autoLyrics }}</span>
              <span class="kpi-label">自动歌词</span>
            </div>
            <div class="kpi-cell">
              <span class="kpi-value">{{ storage.autoCovers }}</span>
              <span class="kpi-label">自动封面</span>
            </div>
            <div class="kpi-cell">
              <span class="kpi-value">{{ storage.manualLyrics }}</span>
              <span class="kpi-label">手动歌词</span>
            </div>
            <div class="kpi-cell">
              <span class="kpi-value">{{ storage.manualCovers }}</span>
              <span class="kpi-label">手动封面</span>
            </div>
            <div class="kpi-cell is-accent">
              <span class="kpi-value">{{ (storage.autoBytes / 1024 / 1024).toFixed(2) }}</span>
              <span class="kpi-label">自动占用 (MiB)</span>
            </div>
          </div>
          <div v-else class="empty-inline">正在读取资源统计...</div>
        </section>

        <section class="surface-card">
          <div class="card-header">
            <div class="card-title-group">
              <h3 class="card-title">历史任务</h3>
              <span class="card-subtitle">按最近执行时间倒序记录</span>
            </div>
            <span class="count-pill">共 {{ snapshot?.history.length || 0 }} 条</span>
          </div>

          <div v-if="snapshot?.history.length" class="history-list">
            <div v-for="entry in snapshot.history" :key="entry.id" class="history-item">
              <div class="history-item-left">
                <span class="state-badge" :class="`is-${entry.state}`">
                  <span class="status-dot" />
                  {{ stateLabel[entry.state] }}
                </span>
                <span class="history-scope">{{ scopeLabel[entry.scope] }}</span>
                <span class="history-time">{{ formatTime(entry.createdAt) }}</span>
              </div>
              <div class="history-metrics">
                <span>共 {{ entry.total }}</span>
                <span class="is-success">成功 {{ entry.matched }}</span>
                <span v-if="entry.review" class="is-warning">待确认 {{ entry.review }}</span>
                <span v-if="entry.failed" class="is-error">失败 {{ entry.failed }}</span>
              </div>
            </div>
          </div>
          <n-empty v-else class="history-empty" size="small" description="暂无历史任务记录" />
        </section>
      </div>
    </div>
  </AppModal>

  <!-- 二级弹窗：确认词图候选（左右双栏） -->
  <AppModal
    v-model:show="reviewShow"
    title="确认词图候选"
    :icon="Search"
    :width="840"
    :close-disabled="reviewBusy"
  >
    <div v-if="reviewItem" class="review-shell">
      <div class="review-target-bar">
        <div class="review-target-info">
          <strong class="review-target-name">{{ reviewItem.name }}</strong>
          <span class="review-target-sub">
            {{ reviewItem.singer || "未知歌手" }}
            <template v-if="reviewItem.durationMs"> · {{ formatDurationMs(reviewItem.durationMs) }}</template>
          </span>
        </div>
        <div class="review-search-box">
          <n-input
            v-model:value="reviewKeyword"
            size="small"
            clearable
            placeholder="输入歌名或歌手重新搜索"
            :disabled="reviewBusy"
            @keyup.enter="research"
          />
          <n-button round size="small" :loading="reviewBusy" @click="research">
            <template #icon><Search :size="15" /></template>
            重搜
          </n-button>
        </div>
      </div>

      <div class="review-split">
        <!-- 左栏：候选列表 -->
        <div class="review-candidates-pane">
          <div class="pane-header">
            <span>候选结果</span>
            <span class="pane-count">{{ reviewRows.length }} 条</span>
          </div>
          <div v-if="reviewRows.length" class="candidate-list">
            <button
              v-for="candidate in reviewRows"
              :key="candidate.source + candidate.id"
              type="button"
              class="candidate-card"
              :class="{ 'is-selected': selectedCandidate === candidate }"
              :disabled="reviewBusy"
              @click="preview(candidate)"
            >
              <div class="candidate-main">
                <strong class="candidate-title">{{ candidate.name }}</strong>
                <span class="candidate-sub">{{ candidate.singer || "未知歌手" }}</span>
              </div>
              <div class="candidate-meta">
                <span class="source-chip">{{ getSourceTagLabel(candidate.source) }}</span>
                <span>{{ formatDurationMs(candidate.durationMs) }}</span>
                <span class="score-chip">匹配度 {{ candidate.score }}</span>
              </div>
            </button>
          </div>
          <n-empty v-else class="pane-empty" size="small" description="暂无候选，可修改关键词重搜" />
        </div>

        <!-- 右栏：预览与确认 -->
        <div class="review-preview-pane">
          <div class="pane-header">
            <span>词图预览</span>
            <span v-if="selectedCandidate" class="pane-count">{{ getSourceDisplayName(selectedCandidate.source) }}</span>
          </div>

          <div v-if="!selectedCandidate" class="preview-placeholder">
            点击左侧候选曲目预览封面与歌词内容
          </div>
          <div v-else-if="reviewBusy && !previewData" class="preview-placeholder">
            <n-spin size="small" />
            <span>正在加载候选词图...</span>
          </div>
          <template v-else-if="previewData">
            <div class="preview-head">
              <img v-if="previewData.cover" :src="previewData.cover" alt="候选封面" class="preview-cover" />
              <div v-else class="preview-cover-empty">无封面</div>
              <div class="preview-meta">
                <strong class="preview-name">{{ selectedCandidate.name }}</strong>
                <span class="preview-singer">{{ selectedCandidate.singer || "未知歌手" }}</span>
                <span
                  v-if="hasDurationMismatch(reviewItem.durationMs, selectedCandidate.durationMs)"
                  class="mismatch-tip"
                >
                  时长差异较大，建议核对版本后再确认
                </span>
              </div>
            </div>

            <div class="preview-lyric-box">{{ previewText || "该候选暂无歌词内容" }}</div>

            <div class="preview-footer">
              <div class="preview-checks">
                <n-checkbox v-if="previewData.lyrics" v-model:checked="useLyrics">使用歌词</n-checkbox>
                <n-checkbox v-if="previewData.cover" v-model:checked="useCover">使用封面</n-checkbox>
              </div>
              <n-button
                round
                type="primary"
                size="small"
                :disabled="reviewBusy || (!useLyrics && !useCover)"
                @click="confirmReview"
              >
                <template #icon><CheckCircle2 :size="15" /></template>
                确认使用
              </n-button>
            </div>
          </template>
        </div>
      </div>
    </div>
  </AppModal>
</template>

<script setup lang="ts">
import { getSourceDisplayName, getSourceTagLabel } from "@/musicQuality/musicSourceRuntime";
import { computed, ref, watch, onBeforeUnmount } from "vue";
import { NButton, NCheckbox, NEmpty, NInput, NProgress, NSpin } from "naive-ui";
import { CheckCircle2, Database, Pause, Play, RefreshCw, Search, Sparkles, Square, Trash2 } from "lucide-vue-next";
import AppModal from "@/components/common/AppModal.vue";
import AppSegmentedControl from "@/components/common/AppSegmentedControl.vue";
import { lyricPreview, hasDurationMismatch } from "@/lyricMatch/lyricMatchPolicy";
import type { Song } from "@/types/song";
import type {
  MediaMatchAction,
  MediaMatchCandidate,
  MediaMatchCandidatePreview,
  MediaMatchItem,
  MediaMatchTask,
  MediaMatchTaskSnapshot,
  MediaMatchStorageStats,
} from "@/types/localMediaMatch";
import electronAPI from "@/utils/electron";

const props = defineProps<{
  show: boolean;
  allSongs: Song[];
  searchSongs: Song[];
  selectedSongs: Song[];
}>();
const emit = defineEmits<{ "update:show": [boolean]; changed: [] }>();

type ModalTab = "task" | "storage";

const activeTab = ref<ModalTab>("task");
const snapshot = ref<MediaMatchTaskSnapshot | null>(null);
const storage = ref<MediaMatchStorageStats | null>(null);
const busy = ref(false);

const task = computed(() => snapshot.value?.task ?? null);
const scope = ref<MediaMatchTask["scope"]>("all");
const lyrics = ref(true);
const cover = ref(true);
const replaceAuto = ref(false);
const concurrency = ref(3);

const concurrencyModel = computed<"1" | "2" | "3">({
  get: () => String(concurrency.value) as "1" | "2" | "3",
  set: (value) => {
    concurrency.value = Number(value);
  },
});

const concurrencyOptions = [
  { value: "1", label: "1" },
  { value: "2", label: "2" },
  { value: "3", label: "3" },
] as const;

const allLocalCount = computed(() => props.allSongs.filter((s) => s.source === "local").length);
const searchLocalCount = computed(() => props.searchSongs.filter((s) => s.source === "local").length);
const selectedLocalCount = computed(() => props.selectedSongs.filter((s) => s.source === "local").length);

const scopeCards = computed(() => [
  {
    value: "all" as const,
    label: "当前列表",
    localCount: allLocalCount.value,
    disabled: false,
  },
  {
    value: "search" as const,
    label: "搜索结果",
    localCount: searchLocalCount.value,
    disabled: false,
  },
  {
    value: "selected" as const,
    label: "多选曲目",
    localCount: selectedLocalCount.value,
    disabled: !selectedLocalCount.value,
  },
]);

const targets = computed(() =>
  scope.value === "all"
    ? props.allSongs
    : scope.value === "search"
      ? props.searchSongs
      : props.selectedSongs
);
const count = computed(() => targets.value.filter((s) => s.source === "local").length);

const stateLabel: Record<MediaMatchTask["state"], string> = {
  running: "进行中",
  paused: "已暂停",
  cancelled: "已取消",
  completed: "已完成",
};

const scopeLabel: Record<MediaMatchTask["scope"], string> = {
  all: "当前列表",
  search: "搜索结果",
  selected: "多选曲目",
};

const canCreateTask = computed(
  () => !task.value || task.value.state === "completed" || task.value.state === "cancelled"
);

const counts = computed(() => {
  const out = { pending: 0, running: 0, matched: 0, skipped: 0, review: 0, failed: 0, cancelled: 0 };
  for (const item of task.value?.items || []) out[item.state]++;
  return out;
});

const done = computed(() =>
  task.value ? task.value.items.length - counts.value.pending - counts.value.running : 0
);

const progressPercent = computed(() =>
  task.value && task.value.items.length ? Math.round((done.value / task.value.items.length) * 100) : 0
);

const progressStatus = computed<"default" | "success" | "warning" | "error">(() => {
  if (!task.value) return "default";
  if (task.value.state === "completed") return counts.value.failed || counts.value.review ? "warning" : "success";
  if (task.value.state === "cancelled") return "error";
  if (task.value.state === "paused") return "warning";
  return "default";
});

const exceptionLimit = ref(50);
const exceptionCount = computed(() => counts.value.review + counts.value.failed);
const exceptions = computed(() =>
  (task.value?.items || [])
    .filter((i) => i.state === "review" || i.state === "failed")
    .slice(0, exceptionLimit.value)
);

const tabOptions = computed(() => [
  {
    value: "task" as const,
    label: "匹配任务",
    icon: Sparkles,
    badge: exceptionCount.value > 0 ? exceptionCount.value : undefined,
  },
  {
    value: "storage" as const,
    label: "存储与历史",
    icon: Database,
    badge: snapshot.value?.history.length || undefined,
  },
]);

function formatDurationMs(ms?: number) {
  if (!ms || ms <= 0) return "--:--";
  const totalSec = Math.round(ms / 1000);
  const m = Math.floor(totalSec / 60);
  const s = totalSec % 60;
  return `${m}:${String(s).padStart(2, "0")}`;
}

function formatTime(ts: number) {
  const date = new Date(ts);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

let poll: ReturnType<typeof setInterval> | undefined;
let revision = 0;
let polling = false;
let lastDone = "";

function isTaskActive(snap: MediaMatchTaskSnapshot | null): boolean {
  return Boolean(snap && (snap.draining || snap.busy || snap.task?.state === "running"));
}

function stopPoll() {
  if (poll) {
    clearInterval(poll);
    poll = undefined;
  }
}

function syncPoll() {
  if (!props.show || !isTaskActive(snapshot.value)) {
    stopPoll();
    return;
  }
  if (!poll) {
    poll = setInterval(() => void load(), 1000);
  }
}

function report(error: unknown) {
  window.$message.error(error instanceof Error ? error.message : "词图操作失败");
}

async function load() {
  if (polling || !props.show || busy.value || reviewBusy.value) return;
  const rev = revision;
  polling = true;
  try {
    const result = await electronAPI.getMediaMatchTask();
    if (rev !== revision) return;
    snapshot.value = result;
    syncPoll();
    const next = result.task
      ? result.task.id + ":" + result.task.state + ":" + result.task.items.filter((i) => i.state === "matched").length
      : "";
    if (lastDone && lastDone !== next && result.task?.state !== "running") {
      emit("changed");
      void loadStorage();
    }
    lastDone = next;
  } catch (error) {
    if (rev === revision && !snapshot.value) report(error);
  } finally {
    polling = false;
  }
}

async function loadStorage() {
  try {
    storage.value = await electronAPI.getMediaMatchStorage();
  } catch (error) {
    report(error);
  }
}

async function start() {
  busy.value = true;
  try {
    snapshot.value = await electronAPI.startMediaMatchTask({
      ids: targets.value.filter((s) => s.source === "local").map((s) => s.id),
      scope: scope.value,
      concurrency: concurrency.value,
      lyrics: lyrics.value,
      cover: cover.value,
      replaceAuto: replaceAuto.value,
    });
    syncPoll();
  } catch (error) {
    report(error);
  } finally {
    busy.value = false;
    void load();
  }
}

async function control(action: MediaMatchAction) {
  if (!task.value) return;
  busy.value = true;
  try {
    snapshot.value = await electronAPI.controlMediaMatchTask(task.value.id, action);
    syncPoll();
  } catch (error) {
    report(error);
  } finally {
    busy.value = false;
    void load();
  }
}

function cancel() {
  window.$dialog.warning({
    title: "取消词图任务？",
    content: "已保存的资源将保留，尚未执行的歌曲停止匹配。",
    positiveText: "取消任务",
    negativeText: "继续",
    onPositiveClick: () => control("cancel"),
  });
}

function clearStorage() {
  window.$dialog.warning({
    title: "清理自动词图？",
    content: "仅删除自动匹配的本机歌词和封面；手动资源、音频标签及侧车文件不会修改。",
    positiveText: "确认清理",
    negativeText: "取消",
    onPositiveClick: async () => {
      busy.value = true;
      try {
        storage.value = await electronAPI.clearMediaMatchStorage();
        emit("changed");
      } catch (error) {
        report(error);
        return false;
      } finally {
        busy.value = false;
      }
    },
  });
}

const reviewShow = ref(false);
const reviewBusy = ref(false);
const reviewItem = ref<MediaMatchItem | null>(null);
const reviewKeyword = ref("");
const reviewRows = ref<MediaMatchCandidate[]>([]);
const selectedCandidate = ref<MediaMatchCandidate | null>(null);
const previewData = ref<MediaMatchCandidatePreview | null>(null);
const useLyrics = ref(false);
const useCover = ref(false);

const previewText = computed(() =>
  previewData.value?.lyrics ? lyricPreview(previewData.value.lyrics)?.text || "" : ""
);

function openReview(item: MediaMatchItem) {
  reviewItem.value = item;
  reviewKeyword.value = `${item.name} ${item.singer}`.trim();
  reviewRows.value = item.candidates || [];
  selectedCandidate.value = null;
  previewData.value = null;
  reviewShow.value = true;
}

async function research() {
  if (!task.value || !reviewItem.value || !reviewKeyword.value.trim() || reviewBusy.value) return;
  reviewBusy.value = true;
  try {
    reviewRows.value = await electronAPI.searchMediaMatchReview(
      task.value.id,
      reviewItem.value.id,
      reviewKeyword.value.trim()
    );
    selectedCandidate.value = null;
    previewData.value = null;
  } catch (error) {
    report(error);
  } finally {
    reviewBusy.value = false;
  }
}

function request(candidate: MediaMatchCandidate) {
  if (!task.value || !reviewItem.value) throw new Error("任务已变化");
  return {
    taskId: task.value.id,
    itemId: reviewItem.value.id,
    source: candidate.source,
    candidateId: candidate.id,
  };
}

async function preview(candidate: MediaMatchCandidate) {
  if (reviewBusy.value) return;
  reviewBusy.value = true;
  selectedCandidate.value = candidate;
  previewData.value = null;
  try {
    previewData.value = await electronAPI.previewMediaMatchCandidate(request(candidate));
    useLyrics.value = Boolean(previewData.value.lyrics);
    useCover.value = Boolean(previewData.value.cover);
  } catch (error) {
    report(error);
  } finally {
    reviewBusy.value = false;
  }
}

function confirmReview() {
  const candidate = selectedCandidate.value;
  const item = reviewItem.value;
  if (!candidate || !item || !previewData.value) return;
  const input = { ...request(candidate), lyrics: useLyrics.value, cover: useCover.value };
  window.$dialog.warning({
    title: "确认使用该词图？",
    content:
      "将候选「" +
      candidate.name +
      "」应用于「" +
      item.name +
      "」。" +
      (hasDurationMismatch(item.durationMs, candidate.durationMs)
        ? "\n歌曲版本可能不同，时间轴可能不一致。"
        : ""),
    positiveText: "确认使用",
    negativeText: "取消",
    onPositiveClick: async () => {
      reviewBusy.value = true;
      try {
        snapshot.value = await electronAPI.confirmMediaMatchCandidate(input);
        reviewShow.value = false;
        emit("changed");
        void loadStorage();
      } catch (error) {
        report(error);
        return false;
      } finally {
        reviewBusy.value = false;
      }
    },
  });
}

watch(
  () => props.show,
  (show) => {
    revision++;
    stopPoll();
    if (show) {
      activeTab.value = "task";
      exceptionLimit.value = 50;
      scope.value = selectedLocalCount.value ? "selected" : "all";
      void load();
      void loadStorage();
    } else {
      reviewShow.value = false;
      snapshot.value = null;
      lastDone = "";
    }
  },
  { immediate: true }
);

onBeforeUnmount(() => {
  revision++;
  stopPoll();
});
</script>

<style scoped lang="scss">
.media-modal-shell {
  display: flex;
  flex-direction: column;
  gap: 14px;
  color: var(--text-primary);
}

.modal-nav {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.nav-status-pill,
.state-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  color: var(--text-secondary);
}

.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--text-tertiary);
}

.is-running .status-dot {
  background: var(--text-accent);
}
.is-running {
  color: var(--text-accent);
}

.is-completed .status-dot {
  background: #10b981;
}
.is-completed {
  color: #10b981;
}

.is-paused .status-dot {
  background: #f59e0b;
}
.is-paused {
  color: #f59e0b;
}

.is-cancelled .status-dot {
  background: #ef4444;
}
.is-cancelled {
  color: #ef4444;
}

.tab-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  max-height: 66vh;
  overflow-y: auto;
  padding-right: 2px;
}

.surface-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px;
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
}

.card-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.card-title-group {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.task-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.card-title {
  margin: 0;
  font-size: 14.5px;
  font-weight: 700;
  color: var(--text-primary);
}

.card-subtitle {
  font-size: 12px;
  color: var(--text-secondary);
  line-height: 1.4;
}

.count-pill {
  display: inline-flex;
  align-items: center;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.scope-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.scope-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  font: inherit;
  transition: border-color 180ms ease, background-color 180ms ease;

  &:hover:not(:disabled) {
    background: var(--surface-hover);
    border-color: var(--border-strong);
  }

  &.is-active {
    background: var(--surface-row-selected);
    border-color: var(--border-row-selected);

    .scope-card-radio {
      border-color: var(--text-accent);
      background: var(--text-accent);
      box-shadow: inset 0 0 0 3px var(--surface-card);
    }

    .scope-card-label {
      color: var(--text-accent);
    }
  }

  &:disabled {
    opacity: 0.45;
    cursor: not-allowed;
  }
}

.scope-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.scope-card-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.scope-card-radio {
  width: 15px;
  height: 15px;
  border-radius: 50%;
  border: 1.5px solid var(--border-strong);
  flex-shrink: 0;
  transition: border-color 180ms ease, background-color 180ms ease;
}

.scope-card-count {
  display: flex;
  align-items: baseline;
  gap: 5px;
  font-variant-numeric: tabular-nums;

  strong {
    font-size: 19px;
    font-weight: 700;
    color: var(--text-primary);
  }

  span {
    font-size: 11.5px;
    color: var(--text-secondary);
  }
}

.config-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
}

.config-options {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}

.concurrency-control {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.concurrency-label {
  font-size: 12.5px;
  color: var(--text-secondary);
}

.card-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding-top: 2px;
}

.footer-hint {
  font-size: 12px;
  color: var(--text-secondary);
}

.task-controls,
.storage-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.kpi-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
}

.kpi-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  padding: 10px 8px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);

  &.is-success .kpi-value {
    color: #10b981;
  }

  &.is-warning .kpi-value {
    color: #f59e0b;
  }

  &.is-error .kpi-value {
    color: #ef4444;
  }

  &.is-accent .kpi-value {
    color: var(--text-accent);
  }
}

.kpi-value {
  font-size: 18px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.kpi-label {
  font-size: 11.5px;
  color: var(--text-secondary);
  white-space: nowrap;
}

.draining-banner {
  padding: 8px 12px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  color: var(--text-secondary);
  font-size: 12px;
}

.exception-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 4px;
  border-top: 1px solid var(--border-subtle);
}

.exception-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.exception-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.exception-meta {
  font-size: 12px;
  color: var(--text-secondary);
}

.exception-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 240px;
  overflow-y: auto;
}

.exception-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
}

.exception-info {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.exception-song-line {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.exception-song {
  font-size: 13.5px;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.exception-tag {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  font-size: 11px;
  font-weight: 600;

  &.is-warning {
    color: #f59e0b;
    background: rgba(245, 158, 11, 0.14);
  }

  &.is-error {
    color: #ef4444;
    background: rgba(239, 68, 68, 0.14);
  }
}

.exception-sub {
  font-size: 12px;
  color: var(--text-secondary);
  overflow-wrap: anywhere;
}

.load-more-wrap {
  display: flex;
  justify-content: center;
  padding-top: 2px;
}

.empty-inline {
  padding: 16px 0;
  text-align: center;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.history-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.history-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
}

.history-item-left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.history-scope {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.history-time {
  font-size: 12px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}

.history-metrics {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;

  .is-success {
    color: #10b981;
  }

  .is-warning {
    color: #f59e0b;
  }

  .is-error {
    color: #ef4444;
  }
}

.history-empty {
  padding: 18px 0;
}

/* 二级弹窗：双栏人工确认 */
.review-shell {
  display: flex;
  flex-direction: column;
  gap: 14px;
  color: var(--text-primary);
}

.review-target-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  padding: 12px 14px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.review-target-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.review-target-name {
  font-size: 14.5px;
  color: var(--text-primary);
}

.review-target-sub {
  font-size: 12px;
  color: var(--text-secondary);
}

.review-search-box {
  display: flex;
  align-items: center;
  gap: 8px;
  width: min(320px, 100%);
}

.review-split {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.15fr);
  gap: 14px;
  min-height: 360px;
  max-height: 58vh;
}

.review-candidates-pane,
.review-preview-pane {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-height: 0;
  padding: 12px;
  border-radius: var(--radius-control);
  background: var(--surface-card);
  border: 1px solid var(--border-subtle);
}

.pane-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  flex-shrink: 0;
}

.pane-count {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-secondary);
}

.candidate-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-right: 2px;
}

.candidate-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  border: 1px solid var(--border-subtle);
  background: var(--surface-input);
  color: var(--text-primary);
  text-align: left;
  cursor: pointer;
  font: inherit;
  transition: background-color 180ms ease, border-color 180ms ease;

  &:hover:not(:disabled) {
    background: var(--surface-row-hover);
    border-color: var(--border-strong);
  }

  &.is-selected {
    background: var(--surface-row-selected);
    border-color: var(--border-row-selected);

    .candidate-title {
      color: var(--text-accent);
    }
  }

  &:disabled {
    opacity: 0.6;
    cursor: default;
  }
}

.candidate-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.candidate-title {
  font-size: 13.5px;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.candidate-sub {
  font-size: 12px;
  color: var(--text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.candidate-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11.5px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}

.source-chip,
.score-chip {
  padding: 1px 6px;
  border-radius: 6px;
  background: var(--surface-hover);
  color: var(--text-secondary);
  font-weight: 600;
}

.pane-empty,
.preview-placeholder {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--text-secondary);
  font-size: 13px;
  text-align: center;
}

.preview-head {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
}

.preview-cover,
.preview-cover-empty {
  width: 72px;
  height: 72px;
  border-radius: var(--radius-control);
  flex-shrink: 0;
}

.preview-cover {
  object-fit: cover;
  border: 1px solid var(--border-subtle);
}

.preview-cover-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  color: var(--text-tertiary);
  font-size: 12px;
}

.preview-meta {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.preview-name {
  font-size: 14px;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.preview-singer {
  font-size: 12px;
  color: var(--text-secondary);
}

.mismatch-tip {
  font-size: 11.5px;
  color: #f59e0b;
}

.preview-lyric-box {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 10px 12px;
  border-radius: var(--radius-control);
  background: var(--surface-input);
  border: 1px solid var(--border-subtle);
  white-space: pre-wrap;
  line-height: 1.65;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.preview-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  flex-shrink: 0;
}

.preview-checks {
  display: flex;
  align-items: center;
  gap: 14px;
}

@media (max-width: 720px) {
  .scope-grid {
    grid-template-columns: 1fr;
  }

  .kpi-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .review-split {
    grid-template-columns: 1fr;
    max-height: 66vh;
  }
}
</style>
