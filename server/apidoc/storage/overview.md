# 对象存储与上传

## 路由策略

Admin 在「系统与安全 → 运行与数据 → 对象存储」编辑供应商、签名时效和上传限制，通过现有 `/api/admin/runtime-config` 接口读写。`storage.largeFileProvider` 和 `storage.smallFileProvider` 均接受 `qiniu` 或 `r2`，默认为 `qiniu`。文件按如下用途选择供应商和访问权限。

| 策略 | 公开对象 | 私有对象 |
| --- | --- | --- |
| 大文件存储 | Android 安装包、PC 安装包、latest.yml、可选 blockmap | 云盘音频 |
| 小文件存储 | 用户头像、歌单封面、云盘封面和歌词、反馈及回复图片、后台内容图片和图标 | — |

对象 key 由 Server 生成且以 pisamusic/ 开头。每条记录保留 provider、bucket 和 objectKey。切换策略仅影响新获准的上传。PC 同组更新文件通过 /api/admin/desktop-updates/upload-tokens 批量获取凭证，旧版本 blockmap 仍通过稳定更新入口读取。

## 上传凭证和会话

通用凭证含 method、provider、sessionId、key、bucket 和 expiresAt。业务响应可以附加归属及资源 ID。

- POST 向 uploadUrl 发送 multipart 表单，包含 token、key、可选 x:name 和 file。
- PUT 向 uploadUrl 发送原始文件请求体，并原样应用响应中的 headers。已写对象的条件 PUT 可能返回 412，完成接口会核验实际对象。
- MULTIPART 凭证返回 partSize 和 partCount。客户端按顺序从 1 编号，通过 parts 获取有限批次签名，逐片 PUT。业务完成接口由 Server 对照分片列表完成合并并核验最终对象。

用户会话控制挂载于 /api/storage/uploads/:id，使用用户 JWT。管理员会话控制挂载于 /api/admin/storage/uploads/:id，使用管理员 JWT。

| 动作 | 方法与路径 | 请求 |
| --- | --- | --- |
| 签发分片 | POST /parts | partNumbers 数组，每批最多 12 个且不可重复 |
| 续签 | POST /renew | 空对象 |
| 取消 | POST /abort | 空对象 |

PM 与 PC 的头像、账号歌单封面和云盘投稿请求携带 uploadProtocol 为 2 时使用通用凭证。老版本继续使用原七牛 POST 接口。头像保存资料时携带 avatarKey 和 avatarSessionId，旧资料继续用原 avatarKey 读取。Admin 图片完成接口继续绑定原业务标识和已签发对象。

## 反馈

- 用户 JWT 调用 POST /api/feedback/uploads，传入 fileSize 和 mimeType，返回单张图片上传凭证。
- 图片上传后，调用 POST /api/feedback/v3，传入 feedback_type、description、可选 remark、设备信息 JSON 字符串 device、按顺序排列的 imageSessionIds。Server 先校验归属、大小及真实图片格式，再写反馈记录及附件关联。
- POST /api/feedback/v2 和旧 POST /api/feedback 继续接收 images multipart 字段。服务端有界转发图片到所选对象存储。结果和记录查询 DTO 保持兼容。
- 反馈和回复图片的对象可公开读取，列表和详情继续校验账号归属。删除反馈一并移除登记的用户图片和回复图片。

## 私有音频

云盘播放和下载即时校验曲目可播放状态。下架后拒绝新播放／下载取链，已经发放的签名 URL 按原 TTL 到期。封面和歌词的公开地址继续可读。整曲删除回收音频、歌词、封面和历史附件，物理删除失败保留待处理记录。

## 部署与验证

- 配置 server/.env.example 所列 R2 变量。R2_PUBLIC_FILE_DOMAIN 是公开桶域名，R2_PRIVATE_FILE_BUCKET 应关闭匿名访问。七牛公开安装包与既有公开图片共用配置。
- 公开桶和私有桶的 CORS 允许 Admin 所在的 Origin。本地为 `http://localhost:5173`，线上为 `https://pm.hs.partialy.cn`。允许 `GET`、`HEAD`、`PUT`，请求头 `Content-Type`、`If-None-Match`、`Range`，暴露 `ETag`、`Accept-Ranges`、`Content-Range`。共享桶应保留其他应用的规则。在实际环境验证旧七牛对象读取、R2 拒绝匿名读取私有桶及分片上传。
- 上线 R2 歌词字体直传前，在私有桶现有 Admin `PUT` CORS 规则的 `AllowedHeaders` 增加 `x-amz-checksum-sha256`。该头必须随 PUT 请求发送并纳入签名。保持现有 Origin 和其他请求头配置，更新后直接验证浏览器的 OPTIONS 和 PUT。
- 历史本地反馈图可在 Server 工作目录执行 `pnpm build` 后运行 `node dist/operations/migrateFeedbackImages.js` 盘点。传入 `--apply` 会按实际生产策略复制、校验云端字节并提交引用，随后移除本地原件。失败时保留原件。旧附件 URL 已迁移时会重定向到远端对象。
- 本次升级使用 Schema v25，新增 storage_upload_sessions 和 cloud_music_deletions。进行中上传的对象文件和对应桶配置随部署环境管理，数据库备份只包含关联记录。
