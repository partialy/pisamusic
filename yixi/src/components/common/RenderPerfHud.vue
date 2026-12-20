<template>
  <aside
    class="render-perf-hud"
    :class="{ collapsed }"
    :style="{ left: `${posX}px`, top: `${posY}px` }"
    @pointerdown.stop
  >
    <header class="hud-header" @pointerdown="startDrag">
      <div class="hud-title">
        <span class="hud-dot" :class="cpuLevelClass" />
        <strong>渲染性能监控</strong>
        <span class="hud-summary">
          CPU {{ procMetrics ? `${procMetrics.totalCpuPercent}%` : "--" }}
          · JS {{ renderSnap.totalMsPerSec.toFixed(0) }}ms/s
        </span>
      </div>
      <div class="hud-actions" @pointerdown.stop>
        <button type="button" class="hud-btn" title="复制性能诊断报告" @click="copyReport">
          {{ copied ? "已复制" : "复制" }}
        </button>
        <button type="button" class="hud-btn" :title="collapsed ? '展开' : '折叠'" @click="collapsed = !collapsed">
          {{ collapsed ? "展开" : "收起" }}
        </button>
        <button type="button" class="hud-btn close" title="关闭性能面板" @click="closeHud">
          ×
        </button>
      </div>
    </header>

    <div v-if="!collapsed" class="hud-body">
      <!-- 1. Electron 进程 CPU & 内存拆分 -->
      <section class="hud-section">
        <div class="sec-head">
          <span>Electron 进程 CPU / 内存拆分</span>
          <span class="sec-meta">{{ procMetrics ? `总 ${procMetrics.totalMemoryMB.toFixed(0)} MB` : "采样中..." }}</span>
        </div>
        <div v-if="procMetrics" class="proc-grid">
          <div class="proc-card">
            <span class="proc-label">总计</span>
            <span class="proc-metrics">
              <strong class="proc-val" :class="cpuLevelClass">{{ procMetrics.totalCpuPercent }}%</strong>
              <em class="proc-mem">{{ procMetrics.totalMemoryMB.toFixed(0) }} MB</em>
            </span>
          </div>
          <div class="proc-card">
            <span class="proc-label">渲染进程</span>
            <span class="proc-metrics">
              <strong class="proc-val">{{ procMetrics.rendererCpuPercent }}%</strong>
              <em class="proc-mem" :class="{ warn: (procMetrics.rendererMemoryMB ?? 0) >= 450 }">
                {{ (procMetrics.rendererMemoryMB ?? 0).toFixed(0) }} MB
              </em>
            </span>
          </div>
          <div class="proc-card">
            <span class="proc-label">GPU 进程</span>
            <span class="proc-metrics">
              <strong class="proc-val" :class="{ warn: procMetrics.gpuCpuPercent >= 12 }">
                {{ procMetrics.gpuCpuPercent }}%
              </strong>
              <em class="proc-mem" :class="{ warn: (procMetrics.gpuMemoryMB ?? 0) >= 250 }">
                {{ (procMetrics.gpuMemoryMB ?? 0).toFixed(0) }} MB
              </em>
            </span>
          </div>
          <div class="proc-card">
            <span class="proc-label">主进程 / 其它</span>
            <span class="proc-metrics">
              <strong class="proc-val">
                {{ (procMetrics.browserCpuPercent + procMetrics.utilityCpuPercent).toFixed(1) }}%
              </strong>
              <em class="proc-mem">
                {{ ((procMetrics.browserMemoryMB ?? 0) + (procMetrics.utilityMemoryMB ?? 0)).toFixed(0) }} MB
              </em>
            </span>
          </div>
        </div>
        <div v-if="topProcesses.length" class="proc-top-list">
          <div v-for="proc in topProcesses" :key="proc.pid" class="proc-top-row">
            <span class="proc-top-name">{{ proc.type }} #{{ proc.pid }}</span>
            <span class="proc-top-vals">
              <span>{{ proc.cpuPercent.toFixed(1) }}%</span>
              <b>{{ proc.memoryMB.toFixed(0) }} MB</b>
            </span>
          </div>
        </div>
        <div v-else-if="!procMetrics" class="hud-empty">等待主进程返回 CPU/内存指标...</div>
      </section>

      <!-- 2. 当前视口与 GPU 合成层提示 -->
      <section class="hud-section">
        <div class="sec-head">
          <span>场景与 GPU 合成状态</span>
          <span class="sec-meta">{{ sceneLabel }}</span>
        </div>
        <div class="meta-chips">
          <span class="meta-chip">{{ viewportText }}</span>
          <span class="meta-chip">DPR {{ dprText }}</span>
          <span class="meta-chip">目标 {{ activeTargetFps }} FPS</span>
          <span class="meta-chip" :class="{ warn: activeSvgFilterHint !== '无 SVG 滤镜' }">
            {{ activeSvgFilterHint }}
          </span>
        </div>
      </section>

      <!-- 3. 各渲染器 JS 耗时排行 -->
      <section class="hud-section">
        <div class="sec-head">
          <span>渲染器 JS 耗时排行（按 ms/s）</span>
          <span class="sec-meta">合计 {{ renderSnap.totalMsPerSec.toFixed(1) }} ms/s</span>
        </div>
        <div v-if="renderSnap.items.length" class="rank-list">
          <div v-for="item in renderSnap.items" :key="item.id" class="rank-row">
            <div class="rank-top">
              <span class="rank-name">{{ item.label }}</span>
              <span class="rank-nums">
                <b>{{ item.msPerSec.toFixed(1) }}ms/s</b>
                <em>{{ item.fps }}fps · {{ item.avgMs.toFixed(2) }}ms (峰 {{ item.maxMs.toFixed(2) }})</em>
              </span>
            </div>
            <div class="rank-bar-track">
              <div
                class="rank-bar-fill"
                :class="{ hot: item.msPerSec >= 120, mid: item.msPerSec >= 40 && item.msPerSec < 120 }"
                :style="{ width: `${Math.min(100, Math.max(4, item.sharePercent))}%` }"
              />
            </div>
          </div>
        </div>
        <div v-else class="hud-empty">当前无活跃 Canvas / 歌词 rAF 渲染（暂停或经典静态模式）</div>
      </section>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { storeToRefs } from "pinia";
import { useCommonStore, useThemeStore } from "@/store";
import electronAPI from "@/utils/electron";
import { renderPerfMonitor, type RenderPerfSnapshot } from "@/theme/refreshed/renderPerfMonitor";

type ProcessMetrics = Awaited<ReturnType<NonNullable<typeof electronAPI.getProcessMetrics>>>;

const themeStore = useThemeStore();
const commonStore = useCommonStore();
const { showPlayer } = storeToRefs(commonStore);

const collapsed = ref(false);
const copied = ref(false);
const posX = ref(Math.max(16, (typeof window !== "undefined" ? window.innerWidth : 1280) - 396));
const posY = ref(64);
const viewportW = ref(typeof window !== "undefined" ? window.innerWidth : 0);
const viewportH = ref(typeof window !== "undefined" ? window.innerHeight : 0);
const dpr = ref(typeof window !== "undefined" ? window.devicePixelRatio || 1 : 1);

const procMetrics = ref<ProcessMetrics | null>(null);
const renderSnap = ref<RenderPerfSnapshot>({ windowMs: 500, totalMsPerSec: 0, items: [] });

let renderTimer: number | null = null;
let procTimer: number | null = null;
let copyResetTimer: number | null = null;

const sceneLabel = computed(() => {
  if (showPlayer.value) {
    return themeStore.isMainPlayerRefreshed
      ? `主播放器 · 焕新 (${themeStore.mainPlayerTheme.backdrop}/${themeStore.mainPlayerTheme.particles})`
      : "主播放器 · 经典";
  }
  return themeStore.isRefreshedMode
    ? `业务界面 · 焕新 (${themeStore.refreshed.backdrop}/${themeStore.refreshed.weatherEffect})`
    : `业务界面 · ${themeStore.backgroundMode}`;
});

const activeTargetFps = computed(() => {
  if (showPlayer.value) {
    const cfg = themeStore.mainPlayerTheme;
    return `${cfg.targetFps}/${cfg.backdropFps}/${cfg.progressFps}`;
  }
  const cfg = themeStore.refreshed;
  return `${cfg.targetFps}/${cfg.backdropFps}/${cfg.barFxFps}`;
});

const activeSvgFilterHint = computed(() => {
  if (showPlayer.value && themeStore.isMainPlayerRefreshed) {
    const mat = themeStore.mainPlayerTheme.buttonMaterial;
    if (mat === "frozen") return "CSS 冰晶毛玻璃 (零SVG滤镜)";
    if (mat === "liquid") return "液态玻璃透镜 (主控/悬停折射)";
    if (mat === "frosted") return "CSS 磨砂模糊 (backdrop-filter)";
    return "无 SVG 滤镜";
  }
  if (themeStore.isRefreshedMode) {
    if (themeStore.refreshed.barButtonMaterial === "liquid") {
      return "液态玻璃透镜 (主控/悬停折射)";
    }
    if (themeStore.refreshed.barSurface === "liquid") {
      return "CSS 高透液态玻璃 (底栏)";
    }
    return "CSS 毛玻璃 (底栏)";
  }
  return "无 SVG 滤镜";
});

const viewportText = computed(() => `${viewportW.value}×${viewportH.value}`);
const dprText = computed(() => dpr.value.toFixed(2));

const cpuLevelClass = computed(() => {
  const cpu = procMetrics.value?.totalCpuPercent ?? 0;
  if (cpu >= 30) return "hot";
  if (cpu >= 15) return "warn";
  return "ok";
});

const topProcesses = computed(() => {
  const list = procMetrics.value?.processes ?? [];
  return [...list].sort((a, b) => b.memoryMB - a.memoryMB).slice(0, 5);
});

let dragOffsetX = 0;
let dragOffsetY = 0;
let dragging = false;

function onWindowPointerMove(e: PointerEvent) {
  if (!dragging) return;
  const maxX = Math.max(8, window.innerWidth - 240);
  const maxY = Math.max(8, window.innerHeight - 60);
  posX.value = Math.max(8, Math.min(maxX, e.clientX - dragOffsetX));
  posY.value = Math.max(8, Math.min(maxY, e.clientY - dragOffsetY));
}

function onWindowPointerUp() {
  dragging = false;
  window.removeEventListener("pointermove", onWindowPointerMove);
  window.removeEventListener("pointerup", onWindowPointerUp);
}

function startDrag(e: PointerEvent) {
  dragging = true;
  dragOffsetX = e.clientX - posX.value;
  dragOffsetY = e.clientY - posY.value;
  window.addEventListener("pointermove", onWindowPointerMove);
  window.addEventListener("pointerup", onWindowPointerUp);
}

function onResize() {
  viewportW.value = window.innerWidth;
  viewportH.value = window.innerHeight;
  dpr.value = window.devicePixelRatio || 1;
}

async function pollProcessMetrics() {
  try {
    const res = await electronAPI.getProcessMetrics?.();
    if (res) procMetrics.value = res;
  } catch {
    // 忽略浏览器预览环境下无 IPC 的情况
  }
}

function closeHud() {
  void themeStore.setPerfPanelEnabled(false);
}

async function copyReport() {
  const lines = [
    `[Yixi 渲染性能快照] ${new Date().toLocaleTimeString()}`,
    `场景: ${sceneLabel.value} | 视口: ${viewportText.value} @ DPR ${dprText.value} | 目标: ${activeTargetFps.value} FPS | 滤镜: ${activeSvgFilterHint.value}`,
  ];
  if (procMetrics.value) {
    const p = procMetrics.value;
    lines.push(
      `进程 CPU: 总 ${p.totalCpuPercent}% | 渲染 ${p.rendererCpuPercent}% | GPU ${p.gpuCpuPercent}% | 主进程 ${p.browserCpuPercent}% | 其它 ${p.utilityCpuPercent}%`
    );
    lines.push(
      `进程内存: 总 ${p.totalMemoryMB} MB | 渲染 ${p.rendererMemoryMB ?? 0} MB | GPU ${p.gpuMemoryMB ?? 0} MB | 主进程 ${p.browserMemoryMB ?? 0} MB | 其它 ${p.utilityMemoryMB ?? 0} MB`
    );
    if (topProcesses.value.length) {
      lines.push(
        `Top 进程: ${topProcesses.value
          .map((proc) => `${proc.type}#${proc.pid}(${proc.memoryMB}MB/${proc.cpuPercent}%)`)
          .join(", ")}`
      );
    }
  }
  lines.push(`渲染器 JS 耗时排行 (总 ${renderSnap.value.totalMsPerSec} ms/s):`);
  for (const item of renderSnap.value.items) {
    lines.push(
      `  - ${item.label}: ${item.msPerSec} ms/s | ${item.fps} fps | avg ${item.avgMs} ms | max ${item.maxMs} ms (${item.sharePercent}%)`
    );
  }
  try {
    await navigator.clipboard.writeText(lines.join("\n"));
    copied.value = true;
    if (copyResetTimer !== null) window.clearTimeout(copyResetTimer);
    copyResetTimer = window.setTimeout(() => {
      copied.value = false;
    }, 1500);
  } catch {
    // ignore
  }
}

onMounted(() => {
  renderPerfMonitor.setEnabled(true);
  window.addEventListener("resize", onResize);
  void pollProcessMetrics();
  renderTimer = window.setInterval(() => {
    renderSnap.value = renderPerfMonitor.flushSnapshot();
  }, 600);
  procTimer = window.setInterval(() => {
    void pollProcessMetrics();
  }, 1000);
});

onBeforeUnmount(() => {
  onWindowPointerUp();
  window.removeEventListener("resize", onResize);
  if (renderTimer !== null) window.clearInterval(renderTimer);
  if (procTimer !== null) window.clearInterval(procTimer);
  if (copyResetTimer !== null) window.clearTimeout(copyResetTimer);
  if (!themeStore.perfPanelEnabled) {
    renderPerfMonitor.setEnabled(false);
  }
});
</script>

<style scoped lang="scss">
.render-perf-hud {
  position: fixed;
  z-index: 9999;
  width: 376px;
  max-width: calc(100vw - 20px);
  border-radius: 14px;
  background: rgba(10, 16, 28, 0.90);
  border: 1px solid rgba(148, 163, 184, 0.28);
  box-shadow: 0 14px 36px rgba(0, 0, 0, 0.48);
  color: rgba(241, 245, 249, 0.95);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  user-select: none;
  overflow: hidden;
}

.hud-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 9px 12px;
  background: rgba(30, 41, 59, 0.72);
  border-bottom: 1px solid rgba(148, 163, 184, 0.16);
  cursor: move;
}

.hud-title {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;

  strong {
    font-size: 12.5px;
    font-weight: 700;
  }
}

.hud-summary {
  font-size: 11px;
  color: rgba(186, 206, 232, 0.85);
}

.hud-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;

  &.ok {
    background: #34d399;
  }

  &.warn {
    background: #fbbf24;
  }

  &.hot {
    background: #f87171;
  }
}

.hud-actions {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
}

.hud-btn {
  padding: 2px 7px;
  border-radius: 6px;
  border: 1px solid rgba(148, 163, 184, 0.24);
  background: rgba(255, 255, 255, 0.06);
  color: rgba(226, 232, 240, 0.92);
  font-size: 11px;
  cursor: pointer;

  &:hover {
    background: rgba(255, 255, 255, 0.14);
  }

  &.close {
    padding: 1px 7px;
    font-size: 14px;
    line-height: 1.2;
  }
}

.hud-body {
  padding: 10px 12px 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: calc(100vh - 140px);
  overflow-y: auto;
}

.hud-section {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.sec-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11px;
  font-weight: 600;
  color: rgba(148, 163, 184, 0.95);
}

.sec-meta {
  font-weight: 500;
  color: rgba(203, 213, 225, 0.88);
}

.proc-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
}

.proc-card {
  padding: 6px 8px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(148, 163, 184, 0.14);
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.proc-label {
  font-size: 10.5px;
  color: rgba(186, 206, 232, 0.78);
}

.proc-metrics {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 6px;
}

.proc-val {
  font-size: 13px;
  font-weight: 700;
  color: #f8fafc;

  &.warn {
    color: #fbbf24;
  }

  &.hot {
    color: #f87171;
  }
}

.proc-mem {
  font-style: normal;
  font-size: 11px;
  color: rgba(148, 163, 184, 0.94);

  &.warn {
    color: #fbbf24;
    font-weight: 600;
  }
}

.proc-top-list {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 5px 8px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(148, 163, 184, 0.10);
}

.proc-top-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 10.5px;
  color: rgba(203, 213, 225, 0.86);
}

.proc-top-name {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.proc-top-vals {
  display: inline-flex;
  align-items: baseline;
  gap: 8px;
  flex-shrink: 0;

  b {
    color: #bae6fd;
    font-weight: 600;
  }
}

.meta-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.meta-chip {
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(148, 163, 184, 0.16);
  font-size: 11px;
  color: rgba(226, 232, 240, 0.88);

  &.warn {
    border-color: rgba(251, 191, 36, 0.45);
    color: #fde68a;
  }
}

.rank-list {
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.rank-row {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.rank-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.rank-name {
  font-size: 11.5px;
  color: #f1f5f9;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.rank-nums {
  display: flex;
  align-items: baseline;
  gap: 6px;
  flex-shrink: 0;

  b {
    font-size: 11.5px;
    color: #7dd3fc;
  }

  em {
    font-style: normal;
    font-size: 10.5px;
    color: rgba(148, 163, 184, 0.92);
  }
}

.rank-bar-track {
  height: 4px;
  border-radius: 99px;
  background: rgba(255, 255, 255, 0.08);
  overflow: hidden;
}

.rank-bar-fill {
  height: 100%;
  border-radius: 99px;
  background: #38bdf8;
  transition: width 0.25s ease;

  &.mid {
    background: #fbbf24;
  }

  &.hot {
    background: #f87171;
  }
}

.hud-empty {
  font-size: 11px;
  color: rgba(148, 163, 184, 0.85);
  padding: 4px 0;
}
</style>
