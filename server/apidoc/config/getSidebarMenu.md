# 获取侧栏动态菜单配置

用于客户端获取侧栏内置项显隐与覆盖配置、多区块横栏和宫格入口。Android 与桌面端的冷启动接口也会聚合下发。

- **请求方法**：`GET`
- **请求路径**：`/api/config/sidebar-menu`
- **需要鉴权**：无（默认走系统 AES-GCM 加密链路）

---

## 请求参数

### Query 参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- | :--- |
| `schemaVersion` | `number` | 否 | `1` | 协议版本号。传 `2` 返回完整 v2 结构；`< 2`（旧客户端）返回空配置壳防止解析异常 |

---

## 响应数据（`schemaVersion=2`）

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "schemaVersion": 2,
    "builtinItems": [
      {
        "key": "import_playlists",
        "enabled": true,
        "name": "",
        "iconType": "default",
        "iconValue": ""
      },
      {
        "key": "link_import",
        "enabled": true,
        "name": "",
        "iconType": "default",
        "iconValue": ""
      },
      {
        "key": "sleep_timer",
        "enabled": true,
        "name": "",
        "iconType": "default",
        "iconValue": ""
      },
      {
        "key": "theme",
        "enabled": true,
        "name": "",
        "iconType": "default",
        "iconValue": ""
      }
    ],
    "listSections": [
      {
        "id": "sec_1",
        "enabled": true,
        "sortOrder": 0,
        "title": "活动",
        "items": [
          {
            "id": "activity-1",
            "sortOrder": 0,
            "name": "活动中心",
            "iconType": "svg",
            "iconValue": "<svg viewBox=\"0 0 24 24\">...</svg>",
            "badgeType": "dot_once",
            "badgeRule": {
              "mode": "scheduled",
              "period": "daily",
              "startMinute": 480,
              "endMinute": 600
            },
            "subtitleText": "",
            "badgeVersion": 1,
            "openType": "web",
            "url": "https://example.com",
            "actionKey": ""
          }
        ]
      }
    ],
    "listSection": {
      "enabled": true,
      "title": "活动",
      "items": []
    },
    "gridSection": {
      "enabled": true,
      "position": "top",
      "columns": 3,
      "items": [
        {
          "id": "grid-1",
          "sortOrder": 0,
          "name": "发现音乐",
          "iconType": "preset",
          "iconValue": "play",
          "badgeType": "dot_always",
          "badgeRule": {
            "mode": "off",
            "period": "daily",
            "startMinute": 0,
            "endMinute": 0
          },
          "subtitleText": "",
          "badgeVersion": 1,
          "openType": "app_action",
          "url": "",
          "actionKey": "discover"
        }
      ]
    },
    "updatedAt": 1700000000000
  },
  "success": true
}
```

### 字段说明

- `builtinItems`：固定顺序 `import_playlists`（导入歌单）、`link_import`（链接导入）、`sleep_timer`（定时关闭）、`theme`（主题外观）；`name` 为空时客户端使用默认名称，`iconType` 支持 `default` | `none` | `image` | `svg` | `preset`。
- `listSections`：有序横栏区块列表；区块 `title` 非空时客户端显示分组小字标题，为空时显示顶部分割线。
- `iconType`：`none`（仅横栏）| `image`（HTTPS 图片 URL）| `svg`（`<svg>` 源码）| `preset`（预置图标 key）。
- `badgeType`：`none` | `text`（仅横栏）| `dot_once`（点击后本地消除）| `dot_always`（常驻红点）。
- `badgeVersion`：一次性红点版本号，客户端按 `id:badgeVersion` 记录消除状态。
- `badgeRule`：item 级定时红点规则（对象，横栏与宫格 item 均下发；缺省 `{ "mode": "off", "period": "daily", "startMinute": 0, "endMinute": 0 }`）。红点是侧栏自身能力，显隐由**该规则 + 当前周期 + 本周期是否已点击**决定，与入口承载的业务内容无关；服务端只存储、校验并透传，不计算红点是否显示。
  - `mode`：`off` | `always` | `scheduled`。`always` 恒显示且不受点击影响；`scheduled` 从周期起点开始显示，本周期内点击该入口即隐藏，进入下个周期自动重新显示，以此循环；`off`（或整字段缺失）回退旧 `badgeType`（`dot_always` / `dot_once` + `id:badgeVersion` 消除键）。
  - `period`：`hourly` | `daily` | `weekly` | `monthly`，仅 `mode = "scheduled"` 时生效；周期一律按 **UTC+8** 起算（每小时从整点、每天从零点、每周从周一零点、每月从 1 号零点）。
  - `startMinute` / `endMinute`：`number`，周期内分钟偏移，范围 `0..44640`。`startMinute` 为起始分钟（含）；`endMinute` 为结束分钟（不含），`0` 表示「到周期结束」。例如 `daily` 的 08:00–10:00 对应 `startMinute: 480` / `endMinute: 600`（响应示例中横栏 `activity-1` 即为该配置）。
  - 点击消除键：客户端本地记录 `${id}:${badgeVersion}:${period}:${周期起点时间戳}`（周期起点为 UTC+8 当前周期整点 / 0 点 / 周一 0 点 / 1 号 0 点对应的 epoch 毫秒）。跨周期后键自然失效，红点自动重现；写入时清理同一 item 的旧周期键，集合不增长。该键只表达红点自身的消除状态，不请求业务接口、不区分账号。
  - `schemaVersion` 仍为 `2`，不升版本；旧客户端忽略未知字段即可兼容，`mode = "off"` 时行为与旧版完全一致。
- `openType`：`web`（带顶栏网页）| `fullscreen_web`（全屏无顶栏网页）| `app_action`（打开 App 原生页面或功能）。
- `actionKey`：当 `openType = "app_action"` 时生效，支持：`discover`、`announcements`、`check_update`、`feedback`、`scan`、`settings`、`login`、`profile`、`about`、`share_app`、`data_management`、`download_settings`、`playback_settings`。
- `gridSection.position` 控制手机侧栏位置。`top` 为内置列表上方，`bottom` 为列表最下方。桌面端从顶栏打开。
- `gridSection.columns` 为每行列数，可选 `3` 或 `4`。字段缺省时使用三列。
