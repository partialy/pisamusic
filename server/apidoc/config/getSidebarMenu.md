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
| `schemaVersion` | `number` | 否 | `1` | 传 3 获取统一动作配置；低版本仅返回空配置，不下发旧动作结构。 |

---

## 响应数据（`schemaVersion=3`）

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "schemaVersion": 3,
    "builtinItems": [
      {
        "key": "import_playlists",
        "enabled": true,
        "name": "",
        "iconType": "default",
        "iconValue": ""
      },
      {
        "key": "firefly",
        "enabled": true,
        "name": "",
        "iconType": "default",
        "iconValue": ""
      },
      {
        "key": "kl_auto",
        "enabled": false,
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
            "action": { "default": "pm://action/open_url?mode=header&url=https%3A%2F%2Fexample.com" }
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
      "columns": 4,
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
          "action": { "default": "pm://action/open_page?page=discover" }
        }
      ]
    },
    "updatedAt": 1700000000000
  },
  "success": true
}
```

### 字段说明

- `builtinItems`：固定顺序 `import_playlists`（导入歌单）、`firefly`（萤火计划）、`kl_auto`（KLAUTO）、`link_import`（链接导入）、`sleep_timer`（定时关闭）、`theme`（主题外观）。`name` 为空时客户端使用默认名称，`iconType` 支持 `default` | `none` | `image` | `svg` | `preset`。新版双端仅在 `kl_auto.enabled` 为 `true` 时显示 KLAUTO 侧栏入口，配置缺失和本地模式均隐藏。
- `listSections`：有序横栏区块列表；区块 `title` 非空时客户端显示分组小字标题，为空时显示顶部分割线。
- `iconType`：`none`（仅横栏）| `image`（HTTPS 图片 URL）| `svg`（`<svg>` 源码）| `preset`（预置图标 key）。
- `badgeType`：`none` | `text`（仅横栏）| `dot_once`（点击后本地消除）| `dot_always`（常驻红点）。
- `badgeVersion`：一次性红点版本号，客户端按 `id:badgeVersion` 记录消除状态。
- `badgeRule`：item 级定时红点规则（对象，横栏与宫格 item 均下发；缺省 `{ "mode": "off", "period": "daily", "startMinute": 0, "endMinute": 0 }`）。红点是侧栏自身能力，显隐由**该规则 + 当前周期 + 本周期是否已点击**决定，与入口承载的业务内容无关；服务端只存储、校验并透传，不计算红点是否显示。
  - `mode`：`off` | `always` | `scheduled`。`always` 恒显示且不受点击影响；`scheduled` 从周期起点开始显示，本周期内点击该入口即隐藏，进入下个周期自动重新显示，以此循环；`off`（或整字段缺失）回退旧 `badgeType`（`dot_always` / `dot_once` + `id:badgeVersion` 消除键）。
  - `period`：`hourly` | `daily` | `weekly` | `monthly`，仅 `mode = "scheduled"` 时生效；周期一律按 **UTC+8** 起算（每小时从整点、每天从零点、每周从周一零点、每月从 1 号零点）。
  - `startMinute` / `endMinute`：`number`，周期内分钟偏移，范围 `0..44640`。`startMinute` 为起始分钟（含）；`endMinute` 为结束分钟（不含），`0` 表示「到周期结束」。例如 `daily` 的 08:00–10:00 对应 `startMinute: 480` / `endMinute: 600`（响应示例中横栏 `activity-1` 即为该配置）。
  - 点击消除键：客户端本地记录 `${id}:${badgeVersion}:${period}:${周期起点时间戳}`（周期起点为 UTC+8 当前周期整点 / 0 点 / 周一 0 点 / 1 号 0 点对应的 epoch 毫秒）。跨周期后键自然失效，红点自动重现；写入时清理同一 item 的旧周期键，集合不增长。该键只表达红点自身的消除状态，不请求业务接口、不区分账号。
- `action`：ActionBinding，`default` 必填；`overrides.android` 和 `overrides.desktop` 可选，优先使用当前平台覆盖，否则默认动作。动作 URI 使用 `pm://action/...`，无旧动作字段。
- `gridSection.position` 控制手机侧栏位置。`top` 为内置列表上方，`bottom` 为列表最下方。桌面端从顶栏打开。
- `gridSection.columns` 固定下发 `4`，表示每行最多四个入口。新版 Android 读取旧服务端配置时也按四列显示。

- 内置项、横栏及宫格新增可选 `iconColor`（`#RRGGBB`，空字符串或缺省为自动配色）；PM 使用设置首页昼夜色系，动态入口按 ID 稳定分配，SVG 显式颜色及图片原色保留。旧客户端可忽略新增字段，schemaVersion 仍为 3。
