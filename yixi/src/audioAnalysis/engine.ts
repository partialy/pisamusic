import { PcmRing } from "./pcmRing";
import { Spectrum, bandEnergy, levels, Envelope } from "./signal";
import { BeatTracker, OnsetDetector } from "./rhythm";
export interface AnalysisFrame {
  sequence: number; time: number; waveform: Float32Array; spectrum: Float32Array; bands: Float32Array;
  rms: number; peak: number; rmsDb: number; envelope: number; flux: number; onset: boolean;
  beat: boolean; bpm: number | null; confidence: number; phase: number | null;
}
export type HistoryPoint = Pick<AnalysisFrame, "time" | "envelope" | "flux" | "onset" | "beat">;
export class AnalysisEngine {
  readonly ring: PcmRing;
  private fft: Spectrum;
  private rightRing: PcmRing;
  private envelope = new Envelope();
  private onset = new OnsetDetector();
  private beat = new BeatTracker();
  private sample = 0;
  private seq = 0;
  private history: HistoryPoint[] = [];
  readonly rate: number;
  readonly size: number;
  readonly hop: number;
  constructor(rate: number, size = 2048, hop = 512) {
    if (!Number.isFinite(rate) || rate <= 0 || !Number.isInteger(hop) || hop <= 0 || hop > size) throw new RangeError("analysis format");
    this.rate = rate; this.size = size; this.hop = hop;
    this.ring = new PcmRing(size * 4); this.rightRing = new PcmRing(size * 4); this.fft = new Spectrum(size);
  }
  push(samples: Float32Array, emit: (frame: AnalysisFrame) => void, right?: Float32Array) {
    if (right && right.length !== samples.length) throw new RangeError("channel length");
    const oldDropped = this.ring.dropped;
    this.ring.push(samples); this.rightRing.push(right ?? samples);
    const lost = this.ring.dropped - oldDropped;
    if (lost) { this.sample += lost; this.onset = new OnsetDetector(); this.beat = new BeatTracker(); }
    let window: Float32Array | null;
    while ((window = this.ring.peek(this.size))) {
      const time = (this.sample + this.size / 2) / this.rate;
      const other = this.rightRing.peek(this.size)!;
      const spectrum = this.fft.analyze(window), rightSpectrum = this.fft.analyze(other), level = levels(window, other);
      let correlation = 0;
      for (let i = 0; i < window.length; i++) correlation += window[i] * other[i];
      for (let i = 0; i < spectrum.length; i++) spectrum[i] = Math.hypot(spectrum[i], rightSpectrum[i]) / Math.SQRT2;
      if (correlation >= 0) for (let i = 0; i < window.length; i++) window[i] = (window[i] + other[i]) / 2;
      const onset = this.onset.update(spectrum, time, level.rms);
      const rhythm = this.beat.update(time, onset.onset);
      const frame: AnalysisFrame = { sequence: ++this.seq, time, waveform: window, spectrum,
        bands: bandEnergy(spectrum, this.rate, this.size), ...level,
        envelope: this.envelope.update(level.rms, this.hop / this.rate), ...onset, ...rhythm };
      this.history.push({ time, envelope: frame.envelope, flux: frame.flux, onset: frame.onset, beat: frame.beat });
      while (this.history.length > 2048 || this.history[0].time < time - 12) this.history.shift();
      this.sample += this.hop; this.ring.consume(this.hop); this.rightRing.consume(this.hop); emit(frame);
    }
  }
  timeline(): readonly HistoryPoint[] { return this.history.slice(); }
}
