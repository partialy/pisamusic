import crypto from "node:crypto";
import http from "node:http";
import type net from "node:net";
import { nowMonotonicUs } from "./clockSync";
import { LAN_LINK_BINARY } from "./protocol";

const WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

export const WS_OPCODE = {
  CONTINUATION: 0x0,
  TEXT: 0x1,
  BINARY: 0x2,
  CLOSE: 0x8,
  PING: 0x9,
  PONG: 0xa,
} as const;

export interface MinimalWsConnection {
  readonly id: string;
  readonly remoteAddress: string;
  readonly closed: boolean;
  sendText(text: string): boolean;
  sendBinary(data: Uint8Array): boolean;
  /** 带背压上限的音频帧入队：超过 maxQueueFrames 时丢弃最旧帧并标记 discontinuity */
  enqueueAudioFrame(frame: Uint8Array, maxQueueFrames: number, deadlineUs: number): number;
  clearAudioQueue(): void;
  close(code?: number, reason?: string): void;
  onText(handler: (text: string) => void): void;
  onBinary(handler: (data: Uint8Array) => void): void;
  onClose(handler: () => void): void;
}

export interface MinimalWsServerOptions {
  wsPath: string;
  httpHandler?: (req: http.IncomingMessage, res: http.ServerResponse) => void;
  onConnection: (conn: MinimalWsConnection, req: http.IncomingMessage) => void;
}

/** 将服务端发往客户端的帧编码为 RFC 6455（Server->Client 不加 mask） */
export function encodeWsFrame(opcode: number, payload: Buffer): Buffer {
  const len = payload.length;
  let headerLen = 2;
  if (len >= 126 && len <= 0xffff) headerLen = 4;
  else if (len > 0xffff) headerLen = 10;

  const out = Buffer.allocUnsafe(headerLen + len);
  out[0] = 0x80 | (opcode & 0x0f);
  if (len < 126) {
    out[1] = len;
  } else if (len <= 0xffff) {
    out[1] = 126;
    out.writeUInt16BE(len, 2);
  } else {
    out[1] = 127;
    out.writeBigUInt64BE(BigInt(len), 2);
  }
  if (len > 0) payload.copy(out, headerLen);
  return out;
}

export class WsAudioQueue {
  private queue: { frame: Uint8Array; deadlineUs: number }[] = [];
  private skipped = false;

  clear(): void {
    this.queue.length = 0;
    this.skipped = false;
  }

  push(frame: Uint8Array, limit: number, deadlineUs: number, nowUs: number): number {
    const dropped = this.prune(nowUs, Math.max(1, limit) - 1);
    this.queue.push({ frame, deadlineUs });
    return dropped;
  }

  take(nowUs: number): Uint8Array | undefined {
    this.prune(nowUs, Infinity);
    const entry = this.queue.shift();
    if (!entry || !this.skipped) return entry?.frame;
    // 仅修改本连接丢帧之后首个实际发出的帧，原帧与其他设备共享。
    this.skipped = false;
    const copy = new Uint8Array(entry.frame);
    copy[5] |= LAN_LINK_BINARY.flag.DISCONTINUITY;
    return copy;
  }

  private prune(nowUs: number, limit: number): number {
    const initial = this.queue.length;
    while (this.queue.length && (this.queue.length > limit || this.queue[0].deadlineUs <= nowUs)) {
      this.queue.shift();
      this.skipped = true;
    }
    return initial - this.queue.length;
  }
}

class SocketWsConnection implements MinimalWsConnection {
  readonly id: string;
  readonly remoteAddress: string;
  private socket: net.Socket;
  private _closed = false;
  private recvBuffer = Buffer.alloc(0);
  private fragOpcode: number | null = null;
  private fragChunks: Buffer[] = [];
  private textHandlers: Array<(text: string) => void> = [];
  private binaryHandlers: Array<(data: Uint8Array) => void> = [];
  private closeHandlers: Array<() => void> = [];

  // 单连接有界音频发送队列（隔离弱网背压，绝不阻塞主设备采集线程）
  private audioQueue = new WsAudioQueue();
  private draining = false;

  constructor(socket: net.Socket) {
    this.id = crypto.randomUUID();
    this.socket = socket;
    const rawAddr = socket.remoteAddress ?? "";
    this.remoteAddress = rawAddr.startsWith("::ffff:") ? rawAddr.slice(7) : rawAddr;
    socket.setNoDelay(true);

    socket.on("data", (chunk: Buffer) => this.handleData(chunk));
    socket.on("drain", () => {
      this.draining = false;
      this.flushAudioQueue();
    });
    socket.on("close", () => this.markClosed());
    socket.on("error", () => this.markClosed());
  }

  get closed(): boolean {
    return this._closed;
  }

  onText(handler: (text: string) => void): void {
    this.textHandlers.push(handler);
  }

  onBinary(handler: (data: Uint8Array) => void): void {
    this.binaryHandlers.push(handler);
  }

  onClose(handler: () => void): void {
    this.closeHandlers.push(handler);
  }

  sendText(text: string): boolean {
    if (this._closed || this.socket.destroyed) return false;
    try {
      if (this.socket.writableLength > 512 * 1024) {
        this.socket.destroy();
        this.markClosed();
        return false;
      }
      if (!this.socket.write(encodeWsFrame(WS_OPCODE.TEXT, Buffer.from(text, "utf8")))) this.draining = true;
      return true;
    } catch {
      this.markClosed();
      return false;
    }
  }

  sendBinary(data: Uint8Array): boolean {
    if (this._closed || this.socket.destroyed) return false;
    try {
      const buf = Buffer.from(data.buffer, data.byteOffset, data.byteLength);
      return this.socket.write(encodeWsFrame(WS_OPCODE.BINARY, buf));
    } catch {
      this.markClosed();
      return false;
    }
  }

  enqueueAudioFrame(
    frame: Uint8Array,
    maxQueueFrames: number,
    deadlineUs: number,
  ): number {
    if (this._closed || this.socket.destroyed) return 0;
    const dropped = this.audioQueue.push(frame, maxQueueFrames, deadlineUs, nowMonotonicUs());
    this.flushAudioQueue();
    return dropped;
  }

  clearAudioQueue(): void {
    this.audioQueue.clear();
  }

  private flushAudioQueue(): void {
    if (this._closed || this.draining || this.socket.destroyed) return;
    while (!this._closed) {
      const next = this.audioQueue.take(nowMonotonicUs());
      if (!next) break;
      const ok = this.sendBinary(next);
      if (!ok) {
        this.draining = true;
        break;
      }
    }
  }

  close(code = 1000, reason = ""): void {
    if (this._closed) return;
    try {
      const reasonBuf = Buffer.from(reason, "utf8");
      const payload = Buffer.allocUnsafe(2 + reasonBuf.length);
      payload.writeUInt16BE(code, 0);
      reasonBuf.copy(payload, 2);
      this.socket.write(encodeWsFrame(WS_OPCODE.CLOSE, payload));
    } catch {
      // ignore
    }
    this.socket.end();
    this.markClosed();
  }

  private markClosed(): void {
    if (this._closed) return;
    this._closed = true;
    this.audioQueue.clear();
    for (const h of this.closeHandlers) {
      try {
        h();
      } catch {
        // ignore
      }
    }
  }

  private handleData(chunk: Buffer): void {
    if (this._closed) return;
    this.recvBuffer = this.recvBuffer.length === 0 ? chunk : Buffer.concat([this.recvBuffer, chunk]);

    while (this.recvBuffer.length >= 2) {
      const b0 = this.recvBuffer[0];
      const b1 = this.recvBuffer[1];
      const fin = (b0 & 0x80) !== 0;
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      let payloadLen = b1 & 0x7f;
      let offset = 2;

      if (payloadLen === 126) {
        if (this.recvBuffer.length < 4) return;
        payloadLen = this.recvBuffer.readUInt16BE(2);
        offset = 4;
      } else if (payloadLen === 127) {
        if (this.recvBuffer.length < 10) return;
        const bigLen = this.recvBuffer.readBigUInt64BE(2);
        if (bigLen > 4n * 1024n * 1024n) {
          this.close(1009, "Message too big");
          return;
        }
        payloadLen = Number(bigLen);
        offset = 10;
      }

      const maskBytes = masked ? 4 : 0;
      const frameTotal = offset + maskBytes + payloadLen;
      if (this.recvBuffer.length < frameTotal) return;

      let payload = Buffer.allocUnsafe(payloadLen);
      if (masked) {
        const maskKey = this.recvBuffer.subarray(offset, offset + 4);
        const raw = this.recvBuffer.subarray(offset + 4, frameTotal);
        for (let i = 0; i < payloadLen; i++) {
          payload[i] = raw[i] ^ maskKey[i & 3];
        }
      } else {
        this.recvBuffer.copy(payload, 0, offset, frameTotal);
      }

      this.recvBuffer = this.recvBuffer.subarray(frameTotal);
      this.dispatchFrame(fin, opcode, payload);
      if (this._closed) return;
    }
  }

  private dispatchFrame(fin: boolean, opcode: number, payload: Buffer): void {
    if (opcode === WS_OPCODE.CLOSE) {
      this.close(1000);
      return;
    }
    if (opcode === WS_OPCODE.PING) {
      if (!this._closed) this.socket.write(encodeWsFrame(WS_OPCODE.PONG, payload));
      return;
    }
    if (opcode === WS_OPCODE.PONG) return;

    if (opcode !== WS_OPCODE.CONTINUATION) {
      if (fin) {
        this.emitMessage(opcode, payload);
      } else {
        this.fragOpcode = opcode;
        this.fragChunks = [payload];
      }
      return;
    }

    if (this.fragOpcode !== null) {
      this.fragChunks.push(payload);
      if (fin) {
        const full = Buffer.concat(this.fragChunks);
        const op = this.fragOpcode;
        this.fragOpcode = null;
        this.fragChunks = [];
        this.emitMessage(op, full);
      }
    }
  }

  private emitMessage(opcode: number, payload: Buffer): void {
    if (opcode === WS_OPCODE.TEXT) {
      const text = payload.toString("utf8");
      try {
        for (const h of this.textHandlers) h(text);
      } catch {
        this.close(1007, "Invalid message");
      }
    } else if (opcode === WS_OPCODE.BINARY) {
      const u8 = new Uint8Array(payload.buffer, payload.byteOffset, payload.byteLength);
      for (const h of this.binaryHandlers) h(u8);
    }
  }
}

/**
 * 零外部依赖的 HTTP + RFC 6455 WebSocket 单端口复用服务器。
 * - WS 路径处理 `/lan-link/v1` 控制与音频二进制流
 * - HTTP 路径可承载 `/lan-link/v1/cover/:id` 本地封面代理
 */
export class MinimalLanWsServer {
  private server: http.Server | null = null;
  private connections = new Set<SocketWsConnection>();
  private readonly options: MinimalWsServerOptions;
  private boundPort = 0;

  constructor(options: MinimalWsServerOptions) {
    this.options = options;
  }

  get port(): number {
    return this.boundPort;
  }

  async listen(preferredPort: number, host = "0.0.0.0"): Promise<number> {
    if (this.server) return this.boundPort;
    const server = http.createServer((req, res) => {
      if (this.options.httpHandler) {
        this.options.httpHandler(req, res);
      } else {
        res.writeHead(404);
        res.end("Not Found");
      }
    });

    server.on("upgrade", (req, socket, head) => {
      const urlPath = (req.url ?? "").split("?")[0];
      if (urlPath !== this.options.wsPath) {
        socket.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n");
        socket.destroy();
        return;
      }
      const key = req.headers["sec-websocket-key"];
      if (!key || typeof key !== "string") {
        socket.write("HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n");
        socket.destroy();
        return;
      }
      const accept = crypto
        .createHash("sha1")
        .update(key + WS_GUID)
        .digest("base64");
      socket.write(
        [
          "HTTP/1.1 101 Switching Protocols",
          "Upgrade: websocket",
          "Connection: Upgrade",
          `Sec-WebSocket-Accept: ${accept}`,
          "\r\n",
        ].join("\r\n"),
      );

      const conn = new SocketWsConnection(socket as net.Socket);
      this.connections.add(conn);
      conn.onClose(() => this.connections.delete(conn));
      this.options.onConnection(conn, req);
      if (head && head.length > 0) {
        socket.emit("data", head);
      }
    });

    const tryBind = (port: number) =>
      new Promise<number>((resolve, reject) => {
        const onErr = (err: NodeJS.ErrnoException) => {
          server.off("listening", onListen);
          reject(err);
        };
        const onListen = () => {
          server.off("error", onErr);
          const addr = server.address();
          resolve(typeof addr === "object" && addr ? addr.port : port);
        };
        server.once("error", onErr);
        server.once("listening", onListen);
        server.listen(port, host);
      });

    try {
      this.boundPort = await tryBind(preferredPort);
    } catch (err) {
      const code = (err as NodeJS.ErrnoException)?.code;
      if (preferredPort !== 0 && (code === "EADDRINUSE" || code === "EACCES")) {
        this.boundPort = await tryBind(0);
      } else {
        throw err;
      }
    }

    this.server = server;
    return this.boundPort;
  }

  async close(): Promise<void> {
    for (const c of [...this.connections]) {
      c.close(1001, "Server closing");
    }
    this.connections.clear();
    const s = this.server;
    this.server = null;
    this.boundPort = 0;
    if (!s) return;
    await new Promise<void>((resolve) => s.close(() => resolve()));
  }
}
