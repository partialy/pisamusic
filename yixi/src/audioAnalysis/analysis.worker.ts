import { AnalysisEngine, type AnalysisFrame, type HistoryPoint } from "./engine";
export interface AnalysisRequest {
  rate: number; reset: boolean; samples: Float32Array; right?: Float32Array;
}
export interface AnalysisResponse {
  frame: AnalysisFrame | null; history: HistoryPoint[]; frames: number; dropped: number; bufferSize: number; analysisMs: number;
}
let engine: AnalysisEngine | null = null;
const scope = self as unknown as {
  onmessage: ((event: MessageEvent<AnalysisRequest>) => void) | null;
  postMessage(value: AnalysisResponse, transfer: Transferable[]): void;
};
scope.onmessage = ({ data }) => {
  const start = performance.now();
  if (!engine || data.reset || engine.rate !== data.rate) engine = new AnalysisEngine(data.rate);
  let frame: AnalysisFrame | null = null;
  const history: HistoryPoint[] = [];
  const before = engine.ring.dropped;
  engine.push(data.samples, f => {
    frame = f;
    history.push({ time: f.time, envelope: f.envelope, flux: f.flux, onset: f.onset, beat: f.beat });
  }, data.right);
  const result: AnalysisResponse = { frame, history, frames: history.length, dropped: engine.ring.dropped - before,
    bufferSize: engine.ring.size, analysisMs: performance.now() - start };
  const latest = result.frame;
  scope.postMessage(result, latest ? [latest.waveform.buffer, latest.spectrum.buffer, latest.bands.buffer] : []);
};
