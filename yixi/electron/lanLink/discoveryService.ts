import dgram from "node:dgram";
import { EventEmitter } from "node:events";
import { nowMonotonicUs } from "./clockSync";
import { listLanInterfaces } from "./networkInterface";
import {
  LAN_LINK_PROTOCOL_VERSION,
  LAN_LINK_UDP_MAGIC,
  LAN_LINK_UDP_PORT,
  type LanLinkNowPlayingBrief,
  type LanLinkPlatform,
  type UdpClientProbe,
  type UdpHostAnnounce,
  type UdpHostBye,
} from "./protocol";

export interface DiscoveredLanHost {
  hostId: string;
  deviceName: string;
  platform: LanLinkPlatform;
  appVersion: string;
  ip: string;
  wsPort: number;
  pinRequired: boolean;
  clientCount: number;
  maxClients: number;
  nowPlaying: LanLinkNowPlayingBrief | null;
  lastSeenAtMs: number;
}

export interface HostAnnounceProvider {
  hostId: string;
  deviceName: string;
  platform: LanLinkPlatform;
  appVersion: string;
  wsPort: number;
  pinRequired: boolean;
  clientCount: number;
  maxClients: number;
  nowPlaying: LanLinkNowPlayingBrief | null;
}

export interface LanDiscoveryOptions {
  udpPort?: number;
  /** 本地绑定端口，默认与 udpPort 相同；传入 0 表示由系统分配临时端口 */
  bindPort?: number;
  hostOfflineTtlMs?: number;
  announceIntervalMs?: number;
  announceJitterMs?: number;
  probeSteadyIntervalMs?: number;
  /** 仅用于单元测试，限定单播/环回目标避免污染局域网 */
  overrideTargets?: string[];
  bindAddress?: string;
}

/**
 * 局域网 UDP 发现服务（端口 41234）：
 * - HOST 模式：每 1500ms（±150ms）广播 host_announce；收到 client_probe 立即单播回复；关闭连发 2 次 host_bye。
 * - CLIENT 扫描模式：进页快发 0/300/1000ms client_probe，稳态每 3000ms 广播一次，超过 5000ms 自动移除离线主设备。
 */
export class LanDiscoveryService extends EventEmitter {
  private readonly udpPort: number;
  private readonly bindPort: number;
  private readonly hostOfflineTtlMs: number;
  private readonly announceIntervalMs: number;
  private readonly announceJitterMs: number;
  private readonly probeSteadyIntervalMs: number;
  private readonly overrideTargets?: string[];
  private readonly bindAddress?: string;

  private socket: dgram.Socket | null = null;
  private hostProvider: (() => HostAnnounceProvider | null) | null = null;
  private announceTimer: ReturnType<typeof setTimeout> | null = null;
  private recentProbers = new Map<string, { address: string; port: number; seenAtMs: number }>();

  private scanning = false;
  private scanClientId = "";
  private scanPlatform: LanLinkPlatform = "windows";
  private probeTimers: Array<ReturnType<typeof setTimeout>> = [];
  private probeSteadyTimer: ReturnType<typeof setInterval> | null = null;
  private pruneTimer: ReturnType<typeof setInterval> | null = null;
  private hosts = new Map<string, DiscoveredLanHost>();

  constructor(options?: LanDiscoveryOptions) {
    super();
    this.udpPort = options?.udpPort ?? LAN_LINK_UDP_PORT;
    this.bindPort = options?.bindPort ?? this.udpPort;
    this.hostOfflineTtlMs = options?.hostOfflineTtlMs ?? 5000;
    this.announceIntervalMs = options?.announceIntervalMs ?? 1500;
    this.announceJitterMs = options?.announceJitterMs ?? 150;
    this.probeSteadyIntervalMs = options?.probeSteadyIntervalMs ?? 3000;
    this.overrideTargets = options?.overrideTargets;
    this.bindAddress = options?.bindAddress;
  }

  get discoveredHosts(): DiscoveredLanHost[] {
    return [...this.hosts.values()].sort((a, b) => b.lastSeenAtMs - a.lastSeenAtMs);
  }

  private async ensureSocket(allowEphemeralFallback = false): Promise<dgram.Socket> {
    if (this.socket) return this.socket;
    const tryBind = (port: number) =>
      new Promise<dgram.Socket>((resolve, reject) => {
        const sock = dgram.createSocket({ type: "udp4", reuseAddr: true });
        const onErr = (err: NodeJS.ErrnoException) => {
          sock.close();
          reject(err);
        };
        sock.once("error", onErr);
        sock.bind(port, this.bindAddress ?? "0.0.0.0", () => {
          sock.off("error", onErr);
          try {
            sock.setBroadcast(true);
          } catch {
            // ignore on restricted platforms
          }
          resolve(sock);
        });
      });

    let sock: dgram.Socket;
    try {
      sock = await tryBind(this.bindPort);
    } catch (err) {
      const code = (err as NodeJS.ErrnoException)?.code;
      if (allowEphemeralFallback && this.bindPort !== 0 && code === "EADDRINUSE") {
        sock = await tryBind(0);
      } else {
        throw err;
      }
    }

    sock.on("message", (msg, rinfo) => this.handleMessage(msg, rinfo));
    sock.on("error", (err) => {
      if (this.socket === sock && this.listenerCount("error")) this.emit("error", err);
    });
    this.socket = sock;
    return sock;
  }

  private getBroadcastTargets(): string[] {
    if (this.overrideTargets && this.overrideTargets.length > 0) {
      return this.overrideTargets;
    }
    const set = new Set<string>(["255.255.255.255"]);
    for (const iface of listLanInterfaces()) {
      set.add(iface.broadcastAddress);
    }
    return [...set];
  }

  private sendPacket(packet: object, targetIp?: string, targetPort?: number): void {
    if (!this.socket) return;
    let buf = Buffer.from(JSON.stringify(packet), "utf8");
    if (buf.byteLength > 1024 && "nowPlaying" in packet) {
      buf = Buffer.from(JSON.stringify({ ...packet, nowPlaying: null }), "utf8");
    }
    if (buf.byteLength > 1024) return;
    const port = targetPort ?? this.udpPort;
    if (targetIp) {
      this.socket.send(buf, port, targetIp);
      return;
    }
    for (const target of this.getBroadcastTargets()) {
      this.socket.send(buf, port, target);
    }
  }

  async startHostAnnounce(provider: () => HostAnnounceProvider | null): Promise<void> {
    await this.ensureSocket();
    this.hostProvider = provider;
    this.clearAnnounceTimer();
    this.broadcastAnnounceNow();
    this.scheduleNextAnnounce();
  }

  async stopHostAnnounce(hostId?: string): Promise<void> {
    this.clearAnnounceTimer();
    const id = hostId ?? this.hostProvider?.()?.hostId;
    this.hostProvider = null;
    if (id && this.socket) {
      const bye: UdpHostBye = {
        magic: LAN_LINK_UDP_MAGIC,
        v: LAN_LINK_PROTOCOL_VERSION,
        type: "host_bye",
        hostId: id,
      };
      const sendByeAll = () => {
        this.sendPacket(bye);
        const now = Date.now();
        for (const [k, p] of this.recentProbers.entries()) {
          if (now - p.seenAtMs > 15_000) {
            this.recentProbers.delete(k);
          } else {
            this.sendPacket(bye, p.address, p.port);
          }
        }
      };
      sendByeAll();
      await new Promise<void>((r) => setTimeout(r, 100));
      if (this.socket) sendByeAll();
      this.recentProbers.clear();
    }
    await this.closeIfIdle();
  }

  private broadcastAnnounceNow(replyTo?: { address: string; port: number }): void {
    const info = this.hostProvider?.();
    if (!info) return;
    const packet: UdpHostAnnounce = {
      magic: LAN_LINK_UDP_MAGIC,
      v: LAN_LINK_PROTOCOL_VERSION,
      type: "host_announce",
      hostId: info.hostId,
      deviceName: info.deviceName,
      platform: info.platform,
      appVersion: info.appVersion,
      wsPort: info.wsPort,
      pinRequired: info.pinRequired,
      clientCount: info.clientCount,
      maxClients: info.maxClients,
      nowPlaying: info.nowPlaying,
      sentAtUs: nowMonotonicUs(),
    };
    this.sendPacket(packet, replyTo?.address, replyTo?.port);
  }

  private scheduleNextAnnounce(): void {
    if (!this.hostProvider) return;
    const jitter = Math.round((Math.random() * 2 - 1) * this.announceJitterMs);
    const delay = Math.max(200, this.announceIntervalMs + jitter);
    this.announceTimer = setTimeout(() => {
      this.broadcastAnnounceNow();
      this.scheduleNextAnnounce();
    }, delay);
  }

  private clearAnnounceTimer(): void {
    if (this.announceTimer) {
      clearTimeout(this.announceTimer);
      this.announceTimer = null;
    }
  }

  async startScanning(clientId: string, platform: LanLinkPlatform = "windows"): Promise<void> {
    await this.ensureSocket(true);
    this.stopScanTimers();
    this.scanning = true;
    this.scanClientId = clientId;
    this.scanPlatform = platform;
    this.hosts.clear();

    const sendProbe = () => {
      const probe: UdpClientProbe = {
        magic: LAN_LINK_UDP_MAGIC,
        v: LAN_LINK_PROTOCOL_VERSION,
        type: "client_probe",
        clientId: this.scanClientId,
        platform: this.scanPlatform,
        minVersion: LAN_LINK_PROTOCOL_VERSION,
        maxVersion: LAN_LINK_PROTOCOL_VERSION,
      };
      this.sendPacket(probe);
    };

    for (const delay of [0, 300, 1000]) {
      this.probeTimers.push(setTimeout(() => { if (this.scanning) sendProbe(); }, delay));
    }
    this.probeSteadyTimer = setInterval(() => {
      if (this.scanning) sendProbe();
    }, this.probeSteadyIntervalMs);

    this.pruneTimer = setInterval(() => this.pruneExpiredHosts(), 1000);
  }

  async stopScanning(): Promise<void> {
    this.scanning = false;
    this.stopScanTimers();
    await this.closeIfIdle();
  }

  private stopScanTimers(): void {
    for (const t of this.probeTimers) clearTimeout(t);
    this.probeTimers = [];
    if (this.probeSteadyTimer) {
      clearInterval(this.probeSteadyTimer);
      this.probeSteadyTimer = null;
    }
    if (this.pruneTimer) {
      clearInterval(this.pruneTimer);
      this.pruneTimer = null;
    }
  }

  private pruneExpiredHosts(): void {
    const now = Date.now();
    let changed = false;
    for (const [id, host] of this.hosts.entries()) {
      if (now - host.lastSeenAtMs > this.hostOfflineTtlMs) {
        this.hosts.delete(id);
        changed = true;
      }
    }
    if (changed) {
      this.emit("hostsChanged", this.discoveredHosts);
    }
  }

  private handleMessage(msg: Buffer, rinfo: dgram.RemoteInfo): void {
    if (msg.byteLength > 1024) return;
    let data: Record<string, unknown>;
    try {
      data = JSON.parse(msg.toString("utf8"));
    } catch {
      return;
    }
    if (!data || data.magic !== LAN_LINK_UDP_MAGIC || data.v !== LAN_LINK_PROTOCOL_VERSION) return;

    if (data.type === "client_probe" && this.hostProvider) {
      if (this.recentProbers.size >= 128) this.recentProbers.delete(this.recentProbers.keys().next().value!);
      this.recentProbers.set(`${rinfo.address}:${rinfo.port}`, {
        address: rinfo.address,
        port: rinfo.port,
        seenAtMs: Date.now(),
      });
      this.broadcastAnnounceNow({ address: rinfo.address, port: rinfo.port });
      return;
    }

    if (!this.scanning) return;

    if (data.type === "host_bye" && typeof data.hostId === "string") {
      if (this.hosts.delete(data.hostId)) {
        this.emit("hostsChanged", this.discoveredHosts);
      }
      return;
    }

    if (data.type === "host_announce" && typeof data.hostId === "string") {
      if (typeof data.wsPort !== "number" || !Number.isInteger(data.wsPort) || data.wsPort <= 0 || data.wsPort > 65535) return;
      const selfHostId = this.hostProvider?.()?.hostId;
      if (selfHostId && data.hostId === selfHostId) return;
      const entry: DiscoveredLanHost = {
        hostId: data.hostId,
        deviceName: String(data.deviceName ?? "Pisa Music"),
        platform: (data.platform as LanLinkPlatform) ?? "android",
        appVersion: String(data.appVersion ?? ""),
        ip: rinfo.address,
        wsPort: Number(data.wsPort ?? 41235),
        pinRequired: Boolean(data.pinRequired),
        clientCount: Number(data.clientCount ?? 0),
        maxClients: Number(data.maxClients ?? 8),
        nowPlaying: (data.nowPlaying as LanLinkNowPlayingBrief | null) ?? null,
        lastSeenAtMs: Date.now(),
      };
      this.hosts.set(entry.hostId, entry);
      this.emit("hostsChanged", this.discoveredHosts);
    }
  }

  private async closeIfIdle(): Promise<void> {
    if (this.hostProvider || this.scanning) return;
    const sock = this.socket;
    this.socket = null;
    if (!sock) return;
    await new Promise<void>((resolve) => sock.close(() => resolve()));
  }

  async dispose(): Promise<void> {
    this.scanning = false;
    this.stopScanTimers();
    await this.stopHostAnnounce();
    await this.closeIfIdle();
  }
}
