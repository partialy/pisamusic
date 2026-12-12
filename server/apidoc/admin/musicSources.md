# 音源配置

`GET /api/admin/music-sources` 读取配置。需要 Admin JWT，使用后台现有加密协议。

| 返回字段 | 说明 |
| --- | --- |
| `config.serviceBaseUrl` | 公共 music-service 地址。 |
| `config.legacyEndpoints` | 旧版适配器地址，包括酷狗、网易、酷我及共用代理。 |
| `config.sources` | 以稳定音源 ID 为键。每项含 `enabled`、`trial`、`disabledCapabilities` 和可选 `trialLabel`。可继承公共地址的音源支持 `serviceBaseUrl` 覆盖。 |
| `config.kuwo` | `legacySearch` 控制 W，`musicServiceSearch` 控制 WN，`playbackRoute` 控制播放及下载取链。 |
| `config.linkCache` | 取链缓存策略：`defaultMinutes`（默认热点 TTL）、`kgRefreshMinutes`（酷狗各缓存层统一分钟数）、`sourceMinutes`（按音源覆盖，网盘键为 `cloud`）、`probeEnabled`（取链探测，默认 true）、`kgDfid`（留空自动注册）。时长均为 1～43200（30 天）的整数。酷狗、汽水、咪咕、5sing 固定持久化，新配置默认 720 分钟，其他音源缺省继承默认热点 TTL。旧版 `kgRefreshDays` 按分钟换算并截到上限。保存即时生效。后台在「缓存管理」页编辑，统计与明细接口见 [取链缓存管理](./musicLinkCache.md)。 |
| `supported` | 每个音源已经实现的能力目录。 |
| `qualityDefaults` | 每个展示行的内置档位及可补录的空档，含档位键、显示名称、请求取值及 `valueEditable`；网易云拆分为 `wy-br`（码率数字取值）与 `wy-level`（等级字母取值）两行。 |
| `config.qualityOverrides` | 可选覆盖表，以 `qualityDefaults` 的原始档位键索引，每项可设置 `label` 或 `value`。 |
| `effective` | 与客户端启动配置一致的生效能力、路由和音质目录。 |
| `revision` | 保存时提交的配置版本。 |

`PUT /api/admin/music-sources` 接收 `{ config, revision }`。保存后返回更新后的配置。版本冲突返回 HTTP 409，地址和能力校验失败返回 HTTP 400。

`qualityOverrides` 传入时整表替换，空对象恢复默认，省略时保留原配置。同音源同取链接口的请求取值不可重复。内置档保持原取链方式。空档以 `行键#序号` 索引（如 `qq#2`、`wy-br#4`、`wy-level#10`），需同时填写 `label` 和 `value`，清空两项移除补录档。`wy-br` 行仅接受正整数码率取值，`wy-level` 行仅接受小写字母开头的等级标识，保存后在 `effective.qualities.wy` 仍合并下发。试听固定档、网盘及未接入音源没有扩展档位。

新增地址必须是可信的 HTTPS 网关地址，允许路径前缀。额外可信网关可通过 `MUSIC_SOURCE_GATEWAY_ORIGINS` 登记，以逗号分隔纯 origin。PM 只在 `trial=true` 时显示标记。`trialLabel` 单行最多 16 个字符，传空字符串恢复默认“试运行”，旧后台未传该字段时保留原值。关闭下载后，服务端在配额事务内拒绝新批次。

千千 (`qianqian`) 与 5sing (`fivesing`) 默认关闭，试运行标记默认开启，支持配置单曲搜索、播放、音质与服务地址。旧客户端继续读取兼容字段。启动配置及酷我路由见[启动配置](../config/getBootstrap.md)。

## 客户端音乐接口路由 V2

config.apiRouteMode：direct（默认官方直连）或 proxy（全局应急代理）；旧后台保存时省略则保留已存值。config.apiRouteRevision 是服务端维护的非负版本，只有模式变化时递增，客户端传入的版本不参与计算。使用原 PUT /api/admin/music-sources 和配置 revision 冲突校验，无新增表。生效值见 effective 及启动配置 musicSources。当前客户端支持 KG/WY 普通歌曲搜索及 KG 联想词、搜索热词；其他尚未迁移的模块继续原路由，播放/下载取链、本人云盘、本地批量词图、平台接口不受开关影响。
