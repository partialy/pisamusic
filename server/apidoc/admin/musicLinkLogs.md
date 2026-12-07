# 取链日志管理

Admin JWT 鉴权，沿用后台加密协议，所有响应 private, no-store。日志仅覆盖到达取链业务入口的播放、下载及官网试听请求，客户端本地缓存不产生 Server 日志。

## 查询接口

- GET /api/admin/music-link-logs：offset / limit（默认 20，最大 100），from / to（毫秒时间戳，左闭右开，最长 91 天，默认北京时间今天）；可选 source、purpose、status、deviceKind、userId、deviceId、songId、id、cacheStatus、keyword（按用户、设备、歌曲或日志 ID 精确匹配）。data 为 list、total、offset、limit、hasMore。列表不包含媒体链接及响应/事件 JSON。
- GET /api/admin/music-link-logs/overview：相同筛选条件，返回 total、success、failed、rejected、hits、cacheRequests、successRate、cacheHitRate、writeFailures。命中率只针对已进入缓存流程的记录，writeFailures 为本进程日志写入失败次数。
- GET /api/admin/music-link-logs/:id：完整详情，含 media_url、trace_json、response_json、has_raw_response。新日志的 response_json 结构为 `{ req, res }`（完整上游请求地址与上游原始响应）；详情接口保留 `req` 并对 `res` 按已知诊断字段白名单脱敏（兼容无包装的历史日志）。完整受信媒体链接可能包含临时签名，仅管理员可读，不自动加载。用户 ID 与设备 ID 来自服务端验证结果；用户名称为查询时的现有用户名。
- GET /api/admin/music-link-logs/:id/response：返回未脱敏的原始 `response_json`（新日志包含完整的 `{ req, res }`），供管理员下载排查问题。

status: processing / success / failed / rejected / interrupted。cache_status: memory / redis / db / origin / coalesced。cache_hit 独立记录是否实际命中。并发合并任务共享诊断快照及 operation_id，用户和配额独立记录。

## 保留及清理

- GET /policy：retentionDays、writeFailures、cleaning；PUT /policy 请求体 {retentionDays: 7}，范围 1~90 整数，保存即时生效。
- POST /cleanup/preview 请求体 {mode: "days", days: 7} 或 {mode: "today"}，返回 cutoff、count。
- POST /cleanup 请求体为预览参数加 cutoff，需在 10 分钟内执行且截止时间合法，返回 deleted、remaining、hasMore。大规模清理单次最多 40 批、每批 500 条，并限制执行时长，有剩余可再次清理。
- days 按距当前时间 N × 24 小时；today 按北京时间当天 00:00。默认每小时自动清理超过 7 天的日志。处理中日志不直接删除，超过一小时仍未完成且非本进程活动请求的记录可标记疑似中断。迟到完成只更新原有记录，不重新插入。
- 清理不影响媒体缓存、取链统计、下载计次或用户配额。

## 取链探测开关

在缓存管理页通过 PUT /api/admin/music-sources 保存 linkCache.probeEnabled（布尔值，默认 true）。关闭后播放和下载取链均跳过媒体可达性探测，下载取链同时跳过完整音频检测并直接发放提取到的链接（日志明确标记 skipped / disabled，仍校验可信协议及链接有效期）。可能发放实际失效或试听链接，下载取链成功后的计次规则不变。独立音源健康探测及其 SSRF 防护不受影响。开启后仍执行既有探测流程，不放开 Fake-IP 或私网地址限制。

Schema v23：music_link_logs，SQLite / MySQL 5.7；升级前按现有数据库迁移流程备份。旧 Schema v22 指纹保持不变。
