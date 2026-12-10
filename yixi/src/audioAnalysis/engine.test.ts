import { describe, expect, it } from "vitest";
import { PcmRing } from "./pcmRing";
import { Spectrum, bandEnergy, levels, Envelope } from "./signal";
import { AnalysisEngine, type AnalysisFrame } from "./engine";
import { RhythmAnalyzer } from "./rhythm";
describe("音频分析纯算法", () => {
  it("环形缓冲区跨界、覆盖与窗口消费", () => {
    const r = new PcmRing(4);
    r.push([1, 2, 3]); r.consume(2); r.push([4, 5, 6, 7]);
    expect(Array.from(r.peek(4)!)).toEqual([4, 5, 6, 7]);
    expect(r.dropped).toBe(1); expect(r.peek(5)).toBeNull();
    r.clear(); expect(r.size).toBe(0);
  });
  it.each([125, 1000, 8000])("正弦波 %i Hz 频点及能量", hz => {
    const rate = 32000, n = 2048;
    const wave = Float32Array.from({length:n}, (_, i) => Math.sin(2 * Math.PI * hz * i / rate));
    const spectrum = new Spectrum(n).analyze(wave);
    expect(spectrum.indexOf(Math.max(...spectrum)) * rate / n).toBeCloseTo(hz, 0);
    const bands = bandEnergy(spectrum, rate, n);
    expect(bands.indexOf(Math.max(...bands))).toBe(hz === 125 ? 1 : hz === 1000 ? 3 : 5);
    expect(levels(wave).rms).toBeCloseTo(Math.SQRT1_2, 3);
  });
  it("反相立体声不抵消频谱和 RMS", () => {
    const e = new AnalysisEngine(32000);
    const wave = Float32Array.from({length:2048}, (_, i) => Math.sin(2 * Math.PI * 1000 * i / 32000));
    e.push(wave, f => {
      expect(f.rms).toBeCloseTo(Math.SQRT1_2, 3);
      expect(f.spectrum.indexOf(Math.max(...f.spectrum))).toBe(64);
      expect(f.peak).toBeCloseTo(1);
    }, wave.map(x => -x));
  });
  it("包络 Attack 快于 Release", () => {
    const e = new Envelope(.02, .2);
    expect(e.update(1, .02)).toBeCloseTo(1 - Math.exp(-1));
    expect(e.update(0, .02)).toBeGreaterThan(.5);
  });
  it.each([90, 120, 150])("脉冲 PCM 识别 %i BPM", bpm => {
    const rate = 24000, e = new AnalysisEngine(rate);
    let last: AnalysisFrame | undefined; let onsets = 0;
    for (let offset = 0; offset < rate * 10; offset += 512) {
      const data = Float32Array.from({ length: 512 }, (_, i) => {
        const t = (offset + i) / rate, phase = t % (60 / bpm);
        return phase < .025 ? Math.sin(2 * Math.PI * 700 * t) * (1 - phase / .025) : 0;
      });
      e.push(data, f => { last = f; if (f.onset) onsets++; });
    }
    expect(onsets).toBeGreaterThan(10);
    expect(last?.bpm).not.toBeNull(); expect(Math.abs(last!.bpm! - bpm)).toBeLessThan(3);
    expect(last!.confidence).toBeGreaterThan(.7);
    expect(e.timeline().length).toBeLessThanOrEqual(2048);
  });
  it("静音和过期节拍不产生虚假 BPM", () => {
    const b = new RhythmAnalyzer(48000, 2048, 512);
    expect(b.update(new Float32Array(1025), 20, 0).bpm).toBeNull();
    const e = new AnalysisEngine(48000); e.push(new Float32Array(4096), f => {
      expect(f.onset).toBe(false); expect(f.bpm).toBeNull(); expect(f.rms).toBe(0);
    });
  });

  it("Meyda Hann calibration preserves unit amplitude and Nyquist", () => {
    const n = 2048, fft = new Spectrum(n);
    const sinus = Float32Array.from({ length: n }, (_, i) => Math.sin(2 * Math.PI * 64 * i / n));
    expect(fft.analyze(sinus)[64]).toBeCloseTo(1, 3);
    expect(fft.analyze(new Float32Array(n).fill(1))[0]).toBeCloseTo(1, 3);
    expect(fft.analyze(Float32Array.from({length:n}, (_, i) => i % 2 ? -1 : 1))[n / 2]).toBeCloseTo(1, 3);
  });
  it("expires a locked BPM during silence without fabricating new beats", () => {
    const rate = 24000, e = new AnalysisEngine(rate);
    let last: AnalysisFrame | undefined, beats = 0;
    for (let offset = 0; offset < rate * 7; offset += 512) {
      const data = Float32Array.from({length:512}, (_, i) => {
        const t = (offset + i) / rate, p = t % .5;
        return p < .025 ? Math.sin(2 * Math.PI * 700 * t) * (1 - p / .025) : 0;
      });
      e.push(data, f => { last = f; if (f.beat) beats++; });
    }
    expect(last?.bpm).toBeCloseTo(120, -1);
    expect(beats).toBeGreaterThan(2);
    for (let i = 0; i < 150; i++) e.push(new Float32Array(512), f => { last = f; });
    expect(last?.bpm).toBeNull(); expect(last?.confidence).toBe(0); expect(last?.phase).toBeNull();
    expect(last?.beat).toBe(false);
  });
});
