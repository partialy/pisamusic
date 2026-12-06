# 获取发现页配置

获取客户端发现页的嵌入页面 URL、更新时间戳以及新版原生发现页积木配置 `nativeLayout`。

- **请求方法**：`GET`
- **请求路径**：`/api/config/discover`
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
    "url": "https://pisamusic.partialy.cn/discover",
    "updatedAt": 1700000000000,
    "businessH5": false,
    "nativeLayout": {
      "schemaVersion": 1,
      "updatedAt": 1765000000000,
      "modules": [
        { "id": "checkin_quota", "enabled": true, "sortOrder": 0 },
        { "id": "notice_strip", "enabled": true, "sortOrder": 1 },
        { "id": "admin_banner", "enabled": true, "sortOrder": 2 },
        { "id": "listening_digest", "enabled": true, "sortOrder": 3 },
        { "id": "listen_together", "enabled": true, "sortOrder": 4 },
        { "id": "service_grid", "enabled": true, "sortOrder": 5 },
        { "id": "hot_keywords", "enabled": true, "sortOrder": 6 },
        { "id": "new_songs", "enabled": true, "sortOrder": 7 },
        { "id": "faq_quick", "enabled": true, "sortOrder": 8 }
      ],
      "notices": [
        {
          "id": "notice_default_1",
          "sourceAnnouncementId": null,
          "badge": "公告",
          "tone": "brand",
          "title": "发现页原生升级完成，支持双端统一下发与快捷入口",
          "action": { "default": "pm://action/open_page?page=announcements" }
        }
      ],
      "banner": {
        "autoPlay": true,
        "intervalMs": 4000,
        "items": [
          {
            "id": "banner_default_1",
            "capsule": "全新发现页",
            "title": "多音源同步体验已升级",
            "subtitle": "支持签到配额、听歌足迹、一起听与热门新歌速递",
            "bgType": "gradient",
            "bgGradient": "sky",
            "bgImageUrl": "",
            "bgImageFileId": null,
            "thumbUrl": "",
            "thumbFileId": null,
            "sortOrder": 0,
            "action": { "default": "pm://action/open_page?page=announcements" }
          }
        ]
      },
      "serviceEntries": [
        {
          "id": "entry_redeem",
          "title": "兑换码中心",
          "subtitle": "兑换 VIP 与下载次数",
          "tone": "amber",
          "icon": "ticket",
          "badgeRule": { "mode": "off", "period": "daily", "startMinute": 0, "endMinute": 0 },
          "badgeVersion": 1,
          "action": { "default": "pm://action/open_url?mode=no_header&title=%E5%85%91%E6%8D%A2%E7%A0%81%E4%B8%AD%E5%BF%83&url=https%3A%2F%2Fpisamusic.partialy.cn%2Fh5%2Fredeem" }
        }
      ],
      "faqs": [
        {
          "id": "faq_default_1",
          "sourceFaqId": null,
          "question": "为什么部分音源偶尔播放失败或降档？",
          "answer": "在线音源受上游波动与版权策略影响，建议优先选择稳定音源或重试切换。"
        }
      ],
      "faqMoreAction": {
        "default": "pm://action/open_url?mode=no_header&title=%E5%B8%B8%E8%A7%81%E9%97%AE%E9%A2%98&url=https%3A%2F%2Fpisamusic.partialy.cn%2Fh5%2Ffaq"
      }
    }
  },
  "success": true
}
```

### 响应字段说明

| 字段名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `url` | `string` | 发现页地址（兼容未升级旧客户端）。若为 `USE_LOCAL_FILE` 则旧端加载内置本地页面；若为完整 HTTP/HTTPS 链接则在 WebView 中加载 |
| `updatedAt` | `number` | 旧版 WebView 发现页配置更新时间戳 |
| `businessH5` | `boolean` | URL 的 origin 与 Admin 配置的业务域名一致，且路径为 `/h5` 或 `/h5/` 下时为 true |
| `nativeLayout` | `object` | 新版 PM / Yixi 双端共用的原生发现页积木配置（`schemaVersion: 1`），未持久化时下发内置默认骨架 |
| `nativeLayout.modules` | `array` | 9 个积木模块的显隐与排序（`checkin_quota`、`notice_strip`、`admin_banner`、`listening_digest`、`listen_together`、`service_grid`、`hot_keywords`、`new_songs`、`faq_quick`） |
| `nativeLayout.notices` | `array` | 官方公告条（0–2 条），每条含 `badge`、`tone`、`title`、`action`（`ActionBinding`） |
| `nativeLayout.banner` | `object` | 运营轮播配置（`autoPlay`、`intervalMs`、`items`），支持渐变与图片背景、可选小图与 `ActionBinding` |
| `nativeLayout.serviceEntries` | `array` | 服务与常用入口（启用 `service_grid` 时固定 4 项），含 `tone`、`icon`、`badgeRule`、`badgeVersion`、`action` |
| `nativeLayout.faqs` | `array` | 常见问题速览（1–3 条） |
| `nativeLayout.faqMoreAction` | `object \| null` | 「常见问题 · 全部 ›」点击动作（`ActionBinding` 或 `null`） |
