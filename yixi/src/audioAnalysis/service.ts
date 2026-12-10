import tapUrl from "./pcm.worklet.js?url&no-inline";
import { AnalysisEngine, type AnalysisFrame, type HistoryPoint } from "./engine";
export type AnalysisState = "idle" | "waiting" | "paused" | "warming" | "running" | "fallback" | "error" | "low-power";
export interface AnalysisStatus {
  state: AnalysisState; mode: "none" | "worklet" | "analyser"; subscribers: number;
  rate: number; channels: number; dropped: number; frames: number; latencyMs: number | null; analysisMs: number;
  bufferSize: number; generation: number;
}
export interface AnalysisSnapshot {
  frame: AnalysisFrame | null; history: readonly HistoryPoint[]; status: AnalysisStatus;
}
type Listener = (value: AnalysisSnapshot) => void;
export class AudioAnalysisService {
  private listeners = new Set<Listener>();
  private context: AudioContext | null = null;
  private input: AudioNode | null = null;
  private media: HTMLMediaElement | null = null;
  private engine: AnalysisEngine | null = null;
  private node: AudioWorkletNode | AnalyserNode | null = null;
  private mute: GainNode | null = null;
  private timer: ReturnType<typeof setInterval> | undefined;
  private modules = new WeakMap<AudioContext, Promise<void>>();
  private generation = 0;
  private lowPower = false;
  private forceFallback = false;
  private blocked = false;
  private frame: AnalysisFrame | null = null;
  private lastPublish = -Infinity;
  private lastCapture = 0;
  private status: AnalysisStatus = { state:"idle", mode:"none", subscribers:0, rate:0, channels:0,
    dropped:0, frames:0, latencyMs:null, analysisMs:0, bufferSize:0, generation:0 };
  private readonly onBoundary = (event: Event) => {
    if (event.type === "waiting" || event.type === "emptied") this.blocked = true;
    if (event.type === "playing" || event.type === "seeked") this.blocked = false;
    this.restart();
  };
  private readonly onState = () => this.restart();
  private events = ["playing", "pause", "waiting", "ended", "emptied", "seeking", "seeked", "ratechange"] as const;

  subscribe(listener: Listener): () => void {
    this.listeners.add(listener);
    if (this.listeners.size === 1) this.restart(); else this.publish();
    let closed = false;
    return () => { if (closed) return; closed = true; this.listeners.delete(listener);
      if (!this.listeners.size) this.restart(); else this.publish(); };
  }
  isFallbackOnly() { return this.forceFallback; }
  setFallbackOnly(value: boolean) { if (this.forceFallback !== value) { this.forceFallback = value; this.restart(); } }
  setLowPower(value: boolean) { if (this.lowPower !== value) { this.lowPower = value; this.restart(); } }
  bind(context: AudioContext, input: AudioNode, media: HTMLMediaElement) {
    this.unbind(); this.context = context; this.input = input; this.media = media; this.blocked = false;
    for (const event of this.events) media.addEventListener(event, this.onBoundary);
    context.addEventListener("statechange", this.onState);
    this.restart();
  }
  unbind() {
    if (this.media) for (const event of this.events) this.media.removeEventListener(event, this.onBoundary);
    this.context?.removeEventListener("statechange", this.onState);
    this.stop(); this.media = null; this.context = null; this.input = null; this.restart();
  }
  private publish() {
    const snapshot: AnalysisSnapshot = { frame: this.frame, history: this.engine?.timeline() ?? [],
      status: { ...this.status, subscribers: this.listeners.size, generation: this.generation } };
    for (const listener of this.listeners) try { listener(snapshot); } catch (error) { console.warn("[AudioAnalysis] 订阅异常", error); }
  }
  private stop() {
    this.generation++;
    if (this.timer !== undefined) clearInterval(this.timer); this.timer = undefined;
    if (this.node) {
      if ("port" in this.node) { this.node.port.onmessage = null; this.node.port.close(); }
      try { this.input?.disconnect(this.node); } catch {}
      try { this.node.disconnect(); } catch {}
    }
    try { this.mute?.disconnect(); } catch {} this.node = null; this.mute = null;
    this.engine = null; this.frame = null; this.lastPublish = -Infinity;
  }
  resetBoundary() { this.restart(); }
  private restart() {
    this.stop();
    this.status = { state:"idle", mode:"none", subscribers:this.listeners.size, rate:this.context?.sampleRate ?? 0,
      channels:0, dropped:0, frames:0, latencyMs:null, analysisMs:0, bufferSize:0, generation:this.generation };
    if (!this.listeners.size) return;
    if (this.lowPower) this.status.state = "low-power";
    else if (!this.context || !this.input || !this.media) this.status.state = "waiting";
    else if (this.blocked || this.media.paused || this.media.ended || this.media.seeking || this.media.readyState < 3 || this.context.state !== "running") this.status.state = "paused";
    else { this.status.state = "warming"; void this.start(this.generation); }
    this.publish();
  }
  private async start(generation: number) {
    const context = this.context!, input = this.input!;
    this.engine = new AnalysisEngine(context.sampleRate, 2048, 512);
    try {
      if (this.forceFallback || !context.audioWorklet) throw new Error("worklet unavailable");
      let module = this.modules.get(context);
      if (!module) {
        module = context.audioWorklet.addModule(tapUrl);
        this.modules.set(context, module);
        void module.catch(() => this.modules.delete(context));
      }
      this.timer = setInterval(() => this.fallback(generation), 1500);
      await module;
      if (generation !== this.generation) return;
      clearInterval(this.timer); this.timer = undefined;
      const node = new AudioWorkletNode(context, "pisa-analysis-tap", { numberOfInputs:1, numberOfOutputs:1, outputChannelCount:[1] });
      this.node = node; this.mute = context.createGain(); this.mute.gain.value = 0;
      node.connect(this.mute); this.mute.connect(context.destination); input.connect(node);
      this.status.mode = "worklet"; this.publish();
      node.port.onmessage = event => {
        if (generation !== this.generation || this.node !== node) return;
        try {
          const { data, right, endTime, dropped, channels } = event.data;
          this.status.channels = channels;
          if (dropped) this.discontinuity(dropped);
          this.receive(data, endTime, right);
        } catch { this.fail(generation); }
        finally { if (this.node === node) node.port.postMessage("ack"); }
      };
      node.onprocessorerror = () => this.fallback(generation);
      this.lastCapture = performance.now();
      this.timer = setInterval(() => {
        if (performance.now() - this.lastCapture > 750) this.fallback(generation);
      }, 250);
    } catch { this.fallback(generation); }
  }
  private discontinuity(dropped: number) {
    this.status.dropped += dropped;
    this.engine = new AnalysisEngine(this.context!.sampleRate);
    this.frame = null; this.lastPublish = -Infinity;
  }
  private fallback(generation: number) {
    if (generation !== this.generation) return;
    this.stop(); const token = this.generation;
    const context = this.context!, input = this.input!;
    try {
      const node = context.createAnalyser(); node.fftSize = 2048;
      this.node = node; input.connect(node);
      this.engine = new AnalysisEngine(context.sampleRate);
      this.status.mode = "analyser"; this.status.state = "fallback"; this.status.channels = 0;
      this.status.latencyMs = null; this.status.frames = 0; this.status.bufferSize = 0;
      const buffer = new Float32Array(node.fftSize);
      let previous = context.currentTime;
      this.timer = setInterval(() => {
        if (token !== this.generation) return;
        try {
          const now = context.currentTime, count = Math.round((now - previous) * context.sampleRate);
          if (count <= 0) return;
          previous = now;
          if (count > buffer.length) this.discontinuity(count - buffer.length);
          node.getFloatTimeDomainData(buffer);
          this.receive(buffer.subarray(Math.max(0, buffer.length - count)), now);
        } catch { this.fail(token); }
      }, 20);
      this.publish();
    } catch { this.fail(token); }
  }
  private fail(generation: number) {
    if (generation !== this.generation) return;
    this.stop(); this.status.state = "error"; this.status.mode = "none"; this.publish();
  }
  private receive(samples: Float32Array, endTime: number, right?: Float32Array) {
    const engine = this.engine, context = this.context;
    if (!engine || !context) return;
    this.lastCapture = performance.now();
    const start = performance.now(), before = engine.ring.dropped;
    engine.push(samples, frame => { this.frame = frame; this.status.frames++; }, right);
    this.status.dropped += engine.ring.dropped - before;
    this.status.analysisMs = performance.now() - start;
    this.status.bufferSize = engine.ring.size;
    this.status.latencyMs = this.status.mode === "worklet" ? Math.max(0, (context.currentTime - endTime) * 1000) : null;
    if (this.frame) this.status.state = this.status.mode === "analyser" ? "fallback" : "running";
    if (start - this.lastPublish >= 33) { this.lastPublish = start; this.publish(); }
  }
}
export const audioAnalysisService = new AudioAnalysisService();
