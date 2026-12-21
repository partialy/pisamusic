# 全局歌词字体接口（Schema V53）

用于管理可按需下载的歌词字体文件（`.ttf` / `.otf`，单文件上限 `25 MiB`）。常规体必填，粗体选填；不支持 `.ttc` 合集。

## 服务端存储与安全
- R2 路径由浏览器计算完整文件 SHA-256，将其传给 `upload-token`。使用票据返回的 `x-amz-checksum-sha256` 和 `If-None-Match: *` 请求头单次直传私有对象键，由 R2 验证摘要并禁止覆盖。后端使用 `HeadObject` 确认实际大小、MIME 和 R2 返回的摘要，再按同一 ETag 读取前 4 字节检查 TTF/OTF 魔数，直接登记原对象。常规体与粗体按各自上传会话绑定，只有成功入库才消耗会话。七牛继续使用已有拉取校验和转存流程。
- 过期上传会话走现有清理流程。R2 `pisamusic/lyric-fonts/objects/` 同时承载等待确认和已登记对象，桶生命周期规则应保留该前缀，已登记字体由文件记录引用保护。私有桶 CORS 须允许 [`x-amz-checksum-sha256` 请求头](../storage/overview.md)。
- 文件记录 `usageType = "lyric-font"`，引用 `type = "lyric-font"`，并在文件管理中受删除保护。
- Admin 保存前生成 `submissionId`（UUID）。同一提交 ID 绑定同一管理员和同一组保存字段，成功回执与字体、文件引用同一数据库事务提交。超时先查询回执，状态未确认时可用原提交 ID 和原上传会话重试保存。回执 `unconfirmed` 表示暂未观察到提交成功，`saved` 返回 `fontId`。

## 管理端接口（`/api/admin/lyric-fonts`，需管理员 JWT）

| 接口 | Method | 说明 |
| --- | --- | --- |
| 分页列表 | `GET /api/admin/lyric-fonts` | 查询参数 `offset` / `limit` / `keyword` / `enabled`，返回标准 `{ list, total, offset, limit, hasMore }` |
| 申请上传凭证 | `POST /api/admin/lyric-fonts/upload-token` | 入参 `{ fileName, fileSize, variant: "regular" \| "bold", sha256? }`，R2 必须提供 64 位小写十六进制 SHA-256 |
| 创建字体 | `POST /api/admin/lyric-fonts` | 入参 `{ submissionId?, id?, name, author?, license?, description?, previewText?, sortOrder?, enabled?, regularSessionId, boldSessionId? }` |
| 更新字体 | `PATCH /api/admin/lyric-fonts/:id` | 支持 `submissionId`、更新元数据、替换 `regularSessionId` / `boldSessionId` 或 `clearBold: true` |
| 查询保存回执 | `GET /api/admin/lyric-fonts/submissions/:id` | 返回 `{ status: "saved", fontId }` 或 `{ status: "unconfirmed" }` |
| 上下架切换 | `PATCH /api/admin/lyric-fonts/:id/publish` | 入参 `{ enabled: boolean }` |
| 删除字体 | `DELETE /api/admin/lyric-fonts/:id` | 删除记录并解除关联文件引用 |
| 预览字体字节流 | `GET /api/admin/lyric-fonts/:id/files/:variant` | 同源返回字体二进制供管理后台 `FontFace` 预览 |

## 客户端公开明文接口（`/api/client/lyric-fonts`）

| 接口 | Method | 说明 |
| --- | --- | --- |
| 在线字体目录 | `GET /api/client/lyric-fonts/catalog` | 支持 `offset` / `limit`（最大 100），仅返回已上架字体及 `regular` / `bold` 下载路径、SHA-256、体积与格式 |
| 下载字体文件 | `GET /api/client/lyric-fonts/:id/files/:variant` | 仅限已上架字体，`302` 重定向至短期签名下载 URL |
