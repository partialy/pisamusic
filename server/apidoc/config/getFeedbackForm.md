# 获取反馈表单配置

公开读取反馈表单配置：可选类型（含专属提示）与描述、图片的数量/大小限制。配置由后台「反馈表单配置」维护，缺失或损坏时服务端回落默认值，客户端无需二次解析。

- **请求方法**：`GET`
- **请求路径**：`/api/config/feedback-form`
- **需要鉴权**：否
- **加密模式**：默认明文白名单（与 `GET /api/config/about` 同级，非强制明文）

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "types": [
      { "value": "bug", "label": "功能异常", "hint": "播放中断、崩溃、卡顿等问题，请尽量说明出现场景" },
      { "value": "suggestion", "label": "功能建议", "hint": "希望新增或改进的功能，欢迎描述使用场景" },
      { "value": "account", "label": "账号问题", "hint": "登录、同步、会员权限等账号相关问题" },
      { "value": "other", "label": "其他问题", "hint": "以上都不符合时选择，请尽量描述清楚" }
    ],
    "maxDescriptionLength": 500,
    "maxImageBytes": 5242880,
    "maxImages": 3
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `types` | `array` | 可选反馈类型，1-12 项 |
| `types[].value` | `string` | 提交时写入 `feedback_type` 的值 |
| `types[].label` | `string` | 展示文案 |
| `types[].hint` | `string` | 类型专属提示，空串表示不展示提示区域 |
| `maxDescriptionLength` | `number` | 描述字数上限（1-2000，默认 500） |
| `maxImageBytes` | `number` | 单张图片大小上限（1MB-20MB，默认 5MB） |
| `maxImages` | `number` | 图片数量上限（1-10，默认 3） |

### 停服响应

停服状态下返回 `403`，`code` 为 `-233`，`msg` 为停服原因。

### 客户端约定

- 进入反馈页时异步刷新，失败或超时使用内置默认值。
- 提交返回 `400` 且提示字数/图片限制时，强制刷新一次本接口后重试。
