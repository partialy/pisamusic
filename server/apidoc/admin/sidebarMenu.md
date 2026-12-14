# 侧栏菜单管理（Admin）

管理后台「运营与发布 → 侧栏菜单」配置接口，支持管理固定内置项（显隐、名称覆盖与自定义图标）、有序多区块横栏、宫格入口、图标配置和 App 原生功能跳转。

- **鉴权要求**：Admin JWT + 系统 AES-GCM 加密

## 接口列表

| 接口 | Method | 路径 | 说明 |
| :--- | :--- | :--- | :--- |
| 读取配置 | `GET` | `/api/admin/sidebar-menu` | 读取内置项、多区块横栏与宫格完整配置（含未启用项及 `iconUrl`） |
| 保存配置 | `PUT` | `/api/admin/sidebar-menu` | 全量校验并保存配置，同步更新 `file_records.referenced_by`（覆盖内置项、横栏及宫格图标） |
| 获取图标上传凭证 | `POST` | `/api/admin/sidebar-menu/icon/upload-token` | 传入 `{ fileName, fileSize, mimeType }`，返回七牛直传凭证 |
| 核验并登记图标 | `POST` | `/api/admin/sidebar-menu/icon/complete` | 传入 `{ key, bucket }`，核验后登记 `file_records(usage_type='sidebar-menu-icon')` |

`gridSection.columns` 固定保存并下发数字 `4`，同时作用于 PM 侧栏和 yixi 顶栏。旧管理端提交的 `3` 归一为 `4`，缺省时也使用四列。

横栏与宫格入口可分别按 item 配置 `badgeRule` 定时红点规则（`mode` / `period` / `startMinute` / `endMinute`），保存时会做全量校验；`scheduled` 表示周期起点显示、本周期点击后隐藏、下个周期自动重现，`always` 常显不消除。字段含义见 [GET /api/config/sidebar-menu](../config/getSidebarMenu.md)。

横栏与宫格使用 action: { default: pm://action/open_page?page=discover, overrides?: { android?: string, desktop?: string } }（URI 值均为字符串）。Server 严格校验所有分支，Admin 通过统一编辑器生成协议，无需手填；旧动作字段不再接受。

内置项包含 `firefly`（萤火计划）和 `kl_auto`（KLAUTO），支持显隐、名称和图标覆盖。`kl_auto` 缺省为关闭，管理员可显式启用双端侧栏入口。所有受控内置项、横栏与宫格可提交 `iconColor`（`#RRGGBB` 或空字符串），Server 校验并存入既有 JSON 配置，无需数据库迁移。
