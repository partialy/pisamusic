# 获取启动配置与服务网关

> **V2 升级说明**：当前及后续版本统一使用 `GET /api/config/v2/bootstrap`（仅允许 `x-pm-enc-ver: 2`，无 V1 兼容）。旧路径 `GET /api/config/bootstrap` 仅在 3.8 旧版更新检查维护期保留，非 V2 请求仅返回不可解析占位端点（`https://music-runtime.invalid/`）与 `updater.desktop`，不泄露真实端点或网关签名。

客户端（Android / PC）启动时拉取的第 1 层基础配置，包含 API 服务网关、第三方音乐接口端点、网关验签密钥及 PC 自动升级策略。

- **请求方法**：`GET`
- **请求路径**：`/api/config/v2/bootstrap`（旧版维护期：`/api/config/bootstrap`）
- **需要鉴权**：否
- **加密模式**：端到端加密 V2（旧路径非 V2 仅返回占位端点与桌面更新配置）

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "version": "1.0.0",
    "updatedAt": 1700000000000,
    "endpoints": {
      "kw_search": "https://gateway.partialy.cn/kw/search",
      "kg_search": "https://gateway.partialy.cn/kg/search",
      "wy_search": "https://gateway.partialy.cn/wy/search",
      "tx_search": "https://gateway.partialy.cn/tx/search",
      "msBaseUrl": "https://gateway.partialy.cn/music-service/"
    },
    "musicService": { "enabledSources": [] },
    "batchDownload": {
      "standardMax": 10,
      "vipLevelMax": {
        "1": 100
      }
    },
    "playbackSourceFallback": {
      "schemaVersion": 1,
      "revision": 1,
      "rules": {
        "kg": {
          "enabled": false,
          "mode": "prefer",
          "sources": ["kw", "wy", "qq"],
          "minMatchScore": 0.85,
          "maxDurationDiffSec": 5,
          "searchLimit": 10,
          "matchCacheTtlSec": 604800,
          "negativeCacheTtlSec": 600
        }
      }
    },
    "gatewaySign": {
      "secret": "gateway_sign_secret_key",
      "as": "pmsign"
    },
    "updater": {
      "desktop": {
        "enabled": true,
        "feedBaseUrl": "https://pisamusic.partialy.cn/api/config/desktop-updates/win32/x64",
        "checkOnStartup": true,
        "startupDelayMs": 3000
      }
    }
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `version` | `string` | 启动配置版本号 |
| `updatedAt` | `number` | 配置更新时间戳 |
| `endpoints` | `Record<string, string>` | 音乐源与网关路由端点映射字典 |
| `endpoints.msBaseUrl` | `string`（可选） | PM music-service 的 HTTPS 基地址，可包含路径前缀。未配置时缺省或为空字符串 |
| `musicService.enabledSources` | `string[]` | 已开启试运行的音源。仅支持 `kw`（酷我）、`qq`（QQ 音乐）、`soda`（汽水音乐）、`migu`（咪咕音乐），默认 `[]`。旧版响应可能省略整个 `musicService` |
| `musicSources` | `object`（可选） | 生效的音源配置。旧客户端继续使用 `endpoints` 和 `musicService` |
| `downloadProtocolVersion` | `number`（可选） | 为 `3` 表示支持独立下载换源 V3；缺失继续 V2，已预检任务保持原协议 |
| `batchDownload.standardMax` | `number` | 注册用户单次批量下载上限（`1~5000`，默认 `10`），供客户端本地校验 |
| `batchDownload.vipLevelMax` | `Record<string, number>` | VIP 各等级单次批量下载上限映射（如 `{"1": 100}`，范围 `1~5000`，未配置等级按不超过当前等级的最高档位回落，兜底 VIP 1） |
| `userPermissions.downloadEnabled` | `boolean`（可选） | 当前身份下载权限。公开 `/api/config/bootstrap` 按全局默认开关返回；`startup`/`desktop-startup` 与 `/api/config/user-permissions` 按登录账号单独配置优先于全局开关返回。为 `false` 时覆盖全部音源（含 `cloud` 网盘）并从响应副本中移除 `download` 能力 |
| `playbackQuality.nonVipQualityCount` | `number` | 旧版兼容字段（固定为 5，不限制音质） |
| `playbackQuality.lowestQualityRouteEnabled` | `boolean` | 是否开启全局最低档播放路由（默认 `false`；开启后除 `cloud` 与 `spotify` 外的非 VIP 播放取链统一路由至最低档位，下载与 VIP 不受影响） |
| `playbackQuality.wyRealIp` | `string` | 网易云统一 `realIP`（默认 `"116.25.146.177"`，留空表示不携带） |
| `playbackSourceFallback` | `object`（可选） | 在线播放自动换源策略（含 `schemaVersion`、服务端 `revision` 与 `rules.kg`；默认关闭 `enabled: false`） |
| `playbackSourceFallback.rules.kg` | `object` | 酷狗自动换源规则：`enabled`、`mode`（`prefer` / `failure`）、`sources`（`kw`/`wy`/`qq` 有序数组）、`minMatchScore`（`0.70~1.00`）、`maxDurationDiffSec`（`0~15`）、`searchLimit`（`1~20`）、`matchCacheTtlSec`（`60~604800`）、`negativeCacheTtlSec`（`0~3600`） |
| `playbackSourceFallback.rules.kg.sourcesWithKgLite` | `string[]`（可选） | 新版客户端读取的完整候选顺序。配置包含 KL 时下发，默认顺序为 `kg-lite`、`kw`、`wy`、`qq`，兼容字段 `sources` 保留旧版支持的候选源。 |

`musicSources.sources` 以 `kg`、`kg-lite`、`wy`、`kw`、`qq`、`soda`、`migu`、`qianqian`、`fivesing`、`bilibili`、`apple`、`spotify`、`jamendo`、`joox`、`cloud` 为键。每项包含 `enabled`、`trial`、`capabilities`，使用外部微服务的音源还可包含有效的 `serviceBaseUrl`。能力取值为 `search`、`play`、`quality`、`download`、`lyrics`、`favorite`、`playlist`、`share`、`playlistSearch`、`playlistTracks`、`playlistParse`、`playlistRecommended`、`playlistCategories`、`playlistCategory`、`accountLogin`。`kg-lite`（酷狗概念版，展示短标签 `KL`）默认关闭且必须单独配置 `serviceBaseUrl`（禁止回退 `msBaseUrl`，也不投影进旧版 `musicService.enabledSources`），启用后开放 `search`、`play`、`quality`、`download`、`lyrics`、`favorite`（歌曲收藏）、`playlist`（添加到自建歌单）和单曲 `share`。`qualities["kg-lite"]` 含 `128`/`320`/`flac`/`high`/`viper_atmos`/`viper_clear` 六个可下载档位，实际档位以取链结果为准。管理员可单独关闭该音源下载。千千、5sing、哔哩哔哩、Apple Music 和 Spotify 默认关闭，仅通过 `musicSources` 下发。QQ、汽水、咪咕、千千、5sing 和哔哩哔哩可单独控制下载与收藏。Apple Music 的 `play` 和 `quality` 对应试听，支持歌曲收藏。Spotify 暂无生效能力。每个音源可选 `trialLabel`，未填写时 PM 使用“试运行”。PM 仅在 `trial=true` 时把文案附在音源标签后。

`musicSources.qualities` 按音源下发音质目录，含独立的 `cloud` 入口。每档包含 `key`（稳定任务键，如 `kg:128`）、`value`（接口取值，如 `128`）、`label`（显示名称，如“标准”）、`rank`（降档排序）及 `downloadable`（是否为可下载完整音轨）。网易云的 `wy-br`、`wy-level` 键分别对应码率与音质等级接口。后台可按档位覆盖 `label` 与 `value`。后台补录的档位只在保存有效名称和取值后下发。未确定回退顺序时 `rank` 为 `-1`，客户端按该取值精确取链。仅修改名称时 `key` 不变，修改取值后新选档使用对应取值的新键。历史下载任务仍按其原键取链。旧客户端可忽略新增字段。

`musicSources.kuwo` 分别下发 W 原搜索（`legacySearch`）和 WN music-service 搜索（`musicServiceSearch`）的显隐。旧试运行配置缺少 `kw` 标记时，只要有有效的 music-service 地址，WN 搜索默认可用。两个入口独立请求，歌曲身份均为 `kw`。播放与下载固定下发 `playbackRoute: "music-service"`，统一交由 WN 取链。未配置 music-service 地址时，保留 W 搜索，停用 WN 搜索和酷我播放、选音质与下载能力。
| `gatewaySign.secret` | `string` | 客户端请求网关时的签名私钥 |
| `gatewaySign.as` | `string` | 客户端请求网关时的签名 Header / Query 名称 |
| `updater.desktop.enabled` | `boolean` | 是否开启 PC 自动更新 |
| `updater.desktop.feedBaseUrl` | `string` | `electron-updater` 使用的 generic feed 基地址 |
| `updater.desktop.checkOnStartup` | `boolean` | 是否在软件启动后自动检查更新 |
| `updater.desktop.startupDelayMs` | `number` | 启动后延迟检查更新的毫秒数 |

### 停机维护响应

当后台开启停机维护（`appAvailable = false`）时，接口返回 `-233` 错误码及停机提示：

```json
{
  "code": -233,
  "msg": "服务器正在例行维护，预计 12:00 恢复",
  "data": null,
  "success": false
}
```


### 客户端公共请求缓存（clientRequestCache）

可选字段，旧客户端可忽略。管理后台「基础配置 / 请求缓存」统一管理，通过已有 runtime config 更新。

| Field | Type | Default / semantics |
| --- | --- | --- |
| enabled / pmEnabled / yixiEnabled | boolean | true; global and client switches |
| dailyEnabled | boolean | true; Asia/Shanghai midnight expiration |
| staleOnError | boolean | true; explicitly allowlisted transient network failures only |
| epoch | integer | 1; change invalidates previous namespace |
| pmDiskMb / yixiDiskMb | integer | 50 / 200; physical cache budget |
| ttlSec | object | per-operation seconds, 0 disables |
| sourceTtlSec | object | keys such as kg.songSearch, qq.songSearch, kg.daily; source-specific overrides, daily only 0/1 |

TTL defaults (seconds): songSearch 86400, playlistSearch 86400, categories 604800, categoryList 43200, hotSearch 1800, suggest 7200, newSongs 7200, recommended 21600, lyrics 2592000, metadata 604800, playlistDetail 86400, playlistTracks 43200, comments 300, commentReplies 120.

公共缓存不区分 Cookie / 账号。用户身份、权限、配额、取链及私有资源不在此配置的可缓存范围内。

### 客户端音乐接口路由 V2

musicSources.apiRouteMode 取 direct 或 proxy，旧服务缺省时按 direct 处理。musicSources.apiRouteRevision 在模式变更时递增。客户端启动或手动刷新首页时应用这两个字段，音乐交互只读已有快照。刷新失败保留当前配置，路由版本用于缓存隔离和拒收迟到结果。正常模式仅普通歌曲搜索允许在指定的网络故障下回退代理，已迁移接口在代理模式使用已配置的等价代理。
