# 获取仪表盘聚合数据

管理后台首页仪表盘数据接口，返回 7、30 或 90 天的时间序列与聚合统计（包含注册增长、设备与账号日活、官网 UV/PV 与安装包下载趋势、待办与运维健康、音源凭据池状态、今日分音源取链缓存命中率、App 内歌曲下载趋势及平台版本分布）。接口严格执行隐私脱敏，仅返回聚合汇总与零填充日序列，严禁返回单条 IP、访客 hash 或明细 User-Agent。

- **请求方法**：`GET`
- **请求路径**：`/api/admin/dashboard`
- **需要鉴权**：是（`Authorization: Bearer <AdminToken>`）
- **加密模式**：端到端加密

---

## 请求参数

### Query Parameters

| 参数名 | 类型 | 必填 | 说明与限制 |
| :--- | :--- | :--- | :--- |
| `days` | `number` | 否 | 统计时间跨度天数，仅支持 `7`、`30`（默认）、`90` |

---

## 响应数据

### 字段口径说明

- **时区**：全部自然日均按 `Asia/Shanghai`（UTC+8）切分。
- **用户活跃（`activeUsers*`）**：来源于 Schema V44 新增的 `user_daily_activity` 表，在用户注册、登录、冷启动静默刷新与 Token 刷新时按自然日去重登记，遵循 `ANALYTICS_RETENTION_DAYS` 保留策略；上线前历史日期自动补 `0`。
- **周期汇总（`*Range`）**：跟随 `days`（7 / 30 / 90）；`activeDevicesRange` 与 `activeUsersRange` 为周期内去重数。
- **待办与运维健康**：`pendingFeedback`、`pendingFaultReports`、`pendingCloudMusic`、`pendingQaQuestions`、`pendingCredentialSubmissions`、`crashes24h`（近 24h `app_crash`）、`failedScheduledTasks` / `totalScheduledTasks`、`todayCheckins`、`onlineListenRooms` / `onlineListenPeople`、`activeVipUsers`、`contributorCount`，不受 `days` 影响。
- **音乐业务**：`musicLinkBySource` 返回北京时间今日各音源取链请求量、命中数与命中率（查询前刷新内存小时统计缓冲）；`daily[].songDownloads` 与 `songDownloads*` 统计 App 内歌曲下载量，与官网安装包下载（`downloads*`）区分。

### 成功响应示例

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "rangeDays": 30,
    "timezone": "Asia/Shanghai",
    "generatedAt": 1797217200000,
    "summary": {
      "totalUsers": 12840,
      "newUsersToday": 32,
      "newUsersYesterday": 28,
      "newUsers7d": 210,
      "loggedInUsers7d": 3420,
      "totalDevices": 18620,
      "androidDevices": 12848,
      "desktopDevices": 5772,
      "newAndroidDevicesToday": 36,
      "newDesktopDevicesToday": 14,
      "newDevicesToday": 50,
      "newAndroidDevicesYesterday": 31,
      "newDesktopDevicesYesterday": 12,
      "newDevicesYesterday": 43,
      "activeAndroidDevicesToday": 520,
      "activeDesktopDevicesToday": 215,
      "activeDevicesToday": 735,
      "activeUsersToday": 448,
      "activeAndroidDevicesYesterday": 498,
      "activeDesktopDevicesYesterday": 204,
      "activeDevicesYesterday": 702,
      "activeUsersYesterday": 421,
      "activeDevices7d": 1820,
      "activeDevicesRange": 3560,
      "activeUsersRange": 2180,
      "siteVisitsToday": 380,
      "siteVisitsYesterday": 342,
      "siteVisits7d": 2480,
      "siteVisitsRange": 10640,
      "sitePageViewsToday": 960,
      "sitePageViewsYesterday": 880,
      "sitePageViewsRange": 27420,
      "androidDownloadsToday": 96,
      "desktopDownloadsToday": 42,
      "downloadsToday": 138,
      "androidDownloadsYesterday": 88,
      "desktopDownloadsYesterday": 36,
      "downloadsYesterday": 124,
      "downloads7d": 890,
      "downloadsRange": 3820,
      "downloadConversion7d": 35.9,
      "downloadConversionRange": 35.9,
      "pendingFeedback": 2,
      "pendingFaultReports": 1,
      "pendingCloudMusic": 3,
      "pendingQaQuestions": 5,
      "pendingCredentialSubmissions": 4,
      "crashes24h": 2,
      "failedScheduledTasks": 0,
      "totalScheduledTasks": 12,
      "todayCheckins": 318,
      "onlineListenRooms": 6,
      "onlineListenPeople": 15,
      "activeVipUsers": 1426,
      "contributorCount": 38,
      "validShares": 612,
      "shareAccesses": 9420,
      "syncedLibraryItems": 482100,
      "uploadedFiles": 1842,
      "uploadedFileBytes": 45956150067,
      "songDownloadsToday": 1420,
      "songDownloadsYesterday": 1310,
      "songDownloadsRange": 39840,
      "musicLinkRequestsToday": 146800,
      "musicLinkHitsToday": 117920,
      "musicLinkHitRateToday": 80.3
    },
    "daily": [
      {
        "date": "2026-12-14",
        "newUsers": 32,
        "totalUsers": 12840,
        "newAndroidDevices": 36,
        "newDesktopDevices": 14,
        "totalDevices": 18620,
        "activeAndroidDevices": 520,
        "activeDesktopDevices": 215,
        "activeUsers": 448,
        "siteVisits": 380,
        "sitePageViews": 960,
        "androidDownloads": 96,
        "desktopDownloads": 42,
        "songDownloads": 1420
      }
    ],
    "distributions": {
      "devicePlatforms": [
        { "name": "Android", "value": 12848 },
        { "name": "PC", "value": 5772 }
      ],
      "androidVersions": [
        { "name": "v2.4.1", "value": 5420 }
      ],
      "desktopVersions": [
        { "name": "v1.9.2", "value": 2710 }
      ],
      "downloadsByPlatform": [
        { "name": "Android", "value": 2640 },
        { "name": "PC", "value": 1180 }
      ]
    },
    "credentialPool": [
      { "source": "kg-lite", "healthy": 8, "enabled": 8, "invalid": 0, "total": 8 },
      { "source": "wy", "healthy": 4, "enabled": 6, "invalid": 2, "total": 6 }
    ],
    "musicLinkBySource": [
      { "source": "kg-lite", "requests": 48210, "hits": 41653, "hitRate": 86.4 },
      { "source": "wy", "requests": 35640, "hits": 27870, "hitRate": 78.2 }
    ]
  },
  "success": true
}
```
