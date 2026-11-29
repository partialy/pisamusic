# 读取反馈表单配置（管理端）

读取当前生效的反馈表单配置，保存时返回归一化结果，与公开接口 `GET /api/config/feedback-form` 同源（`dynamic_configs` 的 `feedback_form` 键）。

- **请求方法**：`GET`
- **请求路径**：`/api/admin/feedback-form`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "types": [
      { "value": "bug", "label": "功能异常", "hint": "播放中断、崩溃、卡顿等问题，请尽量说明出现场景" }
    ],
    "maxDescriptionLength": 500,
    "maxImageBytes": 5242880,
    "maxImages": 3
  },
  "success": true
}
```

字段含义同 [getFeedbackForm](../config/getFeedbackForm.md)。配置缺失或 JSON 损坏时返回默认值，不会报错。
