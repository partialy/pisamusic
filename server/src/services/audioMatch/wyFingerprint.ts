import fs from "node:fs";
import { createRequire } from "node:module";
import path from "node:path";

type AfpModule = {
  GenerateFP: (samples: Float32Array) => Promise<string>;
};

let cachedAfpModule: AfpModule | null = null;
let fpQueue: Promise<unknown> = Promise.resolve();

function resolveVendorAfpPath(): string {
  const candidates = [
    path.resolve(__dirname, "vendor", "afp.js"),
    path.resolve(process.cwd(), "src", "services", "audioMatch", "vendor", "afp.js"),
    path.resolve(process.cwd(), "dist", "services", "audioMatch", "vendor", "afp.js"),
  ];
  const hit = candidates.find((candidate) => fs.existsSync(candidate));
  if (!hit) {
    throw new Error("网易云音频指纹模块缺失");
  }
  return hit;
}

function loadAfpModule(): AfpModule {
  if (cachedAfpModule) return cachedAfpModule;
  const afpPath = resolveVendorAfpPath();
  const req = createRequire(afpPath);
  const loaded = req(afpPath) as Partial<AfpModule>;
  if (typeof loaded.GenerateFP !== "function") {
    throw new Error("网易云音频指纹模块初始化失败");
  }
  cachedAfpModule = { GenerateFP: loaded.GenerateFP };
  return cachedAfpModule;
}

export function pcm16LeToFloat32(pcmBuffer: Buffer): Float32Array {
  const sampleCount = Math.floor(pcmBuffer.length / 2);
  const samples = new Float32Array(sampleCount);
  for (let i = 0; i < sampleCount; i++) {
    const int16 = pcmBuffer.readInt16LE(i * 2);
    samples[i] = int16 < 0 ? int16 / 32768 : int16 / 32767;
  }
  return samples;
}

/**
 * 将 8 kHz 单声道 s16le 裸 PCM 转换为网易云 Base64 音频指纹。
 * 通过串行队列隔离 WASM 全局状态，避免并发请求互相踩踏。
 */
export function generateWyFingerprint(pcmBuffer: Buffer): Promise<string> {
  const task = fpQueue.then(async () => {
    const afp = loadAfpModule();
    const samples = pcm16LeToFloat32(pcmBuffer);
    const fingerprint = await afp.GenerateFP(samples);
    if (typeof fingerprint !== "string" || fingerprint.trim().length === 0) {
      throw new Error("音频指纹生成为空");
    }
    return fingerprint.trim();
  });
  fpQueue = task.catch(() => {});
  return task;
}
