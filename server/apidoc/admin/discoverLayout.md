# 发现页原生配置管理（Admin）

管理后台「系统配置 → 发现页」原生积木编排与图片直传接口，面向 Pisa Music手机端与 Pisa Music桌面端统一下发页面骨架、公告条、运营轮播、服务入口与常见问题速览。

- **鉴权要求**：Admin JWT + 系统 AES-GCM 加密

## 接口列表

| 接口 | Method | 路径 | 说明 |
| :--- | :--- | :--- | :--- |
| 读取原生布局配置 | `GET` | `/api/admin/discover-layout` | 读取已保存配置（未配置时返回内置默认骨架），并解析 `bgImageFileId` / `thumbFileId` 对应的公开 HTTPS 图片地址 |
| 保存原生布局配置 | `PUT` | `/api/admin/discover-layout` | 全量校验并保存配置，同步更新 `file_records(usage_type='discover-image').referenced_by`，并对本次失去引用的旧图执行容错回收 |
| 获取发现页图片上传凭证 | `POST` | `/api/admin/discover-layout/image/upload-token` | 传入 `{ slot, fileName, fileSize, mimeType }`，签发七牛 / R2 直传凭证 |
| 核验并登记发现页图片 | `POST` | `/api/admin/discover-layout/image/complete` | 传入 `{ key, bucket, sessionId? }`，核验图片元数据后登记 `file_records(usage_type='discover-image')` |

---

## 图片直传参数说明

- `slot`：`"banner-bg" | "banner-thumb"`（默认 `"banner-bg"`），对象 Key 前缀为 `pisamusic/discover/{slot}/{uuid}.{ext}`。
- 图片限制：仅支持 `JPG / PNG / WebP`（扩展名与 MIME、真实文件头一致），单张 `<= 10MB`，宽高 `<= 8192px`，总像素 `<= 3200 万`。

## 校验规则

- `modules`：白名单 9 项（`checkin_quota`、`notice_strip`、`admin_banner`、`listening_digest`、`listen_together`、`service_grid`、`hot_keywords`、`new_songs`、`faq_quick`），缺失项读取时自动补齐并置 `enabled: false`。
- `notices`：0–2 条，`badge <= 12` 字，`title <= 120` 字，`tone` 为 `brand | amber | rose | sky | emerald | violet`，`action` 走 `ActionBinding` 校验。
- `banner`：0–8 项，`intervalMs` 范围 `2000–15000`；`bgType === "image"` 时要求有效 `bgImageFileId` 或无账密 HTTPS `bgImageUrl`；`bgType === "gradient"` 时 `bgGradient` 属于 `sky | violet | rose | emerald | amber`；`action` 走 `ActionBinding` 校验。
- `serviceEntries`：当 `service_grid` 开启时严格要求 4 项（移动端 2×2、桌面宽屏 4 列），`badgeRule` 复用侧栏定时红点校验，`action` 走 `ActionBinding` 校验。
- `faqs`：当 `faq_quick` 开启时要求 1–3 条，`question <= 120` 字，`answer <= 600` 字；`faqMoreAction` 可选 `ActionBinding | null`。
