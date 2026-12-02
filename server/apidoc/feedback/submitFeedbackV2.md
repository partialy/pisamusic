# 提交用户反馈（v2）

已更新的客户端使用[反馈图片直传及 v3 提交](../storage/overview.md#反馈)。v2 保留 multipart 协议，附件在请求中转发到对象存储。

登录用户提交问题反馈，表单字段与限制由后端配置 `feedback_form` 下发（`GET /api/config/feedback-form`）。支持描述、可选备注与最多 N 张截图（默认 3 张，JPEG / PNG / WebP，单张默认 ≤ 5MB）。

- **请求方法**：`POST`
- **请求路径**：`/api/feedback/v2`
- **请求类型**：`multipart/form-data`
- **需要鉴权**：是（强制 `Authorization: Bearer <UserToken>`，未登录返回 `401`；反馈归属固定为当前账号）
- **加密模式**：默认明文白名单；若管理员从白名单移除此路径，客户端需携带 `x-pm-random`（128 字符随机 hex）和 `x-pm-enc-ver: 1`，字段与图片仍按 multipart 上传；响应使用系统 AES-GCM 信封。

---

## 请求参数

### Headers

| 请求头 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `Authorization` | `string` | 是 | `Bearer <UserToken>` |
| `x-pm-device-token` | `string` | 否 | 设备上报返回的 `messageToken`；仅用于后台排查设备环境，不参与反馈归属 |

### Form Data (multipart/form-data)

| 表单字段名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `feedback_type` | `string` | 是 | 反馈类型，取值必须来自 `GET /api/config/feedback-form` 的 `types[].value` |
| `description` | `string` | 是 | 问题描述，长度 `1 - maxDescriptionLength`（默认 500 字） |
| `remark` | `string` | 否 | 备注，≤ 500 字；客户端占位文案「可选备注其他信息」 |
| `device` | `string` | 否 | 设备软硬件环境 JSON 字符串（品牌、型号、系统版本、应用版本等），仅用于排查 |
| `images` | `File[]` | 否 | 截图数组，数量 ≤ `maxImages`（默认 3），单张 ≤ `maxImageBytes`（默认 5MB），仅 JPEG / PNG / WebP |

> `contact` 字段已废弃：客户端不要再提交，服务端即使收到也会忽略。

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "提交成功",
  "data": {
    "id": "e4b1a134-8b6b-4e89-8d39-65231bfa2833",
    "createdAt": "2026-11-29T14:30:00.000Z"
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `string` | 服务端生成的反馈记录 UUID |
| `createdAt` | `string` | 提交时间 ISO 字符串 |

### 常见错误响应

- `400 请选择反馈类型`
- `400 无效的反馈类型`
- `400 问题描述长度应为 1-500 字`
- `400 备注长度不能超过 500 字`
- `400 仅支持 JPEG、PNG、WebP 图片`
- `400 单张图片不能超过 5MB`
- `400 最多上传 3 张图片`
- `401 账号登录已失效，请重新登录`

> 上面的字数与图片限制值均以服务端配置为准，错误文案会带实际配置值；客户端收到 `400` 后应强制刷新一次 `GET /api/config/feedback-form` 再重试。
