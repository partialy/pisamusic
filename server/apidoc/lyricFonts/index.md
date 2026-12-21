# 全局歌词字体接口（Schema V52）

用于管理可按需下载的歌词字体文件（`.ttf` / `.otf`，单文件上限 `25 MiB`）。常规体必填，粗体选填；不支持 `.ttc` 合集。

## 服务端存储与安全
- 字体文件经私有对象存储（R2/七牛）两段式上传：管理员先请求 `upload-token` 获取预签名直传凭证上传至 staging key，再调用创建/更新接口由服务端拉取校验魔数（`00 01 00 00` / `true` / `OTTO`）与 SHA-256 后转存至不可预测最终私有 key。
- 文件记录 `usageType = "lyric-font"`，引用 `type = "lyric-font"`，并在文件管理中受删除保护。

## 管理端接口（`/api/admin/lyric-fonts`，需管理员 JWT）

| 接口 | Method | 说明 |
| --- | --- | --- |
| 分页列表 | `GET /api/admin/lyric-fonts` | 查询参数 `offset` / `limit` / `keyword` / `enabled`，返回标准 `{ list, total, offset, limit, hasMore }` |
| 申请上传凭证 | `POST /api/admin/lyric-fonts/upload-token` | 入参 `{ fileName, fileSize, variant: "regular" \| "bold" }` |
| 创建字体 | `POST /api/admin/lyric-fonts` | 入参 `{ id?, name, author?, license?, description?, previewText?, sortOrder?, enabled?, regularSessionId, boldSessionId? }` |
| 更新字体 | `PATCH /api/admin/lyric-fonts/:id` | 支持更新元数据、替换 `regularSessionId` / `boldSessionId` 或 `clearBold: true` |
| 上下架切换 | `PATCH /api/admin/lyric-fonts/:id/publish` | 入参 `{ enabled: boolean }` |
| 删除字体 | `DELETE /api/admin/lyric-fonts/:id` | 删除记录并解除关联文件引用 |
| 预览字体字节流 | `GET /api/admin/lyric-fonts/:id/files/:variant` | 同源返回字体二进制供管理后台 `FontFace` 预览 |

## 客户端公开明文接口（`/api/client/lyric-fonts`）

| 接口 | Method | 说明 |
| --- | --- | --- |
| 在线字体目录 | `GET /api/client/lyric-fonts/catalog` | 支持 `offset` / `limit`（最大 100），仅返回已上架字体及 `regular` / `bold` 下载路径、SHA-256、体积与格式 |
| 下载字体文件 | `GET /api/client/lyric-fonts/:id/files/:variant` | 仅限已上架字体，`302` 重定向至短期签名下载 URL |
