# 听歌识曲聚合匹配

> [!NOTE]
> 服务端聚合双源（网易云 `wy` 指纹与酷狗 `kg` 裸 PCM）听歌识曲接口。客户端统一上传 `8 kHz` 单声道 `s16le` 裸 PCM 音频，由服务端完成网易云 `afp.wasm` 指纹提取、网关签名、音源请求及候选结果归一化去重。

## 基本信息

- **请求路径**：`POST /api/audio/match`
- **传输协议**：沿用系统 API 默认端到端 AES-GCM 加密协议（不在明文白名单内，详见 [全局通信与协议规范](../common/overview.md)）
- **鉴权要求**：无强制登录要求（支持访客与登录态调用）
- **限流策略**：独立 IP 滑动窗口限流组 `audio-match`，**30 次 / 60 秒**
- **请求体上限**：受全局 `HTTP_JSON_BODY_LIMIT` 约束（默认 `1mb`），音频采样硬上限 **12 秒**（`192,000` 字节裸 PCM，Base64 约 `256 KB`）

---

## 请求参数（JSON Body）

| 字段 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| `pcmBase64` | `string` | 是 | - | 原始 PCM 音频数据的 Base64 编码。必须为 **8 kHz、单声道、16-bit signed little-endian (`s16le`)**，即 `16,000 bytes/s`；解码后长度须在 `16,000` 字节（1 秒）至 `192,000` 字节（12 秒）之间。 |
| `mode` | `"wy" \| "kg" \| "dual"` | 否 | `"dual"` | 识别模式：`wy` 仅执行网易云 3 秒极速指纹；`kg` 仅执行酷狗最长 10 秒裸 PCM 识别；`dual` 并发调度双源并合并结果。传入其他值时自动回落为 `"dual"`。 |

### 请求示例

```json
{
  "pcmBase64": "AAAAAQD//wIAAgD9/w...",
  "mode": "dual"
}
```

---

## 响应结构

遵循统一响应封装 `{ code, msg, success, data }`。即使所有上游源均未命中，只要请求参数合法且网关配置正常，接口仍返回 HTTP `200` 与 `primary: null`、`candidates: []`，并通过 `sources` 明细反馈各源执行与错误状态（单源超时或失败不影响另一源返回）。

### `data` 字段说明

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `primary` | `AudioMatchTrack \| null` | 推荐主结果。排序策略优先置顶 `wy` 首条（通常携带精确 `startTimeMs`），其次 `kg` 首条，无命中时为 `null`。 |
| `candidates` | `AudioMatchTrack[]` | 双源合并去重后的候选列表（含 `primary`，按 `source:id` 去重，先 `wy[0]`、`kg[0]`，再依次补齐其余 `wy` 与 `kg` 候选）。 |
| `sources.wy` | `AudioMatchSourceStatus` | 网易云识别源执行明细。 |
| `sources.kg` | `AudioMatchSourceStatus` | 酷狗识别源执行明细。 |

### `AudioMatchTrack` 字段说明

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `source` | `"wy" \| "kg"` | 命中音源标识。 |
| `id` | `string` | 曲目唯一标识：`wy` 为歌曲 ID，`kg` 为小写音频 FileHash（按 `hash_128` > `hash_320` > `hash_flac` > `hash_hit` 优先级选取）。 |
| `name` | `string` | 歌曲名。 |
| `artist` | `string` | 展示用歌手名（多歌手以 ` / ` 拼接）。 |
| `artists` | `string[]` | 结构化歌手名称数组。 |
| `album` | `string` | 专辑名（缺失时为空字符串）。 |
| `coverUrl` | `string` | 归一化为 HTTPS 的封面地址（缺失时为空字符串；`kg` 可能包含 `{size}` 尺寸占位符）。 |
| `durationMs` | `number \| null` | 歌曲总时长（毫秒），未知时为 `null`。 |
| `startTimeMs` | `number \| null` | 匹配片段在原曲中的起始时间点（毫秒）。`wy` 通常返回精确偏移，`kg` 固定为 `null`。 |
| `kgMixSongId` | `string \| null` | 仅 `kg` 源可选返回，酷狗 `mixsongid`。 |
| `dist` | `string \| null` | 仅 `kg` 源可选返回，声学指纹匹配距离值。 |

### `AudioMatchSourceStatus` 字段说明

| 字段 | 类型 | 说明 |
| :--- | :--- | :--- |
| `attempted` | `boolean` | 本次请求是否尝试调度该音源。 |
| `matched` | `boolean` | 该音源是否命中至少 1 条候选。 |
| `count` | `number` | 该音源返回的去重候选数量。 |
| `error` | `string`（可选） | 仅该音源上游请求失败、超时或响应异常时存在。 |

### 成功响应示例

```json
{
  "code": 0,
  "msg": "ok",
  "success": true,
  "data": {
    "primary": {
      "source": "wy",
      "id": "186016",
      "name": "晴天",
      "artist": "周杰伦",
      "artists": ["周杰伦"],
      "album": "叶惠美",
      "coverUrl": "<wy-https-cover-url>",
      "durationMs": 269000,
      "startTimeMs": 42500
    },
    "candidates": [
      {
        "source": "wy",
        "id": "186016",
        "name": "晴天",
        "artist": "周杰伦",
        "artists": ["周杰伦"],
        "album": "叶惠美",
        "coverUrl": "<wy-https-cover-url>",
        "durationMs": 269000,
        "startTimeMs": 42500
      },
      {
        "source": "kg",
        "id": "a1b2c3d4e5f678901234567890abcdef",
        "name": "晴天",
        "artist": "周杰伦",
        "artists": ["周杰伦"],
        "album": "叶惠美",
        "coverUrl": "<kg-https-cover-url-with-{size}>",
        "durationMs": 269000,
        "startTimeMs": null,
        "kgMixSongId": "12345678",
        "dist": "18"
      }
    ],
    "sources": {
      "wy": { "attempted": true, "matched": true, "count": 1 },
      "kg": { "attempted": true, "matched": true, "count": 1 }
    }
  }
}
```

---

## 调度与上游细节

1. **网易云 (`wy`)**：截取末尾最近 3 秒 PCM（`48,000` 字节），在服务端通过 `vendor/afp.js` + `afp.wasm.js` 串行隔离计算 `audioFP`，以 `POST <wyBaseUrl>/audio/match?duration=<1..3>&audioFP=...` 携带网关签名与 `x-apicache-bypass: 1` 请求上游。
2. **酷狗 (`kg`)**：截取末尾最近 10 秒 PCM（`160,000` 字节），以 `POST <kgBaseUrl>/audio/match?t=<timestamp>`（`Content-Type: application/octet-stream`）携带网关签名与 `x-apicache-bypass: 1` 请求上游。
3. **超时与防跳转**：单个上游请求超时 `18s`，禁止自动跟随 3xx 重定向；上游失败会记录到对应 `sources.<src>.error` 而不会阻断另一源结果返回。
4. **双端客户端调度**：实际采集满 3 秒时分别并发发送 `mode: "wy"` 和 `mode: "kg"`，第 5、8、10、12 秒对未命中且无在途请求的音源继续识别。网易云发送最近 3 秒、酷狗发送最近最多 10 秒 PCM，单次请求超时 4 秒且服从会话剩余时间。任一音源命中立即显示候选，两源均命中立即停止采集并保存结果。15 秒到达时结束会话，已有任一音源结果则保存，否则展示未识别状态，迟到响应不进入结果和历史。

---

## 错误码

| HTTP 状态码 | 场景说明 |
| :--- | :--- |
| `400` | 缺少 `pcmBase64`、Base64 编码无效、录音时长不足 1 秒（`< 16,000` 字节）或超过 12 秒上限（`> 192,000` 字节）。 |
| `429` | 触发 `audio-match` IP 滑动窗口限流（超过 30 次/分钟）。 |
| `503` | 服务端 `bootstrap.gatewaySign.secret` 未配置（单源地址缺失则记录在 `sources.<src>.error`）。 |
| `500` | 未预期服务端内部异常。 |
