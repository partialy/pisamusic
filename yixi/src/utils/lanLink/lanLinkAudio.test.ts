import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { describe, expect, it } from "vitest";

function loadWorkletClasses() {
  const registered: Record<string, any> = {};
  const ctx: any = {
    sampleRate: 48000,
    currentTime: 0,
    Float32Array,
    Int16Array,
    Uint8Array,
    Math,
    Number,
    AudioWorkletProcessor: class {
      port = { onmessage: null as any, postMessage: () => {} };
    },
    registerProcessor: (name: string, cls: any) => {
      registered[name] = cls;
    },
  };
  vm.createContext(ctx);
  const playbackCode = fs.readFileSync(path.resolve(__dirname, "lanPlaybackWorklet.js"), "utf8");
  const captureCode = fs.readFileSync(path.resolve(__dirname, "lanCaptureWorklet.js"), "utf8");
  vm.runInContext(playbackCode, ctx);
  vm.runInContext(captureCode, ctx);
  return {
    ctx,
    LanJitterBuffer: vm.runInContext("LanJitterBuffer", ctx),
    LanCaptureProcessor: registered["lan-capture-processor"],
  };
}

function makeInt16Pcm(sampleCount: number, value: number): Int16Array {
  const pcm = new Int16Array(sampleCount * 2);
  for (let i = 0; i < sampleCount; i++) {
    pcm[i * 2] = value;
    pcm[i * 2 + 1] = value;
  }
  return pcm;
}

describe("lanCaptureWorklet 4-point Hermite and smooth delay resize", () => {
  it("resamples 44.1kHz to 48kHz and keeps buffered audio when syncBufferMs changes", () => {
    const { ctx, LanCaptureProcessor } = loadWorkletClasses();
    ctx.sampleRate = 44100;
    const cap = new LanCaptureProcessor();
    const emitted: any[] = [];
    cap.port.postMessage = (msg: any) => emitted.push(msg);
    cap.port.onmessage({
      data: { type: "config", active: true, epoch: 1, revision: 1, playing: true, syncBufferMs: 80, calibrationTone: false },
    });

    const inL = new Float32Array(128).fill(0.5);
    const inR = new Float32Array(128).fill(-0.5);
    const outL = new Float32Array(128);
    const outR = new Float32Array(128);
    for (let b = 0; b < 345; b++) {
      cap.process([[inL, inR]], [[outL, outR]]);
      ctx.currentTime += 128 / 44100;
    }
    expect(emitted.length).toBeGreaterThan(190);

    // 同一 epoch 下调整 syncBufferMs，不应重置本地延迟队列
    cap.port.onmessage({
      data: { type: "config", active: true, epoch: 1, revision: 2, playing: true, syncBufferMs: 100, calibrationTone: false },
    });
    cap.process([[inL, inR]], [[outL, outR]]);
    expect(Math.abs(outL[127])).toBeGreaterThan(0.1);
  });
});

describe("lanPlaybackWorklet LanJitterBuffer", () => {
  it("holds silence until target playAt time then transitions to SYNCED", () => {
    const { LanJitterBuffer } = loadWorkletClasses();
    const jb = new LanJitterBuffer(48000);
    jb.pushFrame(makeInt16Pcm(240, 16384), 0.1, 1, 0, false);

    const outL = new Float32Array(240);
    const outR = new Float32Array(240);
    jb.render(outL, outR, 0.05);
    expect(jb.metrics().syncState).toBe("BUFFERING");
    expect(outL[0]).toBe(0);

    jb.render(outL, outR, 0.1);
    expect(jb.metrics().syncState).toBe("SYNCED");
    expect(outL[0]).toBeCloseTo(0.5, 3);
    expect(jb.available).toBe(0);
  });

  it("conceals short gaps with silence and uses gentle PI soft resample", () => {
    const { LanJitterBuffer } = loadWorkletClasses();
    const jb = new LanJitterBuffer(48000);
    jb.pushFrame(makeInt16Pcm(240, 10000), 0.100, 1, 0, false);
    // 跳过 seq=1，模拟 1 帧短缺口
    jb.pushFrame(makeInt16Pcm(240, 10000), 0.110, 1, 2, false);
    jb.pushFrame(makeInt16Pcm(240, 10000), 0.115, 1, 3, false);
    jb.pushFrame(makeInt16Pcm(240, 10000), 0.120, 1, 4, false);
    for (let s = 5; s <= 12; s++) {
      jb.pushFrame(makeInt16Pcm(240, 10000), 0.100 + s * 0.005, 1, s, false);
    }

    expect(jb.droppedFrames).toBe(1);
    // 12 帧有效 + 1 帧静音补齐 = 3120 样本
    expect(jb.available).toBe(3120);

    const outL = new Float32Array(240);
    const outR = new Float32Array(240);
    jb.render(outL, outR, 0.100);
    // 滞后 4ms -> 温柔加速追赶（<= 1.001）
    jb.render(outL, outR, 0.109);
    expect(jb.metrics().syncState).toBe("SYNCED");
    expect(jb.speed).toBeGreaterThan(1.0);
    expect(jb.speed).toBeLessThanOrEqual(1.001);

    // 滞后 > 15ms -> 触发硬纠偏
    jb.render(outL, outR, 0.140);
    expect(jb.metrics().syncState).toBe("RESYNCING");
    expect(jb.metrics().hardResyncCount).toBeGreaterThanOrEqual(1);
  });

  it("counts single underrun on drain and resets playback cleanly", () => {
    const { LanJitterBuffer } = loadWorkletClasses();
    const jb = new LanJitterBuffer(48000);
    jb.pushFrame(makeInt16Pcm(300, 8000), 0.100, 1, 0, false);

    const outL = new Float32Array(240);
    const outR = new Float32Array(240);
    jb.render(outL, outR, 0.100);
    expect(jb.metrics().underruns).toBe(0);

    jb.render(outL, outR, 0.105);
    expect(jb.metrics().syncState).toBe("BUFFERING");
    expect(jb.metrics().underruns).toBe(1);

    jb.render(outL, outR, 0.110);
    expect(jb.metrics().underruns).toBe(1);
  });
});
