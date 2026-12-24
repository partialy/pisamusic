export type DesktopCaptureSource = "system" | "mic";

const TARGET_SAMPLE_RATE = 8000;
export const PCM_BYTES_PER_SECOND = TARGET_SAMPLE_RATE * 2;
const MAX_SAMPLES = TARGET_SAMPLE_RATE * 15;

/**
 * 桌面端音频采集器：
 * - 支持「系统声音（Windows WASAPI 环回）」与「麦克风」双模式；
 * - 实时线性重采样为 8 kHz 单声道 s16le 裸 PCM，并输出平滑 RMS 振幅（0..1）驱动雷达动效。
 */
export class DesktopPcmRecorder {
  private stream: MediaStream | null = null;
  private audioCtx: AudioContext | null = null;
  private sourceNode: MediaStreamAudioSourceNode | null = null;
  private processorNode: ScriptProcessorNode | null = null;
  private silentGain: GainNode | null = null;
  private samples: number[] = [];
  private active = false;

  async start(
    captureSource: DesktopCaptureSource,
    onAmplitude: (value: number) => void,
  ): Promise<void> {
    this.stop();
    let stream: MediaStream;
    if (captureSource === "system") {
      const displayStream = await navigator.mediaDevices.getDisplayMedia({
        audio: true,
        video: true,
      });
      // 立即释放仅用于满足 getDisplayMedia 协议的视频轨，仅保留系统音频环回轨
      for (const track of displayStream.getVideoTracks()) {
        track.stop();
        displayStream.removeTrack(track);
      }
      if (displayStream.getAudioTracks().length === 0) {
        displayStream.getTracks().forEach((t) => t.stop());
        throw new Error("未检测到可用的系统音频输出，请切换为麦克风收音");
      }
      stream = displayStream;
    } else {
      stream = await navigator.mediaDevices.getUserMedia({
        audio: {
          echoCancellation: false,
          noiseSuppression: false,
          autoGainControl: false,
          channelCount: 1,
        },
        video: false,
      });
    }

    this.stream = stream;
    const AudioCtx =
      window.AudioContext || (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    const ctx = new AudioCtx();
    this.audioCtx = ctx;
    const sourceNode = ctx.createMediaStreamSource(stream);
    const processor = ctx.createScriptProcessor(4096, 1, 1);
    const silentGain = ctx.createGain();
    silentGain.gain.value = 0;

    this.sourceNode = sourceNode;
    this.processorNode = processor;
    this.silentGain = silentGain;
    this.samples = [];
    this.active = true;

    const inputRate = ctx.sampleRate || 48000;
    const ratio = inputRate / TARGET_SAMPLE_RATE;

    processor.onaudioprocess = (event) => {
      if (!this.active) return;
      const input = event.inputBuffer.getChannelData(0);
      if (!input || input.length === 0) return;

      let sumSq = 0;
      for (let i = 0; i < input.length; i++) {
        sumSq += input[i] * input[i];
      }
      const rms = Math.sqrt(sumSq / input.length);
      onAmplitude(Math.min(1, rms * 5.2));

      if (this.samples.length >= MAX_SAMPLES) return;
      const outLength = Math.floor(input.length / ratio);
      for (let i = 0; i < outLength && this.samples.length < MAX_SAMPLES; i++) {
        const idx = i * ratio;
        const low = Math.floor(idx);
        const high = Math.min(low + 1, input.length - 1);
        const frac = idx - low;
        const sample = input[low] * (1 - frac) + input[high] * frac;
        this.samples.push(Math.max(-1, Math.min(1, sample)));
      }
    };

    sourceNode.connect(processor);
    processor.connect(silentGain);
    silentGain.connect(ctx.destination);
  }

  getByteLength(): number {
    return this.samples.length * 2;
  }

  snapshotBase64(windowSeconds: number): string {
    const count = Math.min(this.samples.length, windowSeconds * TARGET_SAMPLE_RATE);
    if (count === 0) return "";
    const startIndex = this.samples.length - count;
    const buffer = new ArrayBuffer(count * 2);
    const view = new DataView(buffer);
    for (let i = 0; i < count; i++) {
      const s = this.samples[startIndex + i];
      const int16 = s < 0 ? Math.round(s * 32768) : Math.round(s * 32767);
      view.setInt16(i * 2, Math.max(-32768, Math.min(32767, int16)), true);
    }
    const bytes = new Uint8Array(buffer);
    let binary = "";
    const chunkSize = 0x8000;
    for (let i = 0; i < bytes.length; i += chunkSize) {
      binary += String.fromCharCode(...bytes.subarray(i, i + chunkSize));
    }
    return btoa(binary);
  }

  stop(): void {
    this.active = false;
    try {
      this.processorNode?.disconnect();
    } catch {
      // ignore
    }
    try {
      this.sourceNode?.disconnect();
    } catch {
      // ignore
    }
    try {
      this.silentGain?.disconnect();
    } catch {
      // ignore
    }
    if (this.stream) {
      this.stream.getTracks().forEach((t) => t.stop());
    }
    if (this.audioCtx && this.audioCtx.state !== "closed") {
      void this.audioCtx.close().catch(() => {});
    }
    this.processorNode = null;
    this.sourceNode = null;
    this.silentGain = null;
    this.stream = null;
    this.audioCtx = null;
    this.samples = [];
  }
}
