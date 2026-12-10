<template>
  <section class="analysis-lab">
    <header><h1>音频分析实验室</h1><p>实时分析当前歌曲的 DSP 前信号；不改变播放音频。</p></header>
    <label class="capture-option"><input v-model="fallbackOnly" type="checkbox" @change="audioAnalysisService.setFallbackOnly(fallbackOnly)" /> 使用兼容采样模式（单声道近似）</label>
    <div class="metrics">
      <article><span>实时节拍</span><strong>{{ frame?.bpm == null ? "—" : frame.bpm.toFixed(1) }} <small>BPM</small></strong><span>置信度 {{ frame?.bpm == null ? "—" : Math.round(frame.confidence * 100) + "%" }}</span></article>
      <article><span>实时音量</span><strong>{{ frame ? frame.rmsDb.toFixed(1) : "—" }} <small>dBFS</small></strong><span>峰值 {{ frame?.peak.toFixed(3) ?? "—" }}</span></article>
      <article><span>运行状态</span><strong>{{ stateLabel }}</strong><span>{{ status?.mode === "worklet" ? "AudioWorklet" : status?.mode === "analyser" ? "降级采样" : "未采样" }}</span></article>
    </div>
    <div v-if="!frame" class="notice" role="status">播放歌曲后自动开始分析；暂停、离开页面或低功耗时停止。</div>
    <div class="plots">
      <article><h2>实时波形</h2><AnalysisPlot label="PCM 波形" :values="frame?.waveform ?? empty" kind="wave" /></article>
      <article><h2>实时频谱 <small>0 – {{ status?.rate ? Math.round(status.rate / 2) : "—" }} Hz</small></h2><AnalysisPlot label="线性频谱" :values="frame?.spectrum ?? empty" kind="spectrum" /></article>
      <article><h2>频段能量</h2><div class="bands"><div v-for="(name, i) in bands" :key="name"><span>{{ name }}</span><meter min="0" max="1" :value="Math.min(1, frame?.bands[i] ?? 0)" /><span>{{ frame?.bands[i].toFixed(3) ?? "—" }}</span></div></div></article>
      <article><h2>动态包络与节拍时间轴</h2><AnalysisPlot label="能量包络与起音节拍" :values="envelope" :events="onsets" :beats="beats" kind="history" /><p class="hint">上方短线：起音 · 下方短线：节拍 · 最近 12 秒（采样时间）</p></article>
    </div>
    <article class="diagnostics"><h2>运行质量</h2><dl>
      <div><dt>分析线程</dt><dd>{{ status?.backend === "worker" ? "Web Worker" : status?.backend === "renderer" ? "渲染线程（兼容）" : "—" }}</dd></div>
      <div><dt>采样率</dt><dd>{{ status?.rate || "—" }} Hz</dd></div>
      <div><dt>输入声道</dt><dd>{{ status?.channels || "—" }}</dd></div>
      <div><dt>PCM 丢失样本</dt><dd>{{ status?.dropped ?? 0 }}</dd></div>
      <div><dt>分析帧数</dt><dd>{{ status?.frames ?? 0 }}</dd></div>
      <div><dt>采样传输延迟</dt><dd>{{ status?.latencyMs == null ? "—" : status.latencyMs.toFixed(1) + " ms" }}</dd></div>
      <div><dt>最近分析耗时</dt><dd>{{ status?.analysisMs.toFixed(2) ?? "—" }} ms</dd></div>
      <div><dt>环形缓冲区</dt><dd>{{ status?.bufferSize ?? 0 }} / 8192</dd></div>
      <div><dt>订阅者</dt><dd>{{ status?.subscribers ?? 0 }}</dd></div>
    </dl><p class="hint">延迟为音频上下文到分析端的估算，不包含声卡或蓝牙输出延迟。降级模式丢失量为估算值。</p></article>
  </section>
</template>
<script setup lang="ts">
import { computed, onActivated, onDeactivated, onMounted, onBeforeUnmount, ref, shallowRef } from "vue";
import { audioAnalysisService, type AnalysisSnapshot, type AnalysisState } from "@/audioAnalysis/service";
import AnalysisPlot from "./AnalysisPlot.vue";
const snapshot = shallowRef<AnalysisSnapshot>();
const fallbackOnly = ref(audioAnalysisService.isFallbackOnly());
const frame = computed(() => snapshot.value?.frame);
const status = computed(() => snapshot.value?.status);
const labels: Record<AnalysisState, string> = { idle:"休眠", waiting:"等待播放", paused:"暂停", warming:"预热", running:"运行中", fallback:"降级运行", error:"分析不可用", "low-power":"低功耗休眠" };
const stateLabel = computed(() => labels[status.value?.state ?? "idle"]);
const empty = new Float32Array(0);
const bands = ["超低频", "低频", "低中频", "中频", "高中频", "高频"];
const envelope = computed(() => snapshot.value?.history.map(p => p.envelope) ?? []);
const onsets = computed(() => snapshot.value?.history.map(p => Number(p.onset)) ?? []);
const beats = computed(() => snapshot.value?.history.map(p => Number(p.beat)) ?? []);
let unsubscribe: (() => void) | undefined;
let active = false;
function reconcile() {
  if (active && !document.hidden) {
    if (!unsubscribe) unsubscribe = audioAnalysisService.subscribe(value => { snapshot.value = value; });
  } else { unsubscribe?.(); unsubscribe = undefined; snapshot.value = undefined; }
}
function activate() { active = true; reconcile(); }
function deactivate() { active = false; reconcile(); }
onMounted(() => { document.addEventListener("visibilitychange", reconcile); activate(); });
onActivated(activate); onDeactivated(deactivate);
onBeforeUnmount(() => { document.removeEventListener("visibilitychange", reconcile); deactivate(); });
</script>
<style scoped>
.analysis-lab { display:flex; flex-direction:column; gap:16px; width:100%; min-width:0; box-sizing:border-box; padding:24px; color:var(--text-primary); container:audio-analysis / inline-size; }
header h1 { font-size:24px; margin:0 0 6px; }
header p,.hint,small { color:var(--text-secondary); font-size:12px; font-weight:400; }
.metrics,.plots { display:grid; gap:12px; min-width:0; }
.metrics { grid-template-columns:repeat(3,minmax(0,1fr)); }
.plots { grid-template-columns:repeat(2,minmax(0,1fr)); }
@container audio-analysis (max-width:680px) {
  .metrics { grid-template-columns:repeat(auto-fit,minmax(min(200px,100%),1fr)); }
}
@container audio-analysis (max-width:560px) {
  .plots { grid-template-columns:minmax(0,1fr); }
}
article,.notice { background:var(--surface-card); border:1px solid var(--border-subtle); border-radius:var(--radius-control); padding:16px; min-width:0; }
.metrics article { display:flex; flex-direction:column; gap:8px; }
.metrics span,dt { color:var(--text-secondary); font-size:12px; }
.metrics strong { font-size:24px; font-variant-numeric:tabular-nums; }
h2 { font-size:15px; margin:0 0 12px; }
.bands { display:flex; flex-direction:column; gap:5px; }
.bands div { display:grid; grid-template-columns:60px minmax(0,1fr) 42px; align-items:center; gap:8px; font-size:12px; }
meter { width:100%; min-width:0; accent-color:var(--text-accent); }
.capture-option { display:flex; align-items:center; gap:8px; font-size:13px; color:var(--text-secondary); }
.capture-option input { accent-color:var(--text-accent); }
dl { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(128px,100%),1fr)); gap:12px; margin:0; }
dd { margin:5px 0 0; font-variant-numeric:tabular-nums; }
.notice { color:var(--text-secondary); }
</style>
