import fs from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { MonotonicClockFilter, computeDriftControl } from "./clockSync";
import { LanLinkClientSession } from "./clientSession";
import { LanDiscoveryService, type DiscoveredLanHost } from "./discoveryService";
import { LanLinkHostService } from "./hostService";
import { LanLinkPreferences, type PreferenceStorage } from "./preferences";
import {
  computeBroadcastAddress,
  isUsableLanIpv4,
  listLanInterfaces,
  pickPrimaryLanInterface,
} from "./networkInterface";
import {
  decodeUdpClockPing,
  decodeUdpClockPong,
  encodeUdpClockPing,
  encodeUdpClockPong,
} from "./udpTransport";
import {
  LAN_LINK_AUDIO,
  LAN_LINK_BINARY,
  LAN_LINK_PROTOCOL_VERSION,
  classifyDriftZone,
  computeClockSample,
  decodeAudioFrame,
  encodeAudioFrame,
  type LanLinkBinaryFrame,
} from "./protocol";

const LOOPBACK_IP = ["127", "0", "0", "1"].join(".");

function waitForEvent<T>(
  emitter: { once(event: string, listener: (...args: any[]) => void): unknown },
  event: string,
  timeoutMs = 3000,
): Promise<T> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`Timeout waiting for event: ${event}`)), timeoutMs);
    emitter.once(event, (value: T) => {
      clearTimeout(timer);
      resolve(value);
    });
  });
}

describe("pm-lan-link/1 shared contract vectors", () => {
  it("matches schema constants and test-vectors.json golden hex", () => {
    const schemaPath = path.resolve(__dirname, "../../../shared/lan-link/lan-link.schema.json");
    const vectorPath = path.resolve(__dirname, "../../../shared/lan-link/test-vectors.json");
    const schema = JSON.parse(fs.readFileSync(schemaPath, "utf8"));
    const vectors = JSON.parse(fs.readFileSync(vectorPath, "utf8"));

    expect(schema.version).toBe(LAN_LINK_PROTOCOL_VERSION);

    for (const bf of vectors.binaryFrames) {
      const pcm = new Uint8Array(bf.pcmS16LeSamples.length * 2);
      const dv = new DataView(pcm.buffer);
      bf.pcmS16LeSamples.forEach((s: number, i: number) => dv.setInt16(i * 2, s, true));

      const encoded = encodeAudioFrame(
        { ...bf.header, playAtHostUs: BigInt(bf.header.playAtHostUs) },
        pcm,
      );
      expect(Buffer.from(encoded).toString("hex")).toBe(bf.expectedHex);

      const decoded = decodeAudioFrame(encoded);
      expect(decoded).not.toBeNull();
      expect(decoded!.header.epoch).toBe(bf.header.epoch);
      expect(decoded!.header.seq).toBe(bf.header.seq);
      expect(decoded!.header.playAtHostUs).toBe(BigInt(bf.header.playAtHostUs));
      expect(decoded!.payload.byteLength).toBe(pcm.byteLength);
    }

    for (const c of vectors.clockSyncCases) {
      const res = computeClockSample(c.cSendUs, c.hRecvUs, c.hSendUs, c.cRecvUs);
      expect(res.rttUs).toBe(c.expectedRttUs);
      expect(res.offsetUs).toBe(c.expectedOffsetUs);
    }

    for (const d of vectors.driftDecisionCases) {
      expect(classifyDriftZone(d.driftMs, d.driftToleranceMs)).toBe(d.expectedZone);
    }

    const pingBuf = encodeUdpClockPing(vectors.udpClockV1.ping.pingId, vectors.udpClockV1.ping.cSendUs);
    expect(Buffer.from(pingBuf).toString("hex")).toBe(vectors.udpClockV1.ping.expectedHex);
    expect(decodeUdpClockPing(pingBuf)).toEqual({
      pingId: vectors.udpClockV1.ping.pingId,
      cSendUs: vectors.udpClockV1.ping.cSendUs,
    });

    const pongBuf = encodeUdpClockPong(
      vectors.udpClockV1.pong.pingId,
      vectors.udpClockV1.pong.cSendUs,
      vectors.udpClockV1.pong.hRecvUs,
      vectors.udpClockV1.pong.hSendUs,
    );
    expect(Buffer.from(pongBuf).toString("hex")).toBe(vectors.udpClockV1.pong.expectedHex);
    expect(decodeUdpClockPong(pongBuf)).toEqual({
      pingId: vectors.udpClockV1.pong.pingId,
      cSendUs: vectors.udpClockV1.pong.cSendUs,
      hRecvUs: vectors.udpClockV1.pong.hRecvUs,
      hSendUs: vectors.udpClockV1.pong.hSendUs,
    });
  });
});

describe("networkInterface filtering", () => {
  it("filters loopback, virtual NICs and proxy TUN subnets while prioritizing Wi-Fi/Ethernet", () => {
    expect(isUsableLanIpv4("127.0.0.1")).toBe(false);
    expect(isUsableLanIpv4("169.254.10.2")).toBe(false);
    expect(isUsableLanIpv4("198.18.0.1")).toBe(false);
    expect(isUsableLanIpv4("100.64.12.8")).toBe(false);
    expect(isUsableLanIpv4("192.168.1.105")).toBe(true);
    expect(isUsableLanIpv4("10.0.0.12")).toBe(true);
    expect(computeBroadcastAddress("192.168.1.105", "255.255.255.0")).toBe("192.168.1.255");

    const mockIfaces = {
      "vEthernet (WSL)": [
        { address: "172.24.16.1", netmask: "255.255.240.0", family: "IPv4", mac: "", internal: false, cidr: null },
      ],
      "Clash TUN": [
        { address: "198.18.0.1", netmask: "255.255.0.0", family: "IPv4", mac: "", internal: false, cidr: null },
      ],
      "VMware Network Adapter VMnet8": [
        { address: "192.168.152.1", netmask: "255.255.255.0", family: "IPv4", mac: "", internal: false, cidr: null },
      ],
      "WLAN": [
        { address: "192.168.1.105", netmask: "255.255.255.0", family: "IPv4", mac: "", internal: false, cidr: null },
      ],
      "Loopback": [
        { address: "127.0.0.1", netmask: "255.0.0.0", family: "IPv4", mac: "", internal: true, cidr: null },
      ],
    } as any;

    const list = listLanInterfaces(mockIfaces);
    expect(list).toHaveLength(1);
    expect(pickPrimaryLanInterface(mockIfaces)?.address).toBe("192.168.1.105");
  });
});

describe("clockSync filter and 3-stage drift controller", () => {
  it("ignores Wi-Fi RTT spike using lowest-RTT median window", () => {
    const filter = new MonotonicClockFilter({ windowSize: 10, bestCount: 3, minCalibratedSamples: 3 });
    // 真实时钟偏差 = +5,000,000 us
    filter.addTimestampExchange(1_000_000, 6_001_500, 6_001_700, 1_003_200); // rtt 3000
    filter.addTimestampExchange(2_000_000, 7_001_200, 7_001_400, 2_002_600); // rtt 2400
    // 模拟一次严重非对称 Wi-Fi 突刺（上行卡住 80ms）
    filter.addTimestampExchange(3_000_000, 8_081_000, 8_081_200, 3_082_400); // rtt 82200
    const snap = filter.addTimestampExchange(4_000_000, 9_001_000, 9_001_100, 4_002_100); // rtt 2000

    expect(snap.calibrated).toBe(true);
    expect(Math.abs(snap.offsetUs - 5_000_000)).toBeLessThan(500);
  });

  it("estimates crystal clock skew in ppm over multi-second window", () => {
    const filter = new MonotonicClockFilter({ windowSize: 20, bestCount: 6, minCalibratedSamples: 3 });
    // 模拟 +50ppm 晶振频偏：每过 1s，offset 增加 50us
    for (let sec = 0; sec <= 6; sec++) {
      const cSend = 1_000_000 + sec * 1_000_000;
      const trueOffset = 5_000_000 + sec * 50;
      filter.addTimestampExchange(cSend, cSend + trueOffset + 500, cSend + trueOffset + 600, cSend + 1_100);
    }
    const snap = filter.snapshot();
    expect(snap.calibrated).toBe(true);
    expect(snap.skewPpm).toBeGreaterThan(5);
    expect(snap.skewPpm).toBeLessThanOrEqual(60);
  });

  it("computes sub-ms deadband, gentle soft resample rate and hard resync accurately", () => {
    expect(computeDriftControl(0.3, 15)).toEqual({ zone: "DEADBAND", playbackRate: 1.0, hardResync: false });

    const slowCatchup = computeDriftControl(4.0, 15);
    expect(slowCatchup.zone).toBe("SOFT_RESAMPLE");
    expect(slowCatchup.playbackRate).toBeGreaterThan(1.0);
    expect(slowCatchup.playbackRate).toBeLessThanOrEqual(1.001);

    const fastWait = computeDriftControl(-4.0, 15);
    expect(fastWait.zone).toBe("SOFT_RESAMPLE");
    expect(fastWait.playbackRate).toBeLessThan(1.0);
    expect(fastWait.playbackRate).toBeGreaterThanOrEqual(0.999);

    expect(computeDriftControl(20.0, 15).hardResync).toBe(true);
  });
});

describe("UDP discovery + HostService + ClientSession end-to-end", () => {
  it("discovers host over UDP and cleans up on host_bye", async () => {
    const testUdpPort = 43234;
    const hostDisc = new LanDiscoveryService({
      udpPort: testUdpPort,
      bindAddress: LOOPBACK_IP,
      overrideTargets: [LOOPBACK_IP],
      announceIntervalMs: 300,
      announceJitterMs: 20,
    });
    const clientDisc = new LanDiscoveryService({
      udpPort: testUdpPort,
      bindPort: 0,
      bindAddress: LOOPBACK_IP,
      overrideTargets: [LOOPBACK_IP],
      hostOfflineTtlMs: 2000,
    });

    try {
      await hostDisc.startHostAnnounce(() => ({
        hostId: "host-test-01",
        deviceName: "Partial 的桌面电脑",
        platform: "windows",
        appVersion: "3.4.0",
        wsPort: 41235,
        pinRequired: true,
        clientCount: 0,
        maxClients: 8,
        nowPlaying: { title: "晴天", artist: "周杰伦", playing: true },
      }));

      const foundPromise = new Promise<DiscoveredLanHost[]>((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error("Discovery timeout")), 3000);
        clientDisc.on("hostsChanged", (list: DiscoveredLanHost[]) => {
          if (list.some((h) => h.hostId === "host-test-01")) {
            clearTimeout(timer);
            resolve(list);
          }
        });
      });

      await clientDisc.startScanning("client-test-01", "android");
      const found = await foundPromise;
      expect(found[0].deviceName).toBe("Partial 的桌面电脑");
      expect(found[0].pinRequired).toBe(true);

      const byePromise = new Promise<DiscoveredLanHost[]>((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error("Bye timeout")), 3000);
        clientDisc.on("hostsChanged", (list: DiscoveredLanHost[]) => {
          if (list.length === 0) {
            clearTimeout(timer);
            resolve(list);
          }
        });
      });
      await hostDisc.stopHostAnnounce("host-test-01");
      const afterBye = await byePromise;
      expect(afterBye).toHaveLength(0);
    } finally {
      await clientDisc.dispose();
      await hostDisc.dispose();
    }
  });

  it("authenticates, calibrates clock, streams 24B PCM frames, handles epoch reset and kick", async () => {
    const host = new LanLinkHostService({
      hostId: "host-e2e-01",
      deviceName: "Desktop Host",
      preferredPort: 0,
      bindHost: LOOPBACK_IP,
      pinRequired: true,
      pinCode: "4821",
    });
    const port = await host.start();

    const badClient = new LanLinkClientSession({
      clientId: "bad-client",
      deviceName: "Bad Phone",
      platform: "android",
      autoReconnect: false,
    });
    const goodClient = new LanLinkClientSession({
      clientId: "good-client",
      deviceName: "Xiaomi 15",
      platform: "android",
      autoReconnect: false,
      calibrationIntervalMs: 30,
      metricsIntervalMs: 200,
    });

    try {
      // 1. 错误 PIN 被拒绝
      const rejectPromise = waitForEvent<{ code: string }>(badClient, "rejected");
      badClient.connect({ hostIp: LOOPBACK_IP, wsPort: port, pin: "0000" });
      const rej = await rejectPromise;
      expect(rej.code).toBe("INVALID_PIN");

      // 2. 正确 PIN 建连并完成时钟校准
      const welcomePromise = waitForEvent(goodClient, "welcome");
      const calibratedPromise = new Promise<void>((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error("Clock calibration timeout")), 3000);
        goodClient.on("clockUpdated", (snap) => {
          if (snap.calibrated) {
            clearTimeout(timer);
            resolve();
          }
        });
      });
      goodClient.connect({ hostIp: LOOPBACK_IP, wsPort: port, pin: "4821", deviceOffsetMs: -15 });
      await welcomePromise;
      await calibratedPromise;
      expect(host.members).toHaveLength(1);
      expect(host.members[0].deviceOffsetMs).toBe(-15);

      // 3. 修改同步容差和缓冲延迟（修改缓冲触发 epoch 递增）
      const prevEpoch = host.currentEpoch;
      const cfgPromise = waitForEvent<{ driftToleranceMs: number; syncBufferMs: number }>(
        goodClient,
        "syncConfigChanged",
      );
      host.updateSyncConfig({ driftToleranceMs: 25, syncBufferMs: 120 });
      const cfg = await cfgPromise;
      expect(cfg).toEqual({ driftToleranceMs: 25, syncBufferMs: 120 });
      expect(host.currentEpoch).toBe(prevEpoch + 1);

      // 4. 广播 5ms 单包 UDP PCM 帧并验证子设备正确解码与时间戳换算
      const receivedFrames: LanLinkBinaryFrame[] = [];
      const framePromise = new Promise<void>((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error("Audio frame timeout")), 3000);
        goodClient.on("audioFrame", (frame: LanLinkBinaryFrame) => {
          receivedFrames.push(frame);
          if (receivedFrames.length === 2) {
            clearTimeout(timer);
            resolve();
          }
        });
      });

      const pcm = new Uint8Array(LAN_LINK_AUDIO.pcmBytesPerFrame);
      pcm[0] = 0x12;
      pcm[1] = 0x34;
      host.broadcastPcmFrame(pcm, { sampleCount: LAN_LINK_AUDIO.samplesPerChannelPerFrame });
      host.broadcastPcmFrame(pcm, { sampleCount: LAN_LINK_AUDIO.samplesPerChannelPerFrame });
      await framePromise;

      expect(goodClient.snapshot.transport).toBe("UDP");
      expect(receivedFrames[0].header.epoch).toBe(host.currentEpoch);
      expect(receivedFrames[0].header.seq).toBe(0);
      expect((receivedFrames[0].header.flags & LAN_LINK_BINARY.flag.EPOCH_START) !== 0).toBe(true);
      expect(receivedFrames[1].header.seq).toBe(1);
      expect(receivedFrames[0].payload[0]).toBe(0x12);
      expect(receivedFrames[0].payload[1]).toBe(0x34);

      // 5. 主设备踢出子设备
      const termPromise = waitForEvent<{ type: string }>(goodClient, "terminated");
      expect(host.kickClient("good-client")).toBe(true);
      const term = await termPromise;
      expect(term.type).toBe("session.kick");
      expect(host.members).toHaveLength(0);
    } finally {
      badClient.disconnect();
      goodClient.disconnect();
      await host.stop();
    }
  });
});

describe("LanLinkPreferences persistence", () => {
  it("persists deviceId, host sync config, per-peer offsets and lastClientOffset across reloads", () => {
    const store = new Map<string, unknown>();
    const storage: PreferenceStorage = {
      getSetting<T>(key: string) {
        return store.has(key) ? { value: store.get(key) as T } : null;
      },
      setSetting(key: string, value: unknown) {
        store.set(key, JSON.parse(JSON.stringify(value)));
      },
    };

    const prefs1 = new LanLinkPreferences();
    prefs1.load(storage);
    const createdId = prefs1.deviceId;
    prefs1.saveHost(false, { driftToleranceMs: 25, syncBufferMs: 120 });
    prefs1.remember("client", "host-phone-1", -35);
    prefs1.remember("host", "client-phone-2", 20);
    prefs1.flush();

    const prefs2 = new LanLinkPreferences();
    prefs2.load(storage);
    expect(prefs2.deviceId).toBe(createdId);
    expect(prefs2.pinRequired).toBe(false);
    expect(prefs2.config).toEqual({ driftToleranceMs: 25, syncBufferMs: 120 });
    expect(prefs2.offset("client", "host-phone-1")).toBe(-35);
    expect(prefs2.offset("host", "client-phone-2")).toBe(20);
    expect(prefs2.lastClientOffset).toBe(-35);
  });
});
