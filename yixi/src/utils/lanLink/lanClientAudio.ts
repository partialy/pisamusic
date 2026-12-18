import lanPlaybackWorkletUrl from "./lanPlaybackWorklet.js?url&no-inline";
import type { LanAudioTimeline } from "./lanAudioTimeline";

export interface LanClientAudioFrameEvent {
  sessionId: string | null;
  epoch: number;
  seq: number;
  flags: number;
  sampleCount: number;
  playAtClientUs: number;
  payload: Uint8Array;
}

export interface LanClientAudioMetrics {
  syncState: "CALIBRATING" | "BUFFERING" | "SYNCED" | "RESYNCING";
  driftMs: number;
  bufferFillMs: number;
  droppedFrames: number;
  underruns: number;
  hardResyncCount: number;
}

interface PlaybackConfig {
  driftToleranceMs: number;
  muted: boolean;
  volume: number;
}

export class LanClientAudioPlayer {
  private context: AudioContext | null = null;
  private node: AudioWorkletNode | null = null;
  private config: PlaybackConfig = { driftToleranceMs: 15, muted: false, volume: 1 };
  private pending: LanClientAudioFrameEvent[] = [];

  /** 每次握手独占音频上下文，旧加载任务在重新连接后不能接管新节点。 */
  async start(
    config: PlaybackConfig,
    onMetrics: (metrics: LanClientAudioMetrics) => void,
  ): Promise<void> {
    this.stop();
    this.config = config;
    const context = new AudioContext({ sampleRate: 48000, latencyHint: "interactive" });
    this.context = context;
    try {
      if (context.state === "suspended") await context.resume();
      if (context !== this.context) return;
      await context.audioWorklet.addModule(lanPlaybackWorkletUrl);
      if (context !== this.context) return;
      const node = new AudioWorkletNode(context, "lan-playback-processor", {
        numberOfInputs: 0, numberOfOutputs: 1, outputChannelCount: [2],
      });
      node.port.onmessage = ({ data }) => {
        if (this.node !== node || data?.type !== "metrics") return;
        onMetrics({
          syncState: data.syncState,
          driftMs: data.driftMs,
          bufferFillMs: data.bufferFillMs,
          droppedFrames: data.droppedFrames,
          underruns: data.underruns,
          hardResyncCount: data.hardResyncCount,
        });
      };
      this.node = node;
      this.postConfig();
      context.addEventListener("sinkchange", this.resetBuffer);
      node.connect(context.destination);
    } catch (error) {
      if (this.context !== context) return;
      this.stop();
      throw error;
    }
  }

  updateConfig(config: PlaybackConfig): void {
    if (this.config.muted === config.muted && this.config.volume === config.volume &&
        this.config.driftToleranceMs === config.driftToleranceMs) return;
    this.config = config;
    this.postConfig();
  }

  private postConfig(): void {
    this.node?.port.postMessage({ type: "config", ...this.config });
  }

  readonly resetBuffer = () => {
    this.pending.length = 0;
    this.node?.port.postMessage({ type: "clear" });
  };

  pushFrame(frame: LanClientAudioFrameEvent, timeline: LanAudioTimeline): void {
    if (!this.context || frame.sampleCount <= 0 || frame.sampleCount > 960 ||
        frame.payload?.byteLength !== frame.sampleCount * 4) return;
    if (!this.node) {
      if (this.pending.length >= 10) this.pending.shift();
      this.pending.push(frame);
      return;
    }
    if (this.pending.length > 0) {
      for (const previous of this.pending) this.schedule(previous, timeline);
      this.pending.length = 0;
    }
    this.schedule(frame, timeline);
  }

  private schedule(frame: LanClientAudioFrameEvent, timeline: LanAudioTimeline): void {
    const ctx = this.context;
    if (!ctx || !this.node) return;
    const targetAudioTimeSec = timeline.toAudioSec(ctx, frame.playAtClientUs);
    if (targetAudioTimeSec === null || !Number.isFinite(targetAudioTimeSec)) return;
    const raw = frame.payload;
    const buffer = raw.buffer instanceof ArrayBuffer && raw.byteLength === raw.buffer.byteLength
      ? raw.buffer : new Uint8Array(raw).buffer;
    this.node.port.postMessage({
      type: "frame", buffer, targetAudioTimeSec, epoch: frame.epoch, seq: frame.seq,
      discontinuous: (frame.flags & 0x02) !== 0,
    }, [buffer]);
  }

  stop(): void {
    this.pending.length = 0;
    const ctx = this.context;
    this.context = null;
    this.node?.disconnect();
    this.node?.port.close();
    this.node = null;
    if (ctx) {
      ctx.removeEventListener("sinkchange", this.resetBuffer);
      void ctx.close().catch(() => {});
    }
  }
}
