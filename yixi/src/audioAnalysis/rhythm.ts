/** 正向对数谱通量 + 自适应背景阈值，最短起音间隔 100ms。 */
export class OnsetDetector {
  private previous: Float32Array | null = null;
  private baseline = 0;
  private last = -Infinity;
  update(spectrum: Float32Array, time: number, rms: number) {
    const log = spectrum.map(x => Math.log1p(x * 100));
    let flux = 0;
    if (this.previous) for (let i = 1; i < log.length; i++) flux += Math.max(0, log[i] - this.previous[i]);
    flux /= log.length;
    const threshold = Math.max(.003, this.baseline * 2.8);
    const onset = rms > .001 && flux > threshold && time - this.last >= .10;
    this.previous = log;
    this.baseline = .94 * this.baseline + .06 * flux;
    if (onset) this.last = time;
    return { flux, onset };
  }
}
/** 近期起音间隔投票，保留未知节拍；不是所有音乐均存在稳定节奏。 */
export class BeatTracker {
  private times: number[] = [];
  private bpm: number | null = null;
  update(time: number, onset: boolean) {
    this.times = this.times.filter(t => time - t <= 12);
    if (onset) this.times.push(time);
    const intervals = this.times.slice(1).map((t, i) => t - this.times[i]).filter(d => d >= .25 && d <= 1.5);
    let confidence = 0;
    if (intervals.length >= 3 && time - (this.times[this.times.length - 1] ?? -Infinity) < 2) {
      const candidates = intervals.map(d => {
        let bpm = 60 / d;
        while (bpm < 60) bpm *= 2;
        while (bpm > 200) bpm /= 2;
        return bpm;
      });
      const best = candidates.reduce((a, b) => candidates.filter(c => Math.abs(c - a) <= a * .045).length >=
        candidates.filter(c => Math.abs(c - b) <= b * .045).length ? a : b);
      const cluster = candidates.filter(c => Math.abs(c - best) <= best * .045);
      confidence = cluster.length / Math.max(1, this.times.length - 1) * Math.min(1, intervals.length / 6);
      if (confidence >= .45) {
        const target = cluster.reduce((a, b) => a + b, 0) / cluster.length;
        this.bpm = this.bpm !== null && Math.abs(this.bpm - target) < target * .12 ? this.bpm * .8 + target * .2 : target;
      } else this.bpm = null;
    } else this.bpm = null;
    const period = this.bpm === null ? null : 60 / this.bpm;
    const last = this.times[this.times.length - 1];
    const beat = onset && period !== null && last !== undefined && this.times.length > 1 &&
      Math.abs((last - this.times[this.times.length - 2]) / period - Math.round((last - this.times[this.times.length - 2]) / period)) < .15;
    return { bpm: this.bpm, confidence: this.bpm === null ? 0 : confidence, beat,
      phase: period !== null && last !== undefined ? ((time - last) / period) % 1 : null };
  }
}
