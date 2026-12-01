# 创建公告

在管理后台新增一条系统公告。

- **请求方法**：`POST`
- **请求路径**：`/api/admin/announcements`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Request Headers

| Header | 类型 | 必填 | 说明 |
| :--- | :--- | :--- | :--- |
| `Authorization` | `string` | 是 | 格式为 `Bearer <admin_token>` |

### Request Body (JSON)

| 字段名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `id` | `string` | 是 | 公告唯一 ID（最多 120 字符） |
| `content` | `object` | 是 | 结构化公告内容，最多 100 个内容块、文字最多 50000 字符，不接受 HTML |
| `time` | `string` | 是 | 发布时间显示文本（如 "2026-08-25"） |
| `publisher` | `string` | 是 | 发布者名称（如 "管理员"） |
| `enabled` | `boolean` | 否 | 是否允许客户端拉取，默认 `true`；停用不会删除公告或已读回执 |
| `confirmText` | `string` | 是 | 客户端弹窗确认按钮文案（如 "确定"） |
| `showEveryTime` | `boolean` | 否 | 是否每次启动均弹窗 |
| `showGotoButton` | `boolean` | 否 | 是否显示外链跳转按钮 |
| `gotoAction` | `object / null` | 否 | ActionBinding；启用前往按钮时必填 |

### 请求示例

```json
{
  "id": "anno_202608",
  "content": {
    "schemaVersion": 2,
    "blocks": [
      { "type": "text", "text": "全新版本上线，欢迎体验！", "bold": true },
      { "type": "image", "fileId": "file_announcement_image", "alt": "版本截图" },
      {
        "type": "highlight",
        "color": "#0284c7",
        "text": "复制邀请码",
        "actionLabel": "复制",
        "action": { "default": "pm://action/copy_text?text=PISA2026" }
      }
    ]
  },
  "time": "2026-08-27",
  "publisher": "PisaMusic",
  "enabled": true,
  "confirmText": "我知道了",
  "showEveryTime": false,
  "showGotoButton": false,
  "announcementVersion": 3,
  "gotoAction": null
}
```

### `content` 结构

```json
{
  "schemaVersion": 2,
  "blocks": [
    { "type": "text", "text": "支持换行的纯文字" },
    { "type": "image", "fileId": "file_xxx", "alt": "图片说明" },
    {
      "type": "highlight",
      "color": "info",
      "text": "高亮内容",
      "action": null
    }
  ]
}
```

文字支持 `bold: true` 加粗。高亮颜色支持快捷值 `neutral`、`primary`、`info`、`success`、`warning`、`danger`，也支持 `#RGB`、`#RRGGBB` 或 `#RRGGBBAA` 十六进制颜色。动作使用 ActionBinding，default 为 pm://action/...，overrides 支持 android 和 desktop，actionLabel 独立于执行参数。无动作时为 null。内容按数组顺序连续排版，文字中的 `\n` 换行，图片自动独占一行。

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "公告已保存",
  "data": [
    /* 保存后的完整公告列表数组 */
  ],
  "success": true
}
```

## V3 投放与内容

支持平台、版本规则、等待秒数和前往动作，详见[公告字段](../config/getAnnouncements.md)。当前版本规则保存时根据对应平台的发布配置生成快照。编辑时回传已有快照可保留目标，提交仅含 mode 的当前版本规则可重新获取目标。
新建及已迁移公告统一为 V3（内容 Schema v2）；不接收旧动作字段。
