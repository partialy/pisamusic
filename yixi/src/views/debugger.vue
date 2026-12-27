<template>
  <div class="debug-page">
    <header class="debug-header">
      <div>
        <h1>Debug</h1>
        <p>查看单行 NDJSON 程序运行日志（仅含程序日志与堆栈，不含业务请求），点击条目可展开完整堆栈。</p>
      </div>
      <div class="header-actions">
        <n-button secondary @click="router.push('/audio-analysis-lab')">音频分析实验室</n-button>
        <n-button secondary @click="openNotFoundTest">
          <template #icon>
            <n-icon :component="AlertCircle" />
          </template>
          404 测试
        </n-button>
        <n-button secondary :loading="loading" @click="loadRecentLogs">
          <template #icon>
            <n-icon :component="RefreshCw" />
          </template>
          刷新日志
        </n-button>
        <n-button secondary @click="openLogsDir">
          <template #icon>
            <n-icon :component="FolderOpen" />
          </template>
          打开目录
        </n-button>
        <n-button type="primary" :disabled="!logResult.filePath" @click="exportLogFile">
          <template #icon>
            <n-icon :component="Download" />
          </template>
          导出 log
        </n-button>
      </div>
    </header>

    <section class="log-panel">
      <div class="log-meta">
        <div>
          <span class="meta-label">文件</span>
          <span>{{ logResult.fileName || "暂无日志" }}</span>
        </div>
        <div>
          <span class="meta-label">更新时间</span>
          <span>{{ formatDate(logResult.updatedAt) || "-" }}</span>
        </div>
        <div>
          <span class="meta-label">条目</span>
          <span>{{ filteredEntries.length }} / {{ entries.length }}</span>
        </div>
      </div>

      <div class="log-filters">
        <n-select class="filter-select" v-model:value="levelFilter" :options="levelOptions" />
        <n-select class="filter-select" v-model:value="processFilter" :options="processOptions" />
        <n-input class="filter-input" v-model:value="keyword" placeholder="筛选事件 / 错误信息 / 堆栈 / IPC 方法" clearable />
        <n-button size="small" secondary @click="rawMode = !rawMode">{{ rawMode ? "切回结构化视图" : "查看原始 NDJSON" }}</n-button>
      </div>

      <n-alert v-if="logResult.error" type="warning" :show-icon="false" class="log-alert">
        {{ logResult.error }}
      </n-alert>

      <pre v-if="rawMode && filteredEntries.length" class="log-viewer">{{ rawText }}</pre>
      <div v-else-if="filteredEntries.length" class="structured-list">
        <div v-for="item in filteredEntries" :key="item.id" class="entry-card">
          <button type="button" class="entry-head" @click="toggleExpand(item.id)">
            <n-tag size="small" :type="item.level==='ERROR'||item.level==='FATAL'?'error':item.level==='WARN'?'warning':'default'">{{ item.level }}</n-tag>
            <n-tag size="small">{{ item.process }}</n-tag>
            <span class="entry-time">{{ formatDate(item.ts) || "-" }}</span>
            <span class="entry-msg"><strong>{{ item.event }}</strong> · {{ item.message }}</span>
            <span class="entry-hint">{{ expandedIds.has(item.id) ? "收起" : "详情" }}</span>
          </button>
          <div v-if="expandedIds.has(item.id)" class="entry-body">
            <div v-if="item.ipcMethod || item.ipcChannel || item.route || item.component" class="entry-kv">
              <span v-if="item.ipcMethod">IPC 方法: <code>{{ item.ipcMethod }}</code></span>
              <span v-if="item.ipcChannel">IPC 通道: <code>{{ item.ipcChannel }}</code></span>
              <span v-if="item.component">组件: <code>{{ item.component }}</code></span>
              <span v-if="item.route">路由: <code>{{ item.route }}</code></span>
            </div>
            <div v-if="item.uncloneableArgs?.length" class="entry-kv">
              <span v-for="(arg, idx) in item.uncloneableArgs" :key="idx">
                不可克隆参数: <code>{{ arg.path }}</code> ({{ arg.type }}) - {{ arg.reason }}
              </span>
            </div>
            <pre v-if="item.stack" class="entry-stack">{{ item.stack }}</pre>
            <pre v-if="item.cause" class="entry-stack">Caused by: {{ item.cause.stack || `${item.cause.name}: ${item.cause.message}` }}</pre>
            <pre v-if="item.context && Object.keys(item.context).length" class="entry-stack">{{ JSON.stringify(item.context, null, 2) }}</pre>
          </div>
        </div>
      </div>
      <n-empty v-else class="empty-state" description="暂无可查看的日志" />
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { NAlert, NButton, NEmpty, NIcon, NInput, NSelect, NTag } from "naive-ui";
import { AlertCircle, Download, FolderOpen, RefreshCw } from "lucide-vue-next";
import electronAPI from "@/utils/electron";
import { parseAppFileLogLine } from "@/utils/clientLogDisplay";

type LogReadResult = Awaited<ReturnType<typeof electronAPI.getRecentLogs>>;

const router = useRouter();
const loading = ref(false);
const rawMode = ref(false);
const levelFilter = ref<string>("all");
const processFilter = ref<string>("all");
const keyword = ref("");
const expandedIds = ref<Set<string>>(new Set());
const logResult = ref<LogReadResult>({
  error: null,
  filePath: null,
  fileName: null,
  updatedAt: null,
  lines: [],
});

const levelOptions = [
  { label: "全部级别", value: "all" },
  { label: "FATAL", value: "FATAL" },
  { label: "ERROR", value: "ERROR" },
  { label: "WARN", value: "WARN" },
  { label: "INFO", value: "INFO" },
];

const processOptions = [
  { label: "全部进程", value: "all" },
  { label: "main", value: "main" },
  { label: "renderer", value: "renderer" },
  { label: "desktop-lyric", value: "desktop-lyric" },
];

const entries = computed(() =>
  logResult.value.lines.map((line, index) => parseAppFileLogLine(line, index)).reverse(),
);

const filteredEntries = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return entries.value.filter((item) => {
    if (levelFilter.value !== "all" && item.level !== levelFilter.value) return false;
    if (processFilter.value !== "all" && item.process !== processFilter.value) return false;
    if (kw && !item.raw.toLowerCase().includes(kw)) return false;
    return true;
  });
});

const rawText = computed(() => filteredEntries.value.map((item) => item.raw).join("\n"));

function toggleExpand(id: string) {
  const next = new Set(expandedIds.value);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  expandedIds.value = next;
}

async function loadRecentLogs() {
  loading.value = true;
  try {
    logResult.value = await electronAPI.getRecentLogs(500);
  } catch (error) {
    logResult.value = {
      error: error instanceof Error ? error.message : String(error),
      filePath: null,
      fileName: null,
      updatedAt: null,
      lines: [],
    };
  } finally {
    loading.value = false;
  }
}

async function exportLogFile() {
  const result = await electronAPI.exportRecentLog();
  if (result.exported) {
    window.$message.success("日志已导出");
  }
}

async function openLogsDir() {
  await electronAPI.openLogsDir();
}

function openNotFoundTest() {
  void router.push("/debug-404-test");
}

function formatDate(value: string | null) {
  if (!value) return "";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

onMounted(async () => {
  if (!import.meta.env.DEV) {
    void router.replace("/");
    return;
  }
  try {
    const isDev = await electronAPI.isDevelopmentRuntime?.();
    if (isDev === false) {
      void router.replace("/");
      return;
    }
  } catch {
    void router.replace("/");
    return;
  }
  void loadRecentLogs();
});
</script>

<style lang="scss" scoped>
.debug-page {
  width: 100%;
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  color: var(--text-primary);
}

.debug-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18px;
  margin-bottom: 18px;

  h1 {
    margin: 0;
    font-size: 30px;
    font-weight: 800;
    letter-spacing: 0;
  }

  p {
    margin: 6px 0 0;
    color: var(--text-secondary);
    font-size: 13px;
  }
}

.header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.log-panel {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.log-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  color: var(--text-primary);
  font-size: 13px;

  > div {
    min-width: 160px;
    padding: 10px 12px;
    border-radius: var(--radius-control);
    background: var(--surface-card);
    border: 1px solid var(--border-subtle);
  }
}

.log-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.filter-select {
  width: 150px;
}

.filter-input {
  width: 260px;
}

.meta-label {
  margin-right: 8px;
  color: var(--text-secondary);
}

.log-alert {
  flex-shrink: 0;
}

.structured-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.entry-card {
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  background: var(--surface-card);
  overflow: hidden;
}

.entry-head {
  display: flex;
  width: 100%;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  text-align: left;
  padding: 10px 12px;
  border: 0;
  background: transparent;
  color: inherit;
  cursor: pointer;
  font-size: 12.5px;

  &:hover {
    background: var(--surface-control-hover);
  }
}

.entry-time {
  color: var(--text-secondary);
  font-size: 12px;
}

.entry-msg {
  flex: 1;
  min-width: 200px;
  overflow-wrap: anywhere;
}

.entry-hint {
  color: var(--text-secondary);
  font-size: 12px;
}

.entry-body {
  padding: 10px 12px 12px;
  border-top: 1px solid var(--border-subtle);
  background: var(--surface-input);
}

.entry-kv {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--text-secondary);

  code {
    font-family: Consolas, "Courier New", monospace;
    color: var(--text-primary);
  }
}

.entry-stack {
  margin: 6px 0 0;
  padding: 10px;
  border-radius: 6px;
  background: var(--surface-card);
  font-family: Consolas, "Courier New", monospace;
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-word;
  overflow: auto;
  max-height: 280px;
}

.log-viewer {
  flex: 1;
  min-height: 0;
  margin: 0;
  padding: 14px;
  overflow: auto;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-control);
  color: var(--text-primary);
  background: var(--surface-input);
  font-family: Consolas, "Courier New", monospace;
  font-size: 12px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
}

.empty-state {
  flex: 1;
  min-height: 260px;
  display: flex;
  align-items: center;
  justify-content: center;
}

@media (max-width: 900px) {
  .debug-header {
    flex-direction: column;
  }

  .header-actions {
    justify-content: flex-start;
  }
}
</style>
