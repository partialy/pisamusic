# 每日签到模块接口文档 (`/api/checkin` 与 `/api/admin/checkin`)

提供用户每日签到（北京时间 00:00 刷新）、7 天连签循环阶梯奖励（永久额外下载次数 / VIP 时长）、同设备防刷限制，以及后台规则配置、统计与流水查询。

---

## 一、客户端接口（需端到端加密）

### 1. 查询当前签到状态与 7 天奖励预览

- **请求**：`GET /api/checkin/status`
- **鉴权**：可选 User Token（`Authorization: Bearer <UserToken>`）
- **响应 `data`**：
  ```json
  {
    "enabled": true,
    "serverDay": "2026-11-27",
    "monthKey": "2026-11",
    "rulesNote": "每日签到可领取永久额外下载次数...",
    "rewards": [
      { "day": 1, "rewardType": "extra_quota", "extraQuota": 2, "vipDays": 0, "vipLevel": 1, "label": "2 次下载" }
    ],
    "isLoggedIn": true,
    "checkedInToday": false,
    "currentStreak": 2,
    "completedCycleDays": 2,
    "nextCycleDay": 3,
    "totalDays": 5,
    "extraRemaining": 15,
    "todayReward": { "day": 3, "rewardType": "extra_quota", "extraQuota": 3, "vipDays": 0, "vipLevel": 1, "label": "3 次下载" },
    "monthLogs": [],
    "recentLogs": []
  }
  ```

### 2. 执行今日签到

- **请求**：`POST /api/checkin`
- **鉴权**：必需 User Token + 必需设备凭证 `x-pm-device-token`（IP 限流 60 秒 20 次）
- **请求体**：`{}`
- **错误码**：
  - `401`：未登录或设备身份无效
  - `403`：签到活动未开放
  - `409`：今日已完成签到
  - `429`：当前设备今日签到账号数已达上限或请求过于频繁

### 3. 分页查询个人签到历史

- **请求**：`GET /api/checkin/history?offset=0&limit=20`
- **鉴权**：必需 User Token
- **响应 `data`**：统一分页结构 `{ list, total, offset, limit, hasMore }`

---

## 二、管理后台接口（需 Admin JWT + 加密）

| 接口 | Method | 说明 |
| :--- | :--- | :--- |
| `/api/admin/checkin/config` | `GET` | 读取签到开关、同设备每日限签账号数、规则说明与第 1~7 天阶梯奖励 |
| `/api/admin/checkin/config` | `PUT` | 保存并校验签到规则与第 1~7 天奖励配置 |
| `/api/admin/checkin/stats` | `GET` | 获取今日签到人数、近 7 天签到人次、累计签到人次、累计发放次数与 VIP 天数 |
| `/api/admin/checkin/logs` | `GET` | 统一分页查询签到流水（支持 `offset`、`limit`、`keyword`、`day`、`rewardType`） |
