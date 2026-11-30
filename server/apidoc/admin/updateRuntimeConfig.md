# 批量修改运行时策略配置

## 接口说明
- **URL**: `/api/admin/runtime-config`
- **Method**: `PATCH`
- **鉴权**: 管理员 JWT (`Authorization: Bearer <adminToken>`)
- **加密**: 走管理后台统一加密通信协议

## 请求体
```json
{
  "changes": [
    {
      "key": "storage.releaseDownloadUrlTtlSeconds",
      "value": 600
    },
    {
      "key": "security.downloadRateLimitMaxRequests",
      "value": 10
    },
    {
      "key": "security.webMusicPlaybackRateLimitMaxRequests",
      "value": 10
    }
  ]
}
```

## 响应数据
```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "items": [...],
    "snapshot": {...}
  },
  "success": true
}
```

## 安全与写入边界
- 拦截 `adminVisible: false` 或带专属 `owner` 的配置项（需走各自专属管理接口）。
- 对 `sensitive: true` 的敏感密钥项采用 write-only sentinel：若提交脱敏掩码 `"******"` 则忽略不写库，避免掩码覆盖真实密钥。
- **独立敏感密钥写入接口**：`PUT /api/admin/runtime-config/secrets`（请求/响应结构同上），仅接受 `sensitive: true` 的非掩码明文新值，提交非敏感项或掩码返回 `400`。

## 错误说明
- `400`: 配置项不存在、属于专属维护模块、只读项、提交掩码或越界校验失败（整批原子回滚，不写入数据库及内存）。
