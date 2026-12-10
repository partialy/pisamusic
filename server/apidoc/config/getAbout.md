# 获取关于软件信息

获取客户端关于页面展示的软件基本信息、官方站点、团队信息、版权声明，以及合并下发的联系方式（复用公告 v2 块模型）、服务协议与隐私政策。

> 原独立接口 `/api/config/agreement`、`/api/config/service-agreement`、`/api/config/privacy-policy` 继续保留供官网 Web 端及启动协议检查使用；Pisa Music手机端与 Pisa Music桌面端关于页统一消费本接口。

- **请求方法**：`GET`
- **请求路径**：`/api/config/about`
- **需要鉴权**：否
- **加密模式**：明文白名单路径

---

## 响应数据

### 成功响应

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "appName": "PisaMusic",
    "websiteLabel": "官方网站",
    "websiteUrl": "https://pisamusic.partialy.cn",
    "description": "简洁好用的跨平台多源音乐播放器",
    "team": "PisaMusic Team",
    "copyright": "Copyright © 2026 PisaMusic. All rights reserved.",
    "contact": {
      "schemaVersion": 2,
      "blocks": [
        { "type": "text", "text": "官方支持邮箱：", "bold": true },
        {
          "type": "highlight",
          "color": "primary",
          "text": "support@pisamusic.cn",
          "action": { "default": "pm://action/copy_text?text=support%40pisamusic.cn" }
        }
      ]
    },
    "agreement": {
      "title": "服务协议",
      "content": "纯文本协议正文（带换行）",
      "version": 1
    },
    "privacy": {
      "title": "隐私政策",
      "content": "纯文本政策正文（带换行）",
      "version": 1
    }
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `appName` | `string` | 应用软件名称 |
| `websiteLabel` | `string` | 官网跳转按钮文案 |
| `websiteUrl` | `string` | 官网网址 |
| `description` | `string` | 应用简介 |
| `team` | `string` | 团队或开发者署名 |
| `copyright` | `string` | 版权所有声明 |
| `contact` | `AnnouncementContent` | 联系方式结构化内容块（复用公告 `schemaVersion: 2`，支持文字加粗/颜色/换行、高亮复制块与图片块） |
| `agreement` | `{ title, content, version }` | 服务协议纯文本内容（保留换行） |
| `privacy` | `{ title, content, version }` | 隐私政策纯文本内容（保留换行） |
