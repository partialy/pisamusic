import lanPlaybackWorkletUrl from "@/utils/lanLink/lanPlaybackWorklet.js?url&no-inline";

export interface LanClientAudioFrameEvent {
  epoch: number;
  seq: number;
  flags: number;
  sampleCount: number;
  playAtClientUs: number;
  leadUs: number;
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

/**
 * 桌面端（yixi）子设备低延迟 AudioWorklet 播放器。
 * 通过主进程计算好的 leadUs（目标出声时刻距当前的微秒差），避开跨进程单调时钟原点差异。
 */
export class LanClientAudioPlayer {
  private context: AudioContext | null = null;
  private workletNode: AudioWorkletNode | null = null;
  private initPromise: Promise<boolean> | null = null;
  private onMetrics: ((m: LanClientAudioMetrics) => void) | null = null;
  private driftToleranceMs = 20;
  private muted = false;
  private volume = 1;

  async start(options?: {
    driftToleranceMs?: number;
    muted?: boolean;
    volume?: number;
    onMetrics?: (m: LanClientAudioMetrics) => void;
  }): Promise<boolean> {
    if (options?.driftToleranceMs !== undefined) this.driftToleranceMs = options.driftToleranceMs;
    if (options?.muted !== undefined) this.muted = options.muted;
    if (options?.volume !== undefined) this.volume = options.volume;
    if (options?.onMetrics) this.onMetrics = options.onMetrics;

    if (this.workletNode && this.context) {
      if (this.context.state === "suspended") await this.context.resume().catch(() => {});
      this.pushConfig();
      return true;
    }
    if (this.initPromise) return this.initPromise;

    this.initPromise = (async () => {
      try {
        const AudioCtx = window.AudioContext || (window as any).webkitAudioContext;
        const ctx: AudioContext = new AudioCtx({ sampleRate: 48000, latencyHint: "interactive" });
        await ctx.audioWorklet.addModule(lanPlaybackWorkletUrl);
        const node = new AudioWorkletNode(ctx, "lan-playback-processor", {
          numberOfInputs: 0,
          numberOfOutputs: 1,
          outputChannelCount: [2],
        });
        node.port.onmessage = (e) => {
          const msg = e.data;
          if (msg?.type === "metrics" && this.onMetrics) {
            this.onMetrics({
              syncState: msg.syncState,
              driftMs: msg.driftMs,
              bufferFillMs: msg.bufferFillMs,
              droppedFrames: msg.droppedFrames,
              underruns: msg.underruns,
              hardResyncCount: msg.hardResyncCount,
            });
          }
        };
        node.connect(ctx.destination);
        this.context = ctx;
        this.workletNode = node;
        if (ctx.state === "suspended") await ctx.resume().catch(() => {});
        this.pushConfig();
        return true;
      } catch (err) {
        console.warn("[LanClientAudioPlayer] 初始化失败:", err);
        this.stop();
        return false;
      } finally {
        this.initPromise = null;
      }
    })();

    return this.initPromise;
  }

  updateConfig(cfg: { driftToleranceMs?: number; muted?: boolean; volume?: number }): void {
    if (cfg.driftToleranceMs !== undefined) this.driftToleranceMs = cfg.driftToleranceMs;
    if (cfg.muted !== undefined) this.muted = cfg.muted;
    if (cfg.volume !== undefined) this.volume = cfg.volume;
    this.pushConfig();
  }

  resetBuffer(): void {
    this.workletNode?.port.postMessage({ type: "clear" });
  }

  pushFrame(frame: LanClientAudioFrameEvent): void {
    const ctx = this.context;
    const node = this.workletNode;
    if (!ctx || !node || !frame.payload) return;

    const raw = frame.payload instanceof Uint8Array ? frame.payload : new Uint8Array(frame.payload);
    const copy = raw.slice();
    const outLatencySec = (ctx.outputLatency || ctx.baseLatency || 0.02);
    const targetAudioTimeSec = ctx.currentTime + outLatencySec + frame.leadUs / 1_000_000;
    const discontinuous = (frame.flags & 0x02) !== 0;

    node.port.postMessage(
      {
        type: "frame",
        buffer: copy.buffer,
        targetAudioTimeSec,
        discontinuous,
      },
      [copy.buffer],
    );
  }

  stop(): void {
    try {
      this.workletNode?.disconnect();
    } catch {}
    this.workletNode = null;
    const ctx = this.context;
    this.context = null;
    if (ctx) {
      void ctx.close().catch(() => {});
    }
  }

  private pushConfig(): void {
    this.workletNode?.port.postMessage({
      type: "config",
      driftToleranceMs: this.driftToleranceMs,
      muted: this.muted,
      volume: this.volume,
    });
  }
}
