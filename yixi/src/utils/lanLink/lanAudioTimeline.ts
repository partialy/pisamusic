/** 以音频设备当前输出的采样点为锚点，将音频秒数与 performance 毫秒互转。 */
export function outputOriginMs(context: AudioContext, nowMs = performance.now()): number {
  const ts = context.getOutputTimestamp?.();
  if (ts?.contextTime && ts.performanceTime && Math.abs(nowMs - ts.performanceTime) < 500) {
    return ts.performanceTime - ts.contextTime * 1000;
  }
  // 启动和切设备时可能暂时没有硬件时间戳。出声晚于渲染，逆向换算时须提前渲染。
  const latency = (context.outputLatency || 0) + (context.baseLatency || 0);
  return nowMs + ((latency || 0.02) - context.currentTime) * 1000;
}

/** 以最低往返耗时样本对齐 Electron 主进程与页面的单调时钟。帧携带绝对时间，IPC 排队不改变出声目标。 */
export class LanAudioTimeline {
  private generation = 0;
  private mainOffsetUs: number | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private active = false;

  start(readClockUs: () => Promise<number>, onFailure: (error: unknown) => void): void {
    if (this.active) return;
    this.active = true;
    const generation = ++this.generation;
    const measure = async () => {
      let minRtt = Infinity;
      const initial = this.mainOffsetUs === null;
      try {
        for (let i = 0; i < (initial ? 5 : 3); i++) {
          const start = performance.now();
          const mainUs = await readClockUs();
          const end = performance.now();
          if (generation !== this.generation) return;
          const rtt = end - start;
          if (rtt < minRtt && Number.isFinite(mainUs)) {
            minRtt = rtt;
            this.mainOffsetUs = mainUs - (start + end) * 500;
          }
        }
      } catch (error) {
        if (generation === this.generation && this.mainOffsetUs === null) onFailure(error);
      }
      if (generation === this.generation) {
        this.timer = setTimeout(measure, this.mainOffsetUs === null ? 1000 : 15000);
      }
    };
    void measure();
  }

  stop(): void {
    this.generation++;
    this.active = false;
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    this.mainOffsetUs = null;
  }

  toMainUs(context: AudioContext, sampleTimeSec: number): number | null {
    if (this.mainOffsetUs === null) return null;
    return Math.round(this.mainOffsetUs + outputOriginMs(context) * 1000 + sampleTimeSec * 1e6);
  }

  toAudioSec(context: AudioContext, playAtClientUs: number): number | null {
    if (this.mainOffsetUs === null) return null;
    return (playAtClientUs - this.mainOffsetUs - outputOriginMs(context) * 1000) / 1e6;
  }
}
