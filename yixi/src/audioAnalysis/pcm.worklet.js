// 只复制输入；输出始终静音。一个在途消息及一个待发送块，避免无界排队。
class PisaAnalysisTap extends AudioWorkletProcessor {
  constructor() {
    super();
    this.buffer = new Float32Array(1024);
    this.right = new Float32Array(1024);
    this.used = 0;
    this.busy = false;
    this.pendingDropped = 0;
    this.batchDropped = 0;
    this.endTime = 0;
    this.channels = 0;
    this.port.onmessage = () => { this.busy = false; };
  }
  flush() {
    if (this.busy || this.used !== this.buffer.length) return;
    const data = this.buffer, right = this.right;
    this.port.postMessage({ data, right, endTime: this.endTime, dropped: this.batchDropped,
      channels: this.channels }, [data.buffer, right.buffer]);
    this.buffer = new Float32Array(1024);
    this.right = new Float32Array(1024);
    this.used = 0; this.busy = true;
  }
  process(inputs, outputs) {
    const channels = inputs[0];
    for (const output of outputs[0] || []) output.fill(0);
    if (!channels?.length) return true;
    this.flush();
    for (let i = 0; i < channels[0].length; i++) {
      if (this.used === this.buffer.length) { this.pendingDropped++; continue; }
      if (this.used === 0) {
        this.batchDropped = this.pendingDropped; this.pendingDropped = 0;
      }
      this.buffer[this.used] = channels[0][i];
      this.right[this.used++] = (channels[1] || channels[0])[i];
      this.endTime = currentTime + (i + 1) / sampleRate;
      this.channels = channels.length;
      this.flush();
    }
    return true;
  }
}
registerProcessor("pisa-analysis-tap", PisaAnalysisTap);
