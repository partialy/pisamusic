export const BAND_EDGES = [20, 60, 250, 500, 2000, 4000, Infinity] as const;
export class Spectrum {
  private re: Float64Array;
  private im: Float64Array;
  private window: Float64Array;
  private gain: number;
  readonly size: number;
  constructor(size: number) {
    this.size = size;
    if (size < 2 || (size & (size - 1))) throw new RangeError("FFT size");
    this.re = new Float64Array(size); this.im = new Float64Array(size);
    this.window = Float64Array.from({ length: size }, (_, i) => .5 - .5 * Math.cos(2 * Math.PI * i / size));
    this.gain = this.window.reduce((a, b) => a + b, 0);
  }
  analyze(samples: Float32Array) {
    const n = this.size, re = this.re, im = this.im;
    if (samples.length !== n) throw new RangeError("window size");
    for (let i = 0, j = 0; i < n; i++) {
      re[j] = samples[i] * this.window[i]; im[j] = 0;
      let bit = n >> 1;
      while (bit && (j & bit)) { j ^= bit; bit >>= 1; }
      j ^= bit;
    }
    for (let len = 2; len <= n; len *= 2) {
      for (let j = 0; j < len / 2; j++) {
        const angle = -2 * Math.PI * j / len, c = Math.cos(angle), s = Math.sin(angle);
        for (let i = j; i < n; i += len) {
          const k = i + len / 2, r = re[k] * c - im[k] * s, m = re[k] * s + im[k] * c;
          re[k] = re[i] - r; im[k] = im[i] - m; re[i] += r; im[i] += m;
        }
      }
    }
    return Float32Array.from({ length: n / 2 + 1 }, (_, i) =>
      Math.hypot(re[i], im[i]) / this.gain * (i === 0 || i === n / 2 ? 1 : 2));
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
