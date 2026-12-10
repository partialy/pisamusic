/** 单声道定长 PCM 环：保留最新样本，明确统计覆盖丢失。 */
export class PcmRing {
  private data: Float32Array;
  private read = 0;
  private count = 0;
  dropped = 0;
  readonly capacity: number;
  constructor(capacity: number) {
    this.capacity = capacity;
    if (!Number.isInteger(capacity) || capacity < 1) throw new RangeError("capacity");
    this.data = new Float32Array(capacity);
  }
  get size() { return this.count; }
  push(samples: ArrayLike<number>) {
    for (let i = 0; i < samples.length; i++) {
      if (this.count === this.capacity) {
        this.read = (this.read + 1) % this.capacity;
        this.count--; this.dropped++;
      }
      this.data[(this.read + this.count++) % this.capacity] = samples[i];
    }
  }
  peek(length: number): Float32Array | null {
    if (!Number.isInteger(length) || length > this.count || length < 0) return null;
    return Float32Array.from({ length }, (_, i) => this.data[(this.read + i) % this.capacity]);
  }
  consume(length: number) {
    const n = Math.max(0, Math.min(Math.floor(length), this.count));
    this.read = (this.read + n) % this.capacity; this.count -= n;
  }
  clear() { this.read = this.count = this.dropped = 0; }
}
