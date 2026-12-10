import { ODF, peakPick, combTempo, beatTrack } from "@audio/beat";

/** Streaming adapter: reuse the calibrated stereo spectrum; delegate peak picking,
 * tempo and beat-grid inference to @audio/beat without a second FFT. */
export class RhythmAnalyzer {
  private previous: Float32Array | null = null;
  private odf: number[] = [];
  private peaks: number[] = [];
  private lastPeak = -Infinity;
  private lastEstimate = -Infinity;
  private bpm: number | null = null;
  private confidence = 0;
  private anchor: number | null = null;
  private lastBeat = -Infinity;
  readonly rate: number;
  readonly size: number;
  readonly hop: number;
  constructor(rate: number, size: number, hop: number) {
    this.rate = rate; this.size = size; this.hop = hop;
  }
  update(spectrum: Float32Array, time: number, rms: number) {
    const dt = this.hop / this.rate;
    const log = spectrum.map(x => Math.log1p(x * 100));
    let flux = 0;
    if (this.previous && rms > .001) {
      for (let i = 1; i < log.length; i++) flux += Math.max(0, log[i] - this.previous[i]);
      flux /= log.length;
    }
    this.previous = log;
    this.odf.push(flux);
    while (this.odf.length > Math.ceil(12 / dt)) this.odf.shift();
    const recent = Float64Array.from(this.odf.slice(-18));
    // One frame lookahead; mark a newly confirmed event only once.
    const peakTime = time - dt;
    const onset = recent.length >= 3 && recent[recent.length - 2] > .0005 &&
      peakTime - this.lastPeak >= .10 &&
      peakPick(recent, { fs: this.rate, hopSize: this.hop, delta: 1.4 }).some(t =>
        Math.abs(t - (recent.length - 2) * dt) < dt / 2);
    if (onset) { this.lastPeak = peakTime; this.peaks.push(peakTime); }
    this.peaks = this.peaks.filter(t => time - t <= 12);
    if (time - this.lastPeak > 2) {
      this.bpm = null; this.confidence = 0; this.anchor = null;
    } else if (this.peaks.length >= 4 && this.odf.length * dt >= 3 && time - this.lastEstimate >= .5) {
      this.lastEstimate = time;
      const odf = Float64Array.from(this.odf);
      const opts = { fs: this.rate, hopSize: this.hop, frameSize: this.size,
        [ODF]: { odf, nFrames: odf.length, fs: this.rate, hopSize: this.hop, frameSize: this.size } };
      const estimate = combTempo(null, opts);
      if (estimate.bpm > 0 && estimate.confidence > 0) {
        const grid = beatTrack(null, { ...opts, bpm: estimate.bpm });
        const start = time - (odf.length - 1) * dt;
        const period = 60 / estimate.bpm;
        const beats = Array.from(grid.beats, t => start + t);
        // Library comb confidence is normalized to its best candidate. Report
        // observed peak/grid agreement instead of presenting that as certainty.
        const matched = this.peaks.filter(p => beats.some(b => Math.abs(p - b) <= Math.max(dt * 2, period * .12))).length;
        this.confidence = matched / this.peaks.length * Math.min(1, this.peaks.length / 6);
        this.bpm = this.confidence >= .45 ? estimate.bpm : null;
        this.anchor = this.bpm !== null ? (beats[beats.length - 1] ?? null) : null;
      } else { this.bpm = null; this.confidence = 0; this.anchor = null; }
    }
    const period = this.bpm === null ? null : 60 / this.bpm;
    const phase = period !== null && this.anchor !== null
      ? (((time - this.anchor) / period) % 1 + 1) % 1 : null;
    const beat = onset && period !== null && this.anchor !== null &&
      Math.abs((peakTime - this.anchor) / period - Math.round((peakTime - this.anchor) / period)) <= .15 &&
      peakTime - this.lastBeat >= period * .5;
    if (beat) this.lastBeat = peakTime;
    return { flux, onset, beat, bpm: this.bpm, confidence: this.bpm === null ? 0 : this.confidence, phase };
  }
}
