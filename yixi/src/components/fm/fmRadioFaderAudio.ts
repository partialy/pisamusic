export type FaderDetentType = "up" | "down" | "limit";

const CLICK_THROTTLE_MS = 28;
const LIMIT_THROTTLE_MS = 90;

export class FmRadioFaderAudio {
  private ctx: AudioContext | null = null;
  private enabled = true;
  private lastClickMs = 0;

  setEnabled(enabled: boolean): void {
    this.enabled = enabled;
  }

  isEnabled(): boolean {
    return this.enabled;
  }

  ensureContext(): AudioContext | null {
    if (typeof window === "undefined") return null;
    const AudioCtx =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return null;
    if (!this.ctx) {
      this.ctx = new AudioCtx();
    }
    if (this.ctx.state === "suspended") {
      this.ctx.resume().catch(() => {});
    }
    return this.ctx;
  }

  playDetent(type: FaderDetentType = "up"): void {
    if (!this.enabled) return;
    const nowMs = typeof performance !== "undefined" ? performance.now() : Date.now();
    const minGap = type === "limit" ? LIMIT_THROTTLE_MS : CLICK_THROTTLE_MS;
    if (nowMs - this.lastClickMs < minGap) return;
    this.lastClickMs = nowMs;

    const ctx = this.ensureContext();
    if (!ctx) return;

    const now = ctx.currentTime;
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = type === "limit" ? "triangle" : "sine";

    const fStart = type === "up" ? 1680 : type === "down" ? 1280 : 420;
    const fEnd = type === "up" ? 520 : type === "down" ? 390 : 140;
    osc.frequency.setValueAtTime(fStart, now);
    osc.frequency.exponentialRampToValueAtTime(fEnd, now + 0.016);

    gain.gain.setValueAtTime(0.001, now);
    gain.gain.linearRampToValueAtTime(type === "limit" ? 0.14 : 0.22, now + 0.002);
    gain.gain.exponentialRampToValueAtTime(0.0008, now + 0.022);

    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(now);
    osc.stop(now + 0.025);

    const bufLen = Math.max(1, Math.floor(ctx.sampleRate * 0.012));
    const buf = ctx.createBuffer(1, bufLen, ctx.sampleRate);
    const data = buf.getChannelData(0);
    for (let i = 0; i < bufLen; i++) {
      data[i] = (Math.random() * 2 - 1) * Math.exp(-i / (bufLen * 0.32));
    }
    const noise = ctx.createBufferSource();
    noise.buffer = buf;

    const filter = ctx.createBiquadFilter();
    filter.type = "bandpass";
    filter.frequency.value = type === "up" ? 3200 : type === "down" ? 2400 : 1100;
    filter.Q.value = 2.4;

    const nGain = ctx.createGain();
    nGain.gain.value = type === "limit" ? 0.1 : 0.15;

    noise.connect(filter);
    filter.connect(nGain);
    nGain.connect(ctx.destination);
    noise.start(now);
  }

  dispose(): void {
    if (this.ctx) {
      const target = this.ctx;
      this.ctx = null;
      if (target.state !== "closed") {
        target.close().catch(() => {});
      }
    }
  }
}
