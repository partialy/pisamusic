import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";
import { describe, expect, it } from "vitest";
type Packet = { data: Float32Array; right: Float32Array; dropped: number; channels: number; endTime: number };
describe("AudioWorklet 采样边界", () => {
  it("保留立体声、静音输出、限制在途消息并准确标记断点", () => {
    const packets: Packet[] = [];
    class Processor {
      port = { postMessage: (packet: Packet) => packets.push(packet), onmessage: () => {} };
    }
    let Tap!: new () => Processor & { process(inputs: Float32Array[][], outputs: Float32Array[][]): boolean };
    const source = readFileSync(new URL("./pcm.worklet.js", import.meta.url), "utf8");
    const scope = { AudioWorkletProcessor: Processor, Float32Array, currentTime: 0, sampleRate: 48000,
      registerProcessor: (_name: string, processor: typeof Tap) => { Tap = processor; } };
    runInNewContext(source, scope);
    const tap = new Tap();
    const left = new Float32Array(128).fill(.5), right = new Float32Array(128).fill(-.5);
    const quantum = () => {
      const output = new Float32Array(128).fill(1);
      expect(tap.process([[left, right]], [[output]])).toBe(true);
      expect(output.every(x => x === 0)).toBe(true);
      scope.currentTime += 128 / 48000;
    };
    for (let i = 0; i < 8; i++) quantum();
    expect(packets).toHaveLength(1);
    expect(packets[0].data[0]).toBe(.5);
    expect(packets[0].right[0]).toBe(-.5);
    expect(packets[0].channels).toBe(2);
    for (let i = 0; i < 12; i++) quantum();
    expect(packets).toHaveLength(1);
    tap.port.onmessage(); quantum();
    expect(packets).toHaveLength(2);
    expect(packets[1].dropped).toBe(0);
    tap.port.onmessage();
    for (let i = 0; i < 7; i++) quantum();
    expect(packets).toHaveLength(3);
    expect(packets[2].dropped).toBe(512);
  });
});
