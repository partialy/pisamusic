# 删除用户反馈记录及附件

删除指定的用户反馈记录，同步清理本地附件文件与回复图片的七牛对象（`file_records` 标记为 `deleted`）。删除是不可恢复的物理删除。

- **请求方法**：`DELETE`
- **请求路径**：`/api/admin/feedback/:id`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Path Parameters

| 参数名 | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 待删除的反馈 ID |

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "反馈已删除",
  "data": null,
  "success": true
}
```

### 清理范围

1. `feedback` 记录（`feedback_images` 外键级联删除）。
2. 用户上传的本地附件：`server/uploads/feedback/*`，文件缺失时忽略。
3. 回复图片：按 `reply_images` 中的 fileId 调用 `deleteManagedFileRecord`，删除七牛对象并把 `file_records.status` 置为 `deleted`；单个失败只记录日志，不阻断删除。

### 错误响应

- `400 无效的反馈 ID`
- `404 反馈不存在`
- `500 删除反馈失败`
