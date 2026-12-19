# Pisa Music LAN Link v1 契约资产目录

本目录存放「局域网多设备音频联动 V1（`pm-lan-link/1`）」的单一协议真源、双端可直接复用的参考契约代码以及跨端一致性测试向量。

## 文件清单

| 文件 | 作用 | 目标落地位置（开发启动后） |
| --- | --- | --- |
| `lan-link.schema.json` | 协议常量、端口、参数边界、枚举与 JSON Schema 单一真源 | 迁入 `shared/lan-link/lan-link.schema.json` |
| `lanLinkProtocol.ts` | TypeScript 协议常量、UDP/WS 类型定义、时钟/纠偏纯函数与 24B 二进制帧编解码器 | `yixi/electron/lanLink/protocol.ts`（渲染进程可复用类型） |
| `LanLinkProtocol.kt` | Kotlin 协议常量、数据类、错误码、时钟/纠偏纯函数与 24B 二进制帧编解码器 | `pm/app/src/main/java/cn/partialy/pm/lanlink/protocol/LanLinkProtocol.kt` |
| `test-vectors.json` | UDP / WS / 24B 二进制音频帧 Golden Hex / 时钟与漂移分级测试向量 | 迁入 `shared/lan-link/test-vectors.json`，供 Vitest 与 JUnit 共用 |

## 关键约定速查

- **UDP 发现端口**：`41234`（Magic `"PMLK"`，单包 <= 1024B）；mDNS 互补服务名 `_pisamusic-lan._tcp.`。
- **WebSocket / 封面代理端口**：默认 TCP `41235`（冲突时回退系统随机端口），路径 `/lan-link/v1` 与 `/lan-link/v1/cover/{coverId}`。
- **时间基准**：统一使用单调时钟微秒（Android `elapsedRealtimeNanos / 1000`，Electron `hrtime.bigint() / 1000n`），禁止墙上时间。
- **音频规格**：`48000 Hz / 2ch / 16-bit PCM (S16LE)`，每帧 `20ms`（960 samples/ch，3840B payload + 24B Big-Endian header = 3864B/帧）。
- **同步参数边界**：
  - 同步容差 `driftToleranceMs`：`10 ~ 100ms`（默认 `20ms`，步进 `5ms`）
  - 局域网缓冲 `syncBufferMs`：`150 ~ 600ms`（默认 `250ms`，步进 `25ms`）
  - 单设备硬件偏移 `deviceOffsetMs`：`-300 ~ +300ms`（默认 `0ms`，步进 `5ms`）
