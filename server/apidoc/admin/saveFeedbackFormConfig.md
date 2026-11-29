# 保存反馈表单配置

整体覆盖保存反馈表单配置（类型列表 + 三项限制），保存成功后立即对客户端 `GET /api/config/feedback-form` 生效。

- **请求方法**：`PUT`
- **请求路径**：`/api/admin/feedback-form`
- **请求类型**：`application/json`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

| 字段名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `types` | `array` | 是 | 1-12 项，`value` 不可重复 |
| `types[].value` | `string` | 是 | `^[a-z][a-z0-9_-]{0,31}$` |
| `types[].label` | `string` | 是 | 1-20 字 |
| `types[].hint` | `string` | 否 | 0-100 字，可为空串 |
| `maxDescriptionLength` | `number` | 是 | 整数 1-2000 |
| `maxImageBytes` | `number` | 是 | 整数 1048576-20971520（1MB-20MB） |
| `maxImages` | `number` | 是 | 整数 1-10 |

任一项非法即整体返回 `400`，不做静默回落；读取侧才使用默认值兜底。

### 请求示例

```json
{
  "types": [
    { "value": "bug", "label": "功能异常", "hint": "请说明出现场景" },
    { "value": "suggestion", "label": "功能建议", "hint": "" }
  ],
  "maxDescriptionLength": 800,
  "maxImageBytes": 5242880,
  "maxImages": 5
}
```

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "反馈表单配置已保存",
  "data": {
    "types": [
      { "value": "bug", "label": "功能异常", "hint": "请说明出现场景" },
      { "value": "suggestion", "label": "功能建议", "hint": "" }
    ],
    "maxDescriptionLength": 800,
    "maxImageBytes": 5242880,
    "maxImages": 5
  },
  "success": true
}
```

### 常见错误响应

- `400 反馈表单配置格式无效`
- `400 反馈类型需为 1-12 项，value 仅允许小写字母开头的小写字母数字与 -_，label 1-20 字，hint 不超过 100 字且不可重复`
- `400 描述字数上限必须是 1 到 2000 之间的整数`
- `400 单张图片大小上限必须是 1048576 到 20971520 之间的整数`
- `400 图片数量上限必须是 1 到 10 之间的整数`

---

## 注意

- 从 `types` 中移除某个类型不影响历史记录：后台列表与客户端记录页对未知类型回落显示原始 `value`。
- 配置存于 `dynamic_configs` 的 `feedback_form`（`type=string`，内容为 JSON），会同时出现在通用动态配置列表中；直接编辑原始 JSON 的风险由服务端容错读取兜底。
