import Meyda from "meyda";
export const BAND_EDGES = [20, 60, 250, 500, 2000, 4000, Infinity] as const;
export class Spectrum {
  readonly size: number;
  private gain: number;
  constructor(size: number) {
    if (size < 2 || (size & (size - 1))) throw new RangeError("FFT size");
    this.size = size;
    // Meyda uses a symmetric Hann window (N-1 denominator).
    this.gain = (size - 1) / 2;
  }
  analyze(samples: Float32Array) {
    if (samples.length !== this.size) throw new RangeError("window size");
    Meyda.bufferSize = this.size;
    Meyda.windowingFunction = "hanning";
    const result = Meyda.extract("complexSpectrum", samples) as { real: number[]; imag: number[] };
    if (!result) throw new Error("Meyda spectrum unavailable");
    return Float32Array.from({ length: this.size / 2 + 1 }, (_, i) =>
      Math.hypot(result.real[i], result.imag[i]) / this.gain * (i === 0 || i === this.size / 2 ? 1 : 2));
  }
}

export function bandEnergy(spectrum: Float32Array, rate: number, fft: number) {
  const result = new Float32Array(BAND_EDGES.length - 1);
  for (let i = 1; i < spectrum.length; i++) {
    const hz = i * rate / fft;
    const band = BAND_EDGES.findIndex((edge, k) => k > 0 && hz < edge) - 1;
    if (band >= 0 && hz >= BAND_EDGES[0]) result[band] += spectrum[i] ** 2 / 3;
  }
  return result.map(Math.sqrt);
}
export function levels(samples: Float32Array, right?: Float32Array) {
  let power = 0, peak = 0;
  for (let i = 0; i < samples.length; i++) {
    const x = samples[i], y = right?.[i] ?? x;
    power += (x * x + y * y) / 2; peak = Math.max(peak, Math.abs(x), Math.abs(y));
  }
  const rms = Math.sqrt(power / Math.max(1, samples.length));
  return { rms, peak, rmsDb: Math.max(-120, 20 * Math.log10(Math.max(1e-6, rms))) };
}
export class Envelope {
  value = 0;
  readonly attack: number;
  readonly release: number;
  constructor(attack = .025, release = .25) { this.attack = attack; this.release = release; }
  update(target: number, dt: number) {
    const coefficient = Math.exp(-dt / (target > this.value ? this.attack : this.release));
    return this.value = target + (this.value - target) * coefficient;
  }
}
