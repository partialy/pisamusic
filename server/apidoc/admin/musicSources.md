# 音源配置

`GET /api/admin/music-sources` 读取配置。需要 Admin JWT，使用后台现有加密协议。

| 返回字段 | 说明 |
| --- | --- |
| `config.serviceBaseUrl` | 公共 music-service 地址。 |
| `config.legacyEndpoints` | 旧版适配器地址，包括酷狗、网易、酷我及共用代理。 |
| `config.sources` | 以稳定音源 ID 为键。每项含 `enabled`、`trial`、`disabledCapabilities` 和可选 `trialLabel`。可继承公共地址的音源支持 `serviceBaseUrl` 覆盖。 |
| `config.kuwo` | `legacySearch` 控制 W，`musicServiceSearch` 控制 WN，`playbackRoute` 控制播放及下载取链。 |
| `supported` | 每个音源已经实现的能力目录。 |
| `effective` | 与客户端启动配置一致的生效能力、路由和音质目录。 |
| `revision` | 保存时提交的配置版本。 |

`PUT /api/admin/music-sources` 接收 `{ config, revision }`。保存后返回更新后的配置。版本冲突返回 HTTP 409，地址和能力校验失败返回 HTTP 400。

新增地址必须是可信的 HTTPS 网关地址，允许路径前缀。额外可信网关可通过 `MUSIC_SOURCE_GATEWAY_ORIGINS` 登记，以逗号分隔纯 origin。PM 只在 `trial=true` 时显示标记。`trialLabel` 单行最多 16 个字符，传空字符串恢复默认“试运行”，旧后台未传该字段时保留原值。关闭下载后，服务端在配额事务内拒绝新批次。

千千 (`qianqian`) 与 5sing (`fivesing`) 默认关闭，试运行标记默认开启，支持配置单曲搜索、播放、音质与服务地址。旧客户端继续读取兼容字段。启动配置及酷我路由见[启动配置](../config/getBootstrap.md)。
