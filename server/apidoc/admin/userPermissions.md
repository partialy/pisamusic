# 用户权限管理

Admin 后台管理「用户中心 → 用户权限」模块接口，需要 Admin JWT，使用后台统一 AES-GCM 加密协议。

---

## 1. 读取全局下载权限与统计

- **请求方法**：`GET`
- **请求路径**：`/api/admin/user-permissions/global`

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "downloadDefaultEnabled": true,
    "stats": {
      "totalUsers": 120,
      "overrideCount": 3,
      "allowCount": 1,
      "denyCount": 2
    }
  },
  "success": true
}
```

---

## 2. 一键开启 / 关闭全员默认下载权限

- **请求方法**：`PUT`
- **请求路径**：`/api/admin/user-permissions/global`
- **请求体**：`{ "downloadDefaultEnabled": false }`
- **规则**：修改全局默认状态时**保留已有账号单独配置**；关闭后对所有音源（含网盘）生效并覆盖音源配置中的下载开关；未登录游客跟随全局默认状态。

---

## 3. 分页查询账号下载权限列表

- **请求方法**：`GET`
- **请求路径**：`/api/admin/user-permissions/users`
- **查询参数**：
  - `keyword`：可选，按用户名 / 邮箱 / 手机号 / 用户 ID 模糊搜索
  - `mode`：可选，`all | override | allow | deny | inherit`
  - `effective`：可选，`all | enabled | disabled`
  - `offset` / `limit`：统一分页参数
- **响应**：`{ list, total, offset, limit, hasMore }`，每项包含 `userId`、`username`、`email`、`phone`、`vipActive`、`vipLevel`、`downloadMode`、`effectiveDownloadEnabled`、`remark`、`updatedAt`。

---

## 4. 设置单个账号下载权限

- **请求方法**：`PUT`
- **请求路径**：`/api/admin/user-permissions/users/:userId`
- **请求体**：`{ "downloadMode": "inherit" | "allow" | "deny", "remark": "可选单行备注（<=120字符）" }`
- **规则**：设为 `inherit` 时清除单独覆盖并恢复跟随全局。

---

## 5. 批量设置账号下载权限

- **请求方法**：`PUT`
- **请求路径**：`/api/admin/user-permissions/users/batch`
- **请求体**：`{ "userIds": ["u1", "u2"], "downloadMode": "inherit" | "allow" | "deny", "remark": "" }`（1~500 条）
- **响应**：`{ updatedCount, skippedIds, global }`
