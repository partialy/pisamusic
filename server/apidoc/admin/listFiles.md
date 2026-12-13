# 分页查询统一文件登记记录

管理后台统一文件管理中心，查询登记在 `file_records` 表中的七牛和 R2 对象文件。

- **请求方法**：`GET`
- **请求路径**：`/api/admin/files`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Query Parameters

| 参数名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `status` | `string` | 否 | 状态筛选：`uploaded`（默认已上传生效）/ `pending`（待完成）/ `deleted`（已标记删除）/ `all`（全部） |
| `usageType` | `string` | 否 | 资产用途：`release-package`（安装包）/ `desktop-update`（PC自动更新）/ `app-share-icon`（App 分享图标）/ `playlist-cover`（用户歌单封面）/ `all`（全部） |
| `platform` | `string` | 否 | 平台筛选：`android` / `desktop` / `win32` |
| `version` | `string` | 否 | 版本号过滤 |
| `keyword` | `string` | 否 | 文件名或对象 Key 模糊搜索关键词 |
| `sort` | `string` | 否 | `size-asc` 或 `size-desc`，按字节数全局排序后分页。相同大小按创建时间和唯一标识排序，默认按创建时间倒序 |
| `offset` | `number` | 否 | 分页起始偏移量，默认 0 |
| `limit` | `number` | 否 | 每页条数，默认 20 |

---

## 响应数据

App 分享图标返回 `usageType="app-share-icon"`、`assetType="image"`。`referencedBy` 为字符串数组，当前正式图标包含「当前 App 分享图标」；上传未保存及更换后的旧图没有该引用。当前正式图标禁止删除，旧图可经文件管理删除并保留逻辑删除记录。

头像记录可返回 `avatarOwner: { id, name, current }`，Admin 可打开对应用户详情。当前系统默认头像标记 `defaultAvatar: true`。没有可核实用户的历史头像返回 `avatarOwner: null`。

## 批量删除与压缩替换

所有操作均需 Admin 鉴权。

| 方法与路径 | 请求和结果 |
| --- | --- |
| `POST /api/admin/files/batch-delete/preview` | `{ ids }`，最多 40 个 ID，返回 `items`，包含文件名、大小、可删除状态及受保护原因。 |
| `POST /api/admin/files/batch-delete` | `{ ids, confirm: true }`，删除前复核保护条件，返回逐项结果。当前发布、当前头像、仍受保护的引用和关联曲目的网盘资产等保留原状。 |
| `GET /api/admin/files/:id/compression/source` | 返回图片二进制。响应头提供 `X-Image-Source-Version`、`X-Image-Target-Type`（默认输出类型）、`X-Image-Target-Max-Bytes`、`X-Image-Target-Max-Edge` 和 `X-Image-Multiple-Frames`。 |
| `POST /api/admin/files/:id/compression/upload-token` | `{ version, fileSize, mimeType }`，验证源版本和输出参数，返回与原图同仓的上传会话。 |
| `POST /api/admin/files/:id/compression/complete` | `{ version, sessionId }`，验证实物后在事务内更新原文件记录及相关业务信息。原文件 ID 保持一致，备份记录 ID 为 `sessionId`。原图存储位置、版本或相关业务信息变化时重新预览。 |

各用途的已上传图片均可进入压缩，源图最大 32 MiB、长边不超过 16384px、总像素不超过 3200 万，并须可被浏览器解码。默认 WebP 质量 90%，可选 JPEG、质量 1–100 和长边上限。可能包含动画或多帧的图片需确认转为静态图。结果须比原图小并满足用途限额。原图登记为「压缩前原图」，可立即手动删除，旧对象存储直链随之失效。

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "list": [
      {
        "id": "f_desktop_150_exe",
        "usageType": "desktop-update",
        "assetType": "installer",
        "platform": "desktop",
        "arch": "x64",
        "version": "1.5.0",
        "provider": "qiniu",
        "bucket": "pisamusic-releases",
        "objectKey": "pisamusic/releases/desktop/1700000000000_PisaMusic-Setup-1.5.0.exe",
        "hash": "FvJ9...",
        "fileName": "PisaMusic-Setup-1.5.0.exe",
        "mimeType": "application/x-msdownload",
        "fileSize": 93532160,
        "status": "uploaded",
        "active": true,
        "referencedBy": ["发布记录 hist_1", "PC 自动更新 1.5.0"],
        "createdAt": 1700000000000,
        "updatedAt": 1700000000000,
        "deletedAt": null
      }
    ],
    "total": 1,
    "offset": 0,
    "limit": 20,
    "hasMore": false
  },
  "success": true
}
```

歌单封面使用 `usageType="playlist-cover"`、`assetType="image"`，token签发时即有pending对象账本；`referencedBy`展示歌单引用。删除必须无引用且超过七天保护，不能绕过共享资源生命周期；见[歌单封面说明](../playlistCovers/overview.md)。
