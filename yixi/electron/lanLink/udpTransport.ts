import dgram from "node:dgram";
import { nowMonotonicUs } from "./clockSync";
import {
  LAN_LINK_BINARY,
  LAN_LINK_PROTOCOL_VERSION,
  decodeAudioFrame,
} from "./protocol";

const PROBE = "PMLU1:";
const PROBE_ACK = "PMLU1:OK";
const CLOCK_MAGIC = 0x5043; // "PC"
const CLOCK_TYPE_PING = 1;
const CLOCK_TYPE_PONG = 2;
export const UDP_CLOCK_PING_BYTES = 20;
export const UDP_CLOCK_PONG_BYTES = 36;
export const UDP_MAX_AUDIO_PACKET_BYTES = 1472;

export interface UdpAudioOffer {
  port: number;
  key: string;
}

export interface UdpClockPing {
  pingId: number;
  cSendUs: number;
}

export interface UdpClockPong {
  pingId: number;
  cSendUs: number;
  hRecvUs: number;
  hSendUs: number;
}

export function encodeUdpClockPing(pingId: number, cSendUs: number): Buffer {
  const buf = Buffer.allocUnsafe(UDP_CLOCK_PING_BYTES);
  buf.writeUInt16BE(CLOCK_MAGIC, 0);
  buf[2] = LAN_LINK_PROTOCOL_VERSION;
  buf[3] = CLOCK_TYPE_PING;
  buf.writeBigInt64BE(BigInt(Math.trunc(pingId)), 4);
  buf.writeBigInt64BE(BigInt(Math.trunc(cSendUs)), 12);
  return buf;
}

export function decodeUdpClockPing(buf: Uint8Array): UdpClockPing | null {
  if (buf.byteLength !== UDP_CLOCK_PING_BYTES) return null;
  const view = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  if (view.getUint16(0, false) !== CLOCK_MAGIC) return null;
  if (view.getUint8(2) !== LAN_LINK_PROTOCOL_VERSION || view.getUint8(3) !== CLOCK_TYPE_PING) return null;
  const pingId = Number(view.getBigInt64(4, false));
  const cSendUs = Number(view.getBigInt64(12, false));
  if (!Number.isSafeInteger(pingId) || !Number.isSafeInteger(cSendUs)) return null;
  return { pingId, cSendUs };
}

export function encodeUdpClockPong(
  pingId: number,
  cSendUs: number,
  hRecvUs: number,
  hSendUs: number,
): Buffer {
  const buf = Buffer.allocUnsafe(UDP_CLOCK_PONG_BYTES);
  buf.writeUInt16BE(CLOCK_MAGIC, 0);
  buf[2] = LAN_LINK_PROTOCOL_VERSION;
  buf[3] = CLOCK_TYPE_PONG;
  buf.writeBigInt64BE(BigInt(Math.trunc(pingId)), 4);
  buf.writeBigInt64BE(BigInt(Math.trunc(cSendUs)), 12);
  buf.writeBigInt64BE(BigInt(Math.trunc(hRecvUs)), 20);
  buf.writeBigInt64BE(BigInt(Math.trunc(hSendUs)), 28);
  return buf;
}

export function decodeUdpClockPong(buf: Uint8Array): UdpClockPong | null {
  if (buf.byteLength !== UDP_CLOCK_PONG_BYTES) return null;
  const view = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  if (view.getUint16(0, false) !== CLOCK_MAGIC) return null;
  if (view.getUint8(2) !== LAN_LINK_PROTOCOL_VERSION || view.getUint8(3) !== CLOCK_TYPE_PONG) return null;
  const pingId = Number(view.getBigInt64(4, false));
  const cSendUs = Number(view.getBigInt64(12, false));
  const hRecvUs = Number(view.getBigInt64(20, false));
  const hSendUs = Number(view.getBigInt64(28, false));
  if (![pingId, cSendUs, hRecvUs, hSendUs].every(Number.isSafeInteger)) return null;
  return { pingId, cSendUs, hRecvUs, hSendUs };
}

function closeSocket(socket: dgram.Socket): void {
  try { socket.close(); } catch { /* 绑定失败或已经关闭 */ }
}

/** 轻量 1 槽位乱序重排（6ms 短等待）：按序帧 0ms 直通，偶发两包乱序自动归位。 */
export class UdpFrameOrder {
  private epoch = -1;
  private delivered = -1;
  private pending: { seq: number; bytes: Uint8Array } | null = null;
  private wait: ReturnType<typeof setTimeout> | null = null;
  private readonly deliver: (bytes: Uint8Array) => void;

  constructor(deliver: (bytes: Uint8Array) => void) {
    this.deliver = deliver;
  }

  reset(epoch: number, lastSeq = -1): void {
    this.epoch = epoch;
    this.delivered = lastSeq;
    this.pending = null;
    this.clearWait();
  }

  push(bytes: Uint8Array): void {
    const frame = decodeAudioFrame(bytes);
    if (!frame) return;
    const { epoch, seq } = frame.header;
    if (epoch < this.epoch || (epoch === this.epoch && seq <= this.delivered)) return;
    if (epoch > this.epoch) this.reset(epoch);

    if (this.pending) {
      if (this.pending.seq === seq) return;
      if (seq < this.pending.seq) {
        if (seq === this.delivered + 1) {
          this.emitFrame(seq, bytes);
          this.flush();
        }
        return;
      }
      this.flush();
    }

    if (this.delivered >= 0 && seq === this.delivered + 2) {
      this.pending = { seq, bytes: new Uint8Array(bytes) };
      this.wait ??= setTimeout(() => this.flush(), 6);
      return;
    }

    this.emitFrame(seq, bytes);
  }

  flush(): void {
    this.clearWait();
    const item = this.pending;
    if (!item) return;
    this.pending = null;
    this.emitFrame(item.seq, item.bytes);
  }

  private emitFrame(seq: number, bytes: Uint8Array): void {
    this.clearWait();
    this.delivered = seq;
    this.deliver(bytes);
  }

  private clearWait(): void {
    if (this.wait) clearTimeout(this.wait);
    this.wait = null;
  }
}

/** 一个房间共用一个 UDP 端口，同时承载单包音频与二进制时钟 PING/PONG。 */
export class UdpAudioSender {
  private socket: dgram.Socket | null = null;
  port = 0;

  async start(
    address: string,
    probe: (key: string, remote: dgram.RemoteInfo) => boolean,
    isAllowedClockPeer: (ip: string) => boolean,
    failed: () => void,
  ): Promise<void> {
    const socket = dgram.createSocket("udp4");
    this.socket = socket;
    socket.on("message", (data, remote) => {
      const hRecvUs = nowMonotonicUs();
      if (this.socket !== socket) return;
      if (data.length === UDP_CLOCK_PING_BYTES && data[0] === 0x50 && data[1] === 0x43) {
        if (!isAllowedClockPeer(remote.address)) return;
        const ping = decodeUdpClockPing(data);
        if (!ping) return;
        const pong = encodeUdpClockPong(ping.pingId, ping.cSendUs, hRecvUs, nowMonotonicUs());
        try { socket.send(pong, remote.port, remote.address); } catch { /* ignore */ }
        return;
      }
      if (data.length === PROBE.length + 32) {
        const message = data.toString("utf8");
        if (message.startsWith(PROBE) && probe(message.slice(PROBE.length), remote)) {
          try { socket.send(Buffer.from(PROBE_ACK, "utf8"), remote.port, remote.address); } catch { /* ignore */ }
        }
      }
    });
    await new Promise<void>((resolve) => {
      socket.on("error", () => {
        if (this.socket !== socket) return;
        this.close();
        failed();
        resolve();
      });
      socket.bind(0, address, () => {
        if (this.socket === socket) {
          this.port = socket.address().port;
          try { socket.setSendBufferSize(256 * 1024); } catch { /* ignore */ }
        }
        resolve();
      });
    });
  }

  send(frameBytes: Uint8Array, ip: string, port: number, failed: () => void): boolean {
    const socket = this.socket;
    if (!socket || !this.port) return false;
    try {
      if (socket.getSendQueueSize() > 256 * 1024) return false;
      socket.send(frameBytes, port, ip, (error) => {
        if (error && socket === this.socket) failed();
      });
      return true;
    } catch {
      return false;
    }
  }

  close(): void {
    if (this.socket) closeSocket(this.socket);
    this.socket = null;
    this.port = 0;
  }
}

/** 接收 5ms 单包 UDP 音频与二进制 PONG 校时包；2 秒内连续丢 >= 40 帧或失联则降级 WS。 */
export class UdpAudioReceiver {
  private socket: dgram.Socket | null = null;
  private timer: ReturnType<typeof setInterval> | null = null;
  private order: UdpFrameOrder;
  private hostIp = "";
  private hostPort = 0;
  private noDataSince = 0;
  private windowStart = 0;
  private lost = 0;
  private lastSeq = -1;
  private epoch = -1;
  private confirmed = false;
  private readonly onConfirmed: () => void;
  private readonly onClockPong: (pong: UdpClockPong, cRecvUs: number) => void;
  private readonly fallback: () => void;

  constructor(
    onFrame: (bytes: Uint8Array) => void,
    onConfirmed: () => void,
    onClockPong: (pong: UdpClockPong, cRecvUs: number) => void,
    fallback: () => void,
  ) {
    this.onConfirmed = onConfirmed;
    this.onClockPong = onClockPong;
    this.fallback = fallback;
    this.order = new UdpFrameOrder((bytes) => {
      this.noDataSince = 0;
      const header = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
      const epoch = header.getUint32(8);
      const seq = header.getUint32(12);
      const now = nowMonotonicUs();
      if (this.epoch !== epoch || now - this.windowStart >= 2_000_000) {
        this.windowStart = now;
        this.lost = 0;
      }
      if (epoch === this.epoch && this.lastSeq >= 0) this.lost += Math.max(0, seq - this.lastSeq - 1);
      this.epoch = epoch;
      this.lastSeq = seq;
      onFrame(bytes);
      if (this.lost >= 40) this.fail();
    });
  }

  get isConfirmed(): boolean {
    return this.confirmed;
  }

  start(hostIp: string, offer: UdpAudioOffer): void {
    if (!Number.isInteger(offer.port) || offer.port < 1 || offer.port > 65535 ||
        !/^[0-9a-f]{32}$/.test(offer.key)) return;
    this.hostIp = hostIp;
    this.hostPort = offer.port;
    const socket = dgram.createSocket("udp4");
    this.socket = socket;
    socket.on("error", () => this.fail());
    socket.on("message", (data, from) => {
      const cRecvUs = nowMonotonicUs();
      if (this.socket !== socket || from.address !== hostIp || from.port !== offer.port) return;
      if (data.length === PROBE_ACK.length && data.toString("utf8") === PROBE_ACK) {
        this.confirm();
        return;
      }
      if (data.length === UDP_CLOCK_PONG_BYTES && data[0] === 0x50 && data[1] === 0x43) {
        const pong = decodeUdpClockPong(data);
        if (pong) this.onClockPong(pong, cRecvUs);
        return;
      }
      if (data.length >= LAN_LINK_BINARY.headerBytes && data.length <= UDP_MAX_AUDIO_PACKET_BYTES &&
          data[0] === 0x50 && data[1] === 0x4d) {
        this.order.push(data);
      }
    });
    socket.bind(0, () => {
      if (this.socket !== socket) return;
      try { socket.setRecvBufferSize(256 * 1024); } catch { /* ignore */ }
      const probe = Buffer.from(PROBE + offer.key);
      let attempts = 0;
      const send = () => {
        if (this.socket !== socket || this.confirmed) return;
        if (++attempts > 6) return this.fail();
        try { socket.send(probe, offer.port, hostIp); } catch { this.fail(); }
      };
      this.timer = setInterval(send, 250);
      send();
    });
  }

  sendClockPing(pingId: number, cSendUs: number): boolean {
    const socket = this.socket;
    if (!socket || !this.confirmed || !this.hostPort) return false;
    try {
      socket.send(encodeUdpClockPing(pingId, cSendUs), this.hostPort, this.hostIp);
      return true;
    } catch {
      return false;
    }
  }

  heartbeat(hasAudio: boolean): void {
    this.confirm();
    if (!hasAudio) return;
    const now = nowMonotonicUs();
    if (!this.noDataSince) this.noDataSince = now;
    if (now - this.noDataSince >= 1_500_000) this.fail();
  }

  reset(epoch: number): void {
    this.order.reset(epoch);
    this.lastSeq = -1;
    this.noDataSince = 0;
    this.lost = 0;
  }

  close(): void {
    if (this.socket) closeSocket(this.socket);
    this.socket = null;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.confirmed = false;
    this.reset(-1);
  }

  private confirm(): void {
    if (this.confirmed) return;
    this.confirmed = true;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.onConfirmed();
  }

  private fail(): void {
    if (!this.socket) return;
    this.close();
    this.fallback();
  }
}
