# PM Logger V1 事件字典与存储契约

> 适用范围：PM Android 独立日志库 `pm_logs.db` V1、Server Schema v33（`client_log_events`）与 Admin「客户端日志」分区工作区。

## 1. 通用字段与等级定义

- **等级（`level`）**：`DEBUG(10)`、`INFO(20)`、`WARN(30)`、`ERROR(40)`、`FATAL(50)`。正式包默认禁止持久化 `DEBUG`。
- **分类（`category`）**：`playback`、`download`、`search`、`network`、`source_match`、`crash`、`system`、`webview`。
- **关联标识**：`trace_id`（业务主链路）、`span_id` / `parent_span_id`（子步骤/网络 Span）、`session_id`（播放会话）、`account_scope`（本地不透明账号隔离哈希，访客固定为 `guest`，历史未知归属为 `legacy_unknown`）。
- **脱敏红线**：禁止记录搜索原词、Cookie、Authorization、Token、签名（`s/n/t/sign`）、`dfid` 原值、完整临时下载 URL、绝对本地私有文件路径与未经脱敏的原始请求/响应正文；URL 仅保留 `scheme://host/path`（长签名路径段替换为 `<sig>`）与白名单技术 Query 参数（`id/page/pagesize/limit/offset/type/source/quality/version/platform`）。

## 2. 各模块事件字典

| 分类 (`category`) | 事件名 (`event_name`) | 典型等级 | 核心脱敏字段 (`payload_json`) | 说明 |
| --- | --- | --- | --- | --- |
| `search` | `search_submit` | INFO | `entry`、`source`、`page`、`keyword_len` | 统一搜索提交入口（不含原词） |
| `search` | `suggestion_start` / `suggestion_end` / `suggestion_cancel` | INFO | `source`、`keyword_len`、`result_count`、`duration_ms` | 联想提示词生命周期与取消 |
| `search` | `search_start` / `cache_hit` / `cache_miss` | INFO | `source`、`page`、`generation`、`keyword_len` | 正式搜索启动与缓存命中 |
| `search` | `request_attempt` / `cookie_fallback` | INFO / WARN | `source`、`auth_mode`、`dfid_ready`、`biz_code` | Cookie 请求与匿名回退 |
| `search` | `search_success` / `search_failed` / `search_cancelled` / `stale_result_ignored` | INFO / WARN / ERROR | `source`、`page`、`result_count`、`duration_ms`、`error_code` | 搜索结果、取消与陈旧结果丢弃 |
| `network` | `http_response` / `http_failed` / `http_cancelled` | INFO / WARN / ERROR | `client`、`method`、`host`、`url`、`status`、`streaming`、`content_length`、`dns_ms`、`connect_ms`、`tls_ms`、`ttfb_ms`、`protocol` | 全量 OkHttp 客户端与阶段耗时摘要（跳过 `/api/client-logs` 等内部上报路径防递归） |
| `playback` | `play_requested` / `url_resolve` / `cache_hit` / `cache_miss` / `buffer_start` / `buffer_end` / `ready` / `started` / `pause` / `stop` / `audio_focus` / `media_session` / `player_error` / `ended` | INFO / WARN / ERROR | `source`、`actual_source`、`quality`、`reason`、`duration_ms`、`error_code` | 播放会话全链路事件（兼容旧 `playback_diagnostic_events` 与 `playback_fault_logs`） |
| `download` | `download_enqueue` / `download_claim` / `url_resolve` / `quota_check` / `quality_fallback` / `download_progress` / `download_pause` / `download_resume` / `download_save` / `download_complete` / `download_cancelled` / `download_failed` | INFO / WARN / ERROR | `task_id`、`attempt_generation`、`source`、`quality`、`storage_backend`、`progress_pct`、`bytes`、`avg_bps`、`error_code` | 下载任务全链路状态（按 10% 或 10s 限频采样进度） |
| `source_match` | 兼容 `playback_source_traces` 投影 | INFO / WARN | `traceId`、`triggerReason`、`originSource`、`actualSource`、`finalOutcome`、`isSwitched`、`failedStage`、`totalDurationMs` | 自动换源 V2 链路记录 |
| `crash` | 兼容 `playback_fault_logs` (`scene=app_crash`) + `CrashSpool` 应急导入 | FATAL | `failureType`、`errorType`、`errorMessage`、`stackTrace` | 崩溃应急落盘并在下次启动幂等导入 |

## 3. 旧表兼容与删表节奏（Q7）

- 本版本已完成 `pm_local_music.db` 四张历史诊断表（`playback_fault_logs`、`playback_fault_state`、`playback_diagnostic_events`、`playback_source_traces`）到 `pm_logs.db` 的幂等迁移与只读统一投影；主库旧表保留只读，待下个经验证的独立版本再按迁移校验闸门清理删除。

## 4. PM Logger V2（2026-12-11）

- 成功请求仅保存 method/host/path/技术 URL 摘要、HTTP 状态、媒体类型/长度及阶段耗时；失败（包括 HTTP 200 业务失败）才附带脱敏详情。业务码按 QQ/网易/酷狗及系统信封区分，不统一按非零判错。
- 网络响应通过有界 peekBody（4096 字节）读取，不消费 Retrofit 响应流、不重发；只允许有限公开 API 的结构化白名单字段。敏感 API、签名资源、对象存储、图片/音频/流式数据不保存正文。Cookie、Token、签名、搜索原词及未知值默认隐藏；仍受 8 KiB payload、等级、留存及上报预算约束。
- Trace 通过协程 ThreadContextElement 在创建 Call 时转换为不可变 Request tag；各请求独立 spanId，捕获账号 scope；分页继承业务根 Trace。合并的同一公共缓存请求只记一次实际网络请求（归属发起该 flight 的 Trace），不得伪造重复 HTTP 事件。
- 系统持久日志在加解密拦截器外层，响应仍为加密信封时标记解密失败；协议 res-dec: 1 保留。DNS/TCP/TLS/TTFB 为可获得的阶段时间，连接池复用或未完成阶段可能无值；HTTP 摘要耗时到响应头/诊断采集，不等同于流媒体下载全量耗时。

| 分类 | 事件 | 说明 |
| --- | --- | --- |
| network / search / playback / download | http_response | 成功摘要或 HTTP 非成功失败详情；status、client、source、method、host、path、total_ms |
| 同上 | http_business_failed / http_parse_failed | HTTP 成功但业务失败、非法响应或解密失败；business_code、response_success、response_message、failure_stage |
| 同上 | http_failed / http_body_failed / http_cancelled | 连接/读取失败及主动取消，timeout 与 cancelled 分离；error_type、error_message、failure_stage |
| search | playlist_search_start / playlist_search_success / playlist_search_failed / playlist_search_cancelled | 歌单搜索/分页 Trace |
| playback | playback_diagnostic_url_resolve / playback_diagnostic_source_search | 播放取链与换源搜索边界，outcome=started/success/failed/cancelled |
| playback | media_cdn_response / media_cdn_failed | Media3 HTTP DataSource 独立适配器，待 P0 在 origin factory 接入；不记媒体 URL 凭证及正文 |
| playback | media_cache_hit / media_cache_miss / media_cache_range_hit / media_cache_alias_hit / media_cache_invalid | P0 负责触发，V2 通用事件库可直接承载；本分支不实现缓存业务 |

### P0 合并接入点

1. PlaybackSourceResolver 的 inFlightScope.async 内以 withPlaybackDiagnosticScope("resolve", source) 包裹一次实际解析，包括换源搜索及取链；若另建协程，显式继承 RequestTraceContext。现有 PlayUrlGetter 与 DefaultPlaybackSourceSearchGateway 已接入，根层接入后可自动共享 Trace。
2. RefreshingOriginDataSource.Factory 的 HTTP origin DataSource.Factory 使用 Media3DiagnosticDataSource.factory(delegate, parentTag) 包装；在业务层捕获不可变 parentTag，不能在 Media3 工作线程从普通 ThreadLocal 推断业务身份。适配器不改缓存命中、Range、DataSpec、EOF 或重试行为；P0 决定实际接入位置。
3. 物理缓存事件由 P0 发射，复用 PmLogger、TraceContext、accountScope；不要新增独立日志表或重复上报。

### 日志详情

复制 Trace ID、当前完整事件 JSON 或本地保留的整条 Trace JSON 数组；按稳定游标遍历所有页，时间线可切换详情。复制不关闭 Sheet。Android 13+ 使用系统剪贴板反馈，低版本使用 PmMessage；超出系统 Binder 限制时提示失败，不静默截断，可使用导出功能。经典/焕新共用详情 Sheet。
