# 播放器在线主题包（V2）

## 客户端
- GET /api/client/player-themes/catalog?catalogProtocol=2&engineVersion=1&appVersionCode=545
  - 公开、明文、匿名。统一响应 {code,msg,success,data}；data 为 {schemaVersion:1,categories:[{id,label}],items:[{id,name,description,categoryId,badgeText,metaNote,version,minEngineVersion,minAppVersionCode,packageUrl,sha256,sizeBytes,previewConfig,thumbnailUrl}]}。
  - 仅返回已发布且分类启用、引擎/App 版本兼容的主题；未声明 V2 协议返回空目录。packageUrl 可为相对路径。
- GET /api/client/player-themes/:id/versions/:version/download（同上查询参数）
  - 当前已发布兼容版本返回 302 至私有对象短效签名 URL（60 秒）；下架或历史版本返回统一错误。已经签发的 URL 在剩余有效期内仍可访问，已安装包保留离线使用。

## Admin（管理员鉴权）
基础路径 /api/admin/player-themes：
| 方法 | 子路径 | 参数 |
|---|---|---|
| GET | / | offset,limit |
| GET | /categories | 无 |
| PUT | /categories | id,label,enabled,sortOrder |
| DELETE | /categories/:id | 被引用时拒绝 |
| POST | /upload-token | fileName,fileSize；返回统一对象存储上传凭证 |
| POST | /complete | sessionId,categoryId（可选）；服务端回读并校验 ZIP，登记不可变版本 |
| GET | /:id/versions | offset,limit |
| PATCH | /:id | categoryId,sortOrder |
| PATCH | /:id/publish | enabled,version（上架/回滚时必填） |

上传使用项目已有七牛/R2 上传协议。临时私有对象不作为正式下载地址；校验后复制到独立私有正式对象，缩略图为公开对象。上传成功不自动发布；版本号必须递增，同版本仅接受内容 SHA-256 相同的幂等重试。历史版本保留，文件管理不可直接删除被主题引用的文件。

ZIP 根目录必须有 theme.json（schemaVersion=1），可包含安全图片、受限 SVG、presets/*.json；不含可执行脚本、外链或本机资源路径。压缩上限 12MiB、解压上限 24MiB、条目上限 128。客户端再次校验 SHA-256、长度、声明版本及兼容性。Admin 可视化搭配也生成同一 ZIP 协议；PM 自定义搭配可导出 ZIP。
