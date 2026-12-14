# Pisa Music

简体中文 | [English](./README.en.md)

一款面向学习与技术交流的跨平台多三方音源音乐生态项目，涵盖 **Android 客户端**、**Electron 桌面端**、**Node.js 后端服务**、**Web 管理后台**、**内嵌业务 H5** 与 **静态官网**，提供从多三方音源检索、无损播放与软件 DSP 音效、实时一起听到多端云同步、运营配置与集群运维的完整闭环能力。

---

## 模块总览

| 模块 | 目录 | 说明 |
| :--- | :--- | :--- |
| **Android 端** | `pm/` | 原生 Kotlin 应用，支持经典与焕新双轨界面、Media3 播放内核、软件 DSP 音效、Canvas/Lottie 播放器主题工坊、状态栏/车载蓝牙歌词与 NFC 音乐贴纸 |
| **桌面端** | `yixi/` | Electron + Vue 3 跨平台桌面应用，支持桌面悬浮歌词、软件 DSP 音效、独立音频分析实验室、本地曲库管理与自动更新 |
| **后端服务** | `server/src/` | Node.js + TypeScript 服务端，支持 SQLite / MySQL 5.7 双引擎、可选 Redis 热点缓存、Socket.IO 实时同步、端到端加密通信、多三方音源代理与主从节点分离部署 |
| **管理后台** | `server/admin/` | React 18 + Ant Design 控制台，内置数据仪表盘、三方音源与凭据池治理、内容运营、文件存储迁移、客户端诊断日志与数据库 Schema 校验 |
| **内嵌 H5 与官网** | `server/app-h5/`、`server/frontend-html/` | 客户端内嵌业务 H5（签到、配额、兑换、音质说明等）与纯静态官网展示/下载页 |
| **共享协议** | `shared/pm-action/` | 跨端统一动作路由与元数据校验协议 |

---

## 核心特性

### 1. 多三方音源聚合与播放引擎
- **聚合检索与发现**：支持多三方音源歌曲/歌单/歌手聚合搜索、输入联想、热搜榜单与跨三方音源歌手主页、专辑详情浏览。
- **智能换源与音质策略**：支持多档位音质选择与动态音质目录查询；主三方音源不可用时可按策略自动切换候选三方音源播放/下载，并支持在播放页一键回源。
- **高可靠播放内核**：Android 端基于 Media3 深度定制全速音频预缓存、断点恢复与物理缓存优先复播；桌面端支持后台整首补齐与无源自动下一曲保护。
- **队列与播控增强**：支持主队列拖拽排序、独立插播队列、最近 100 组本地历史队列一键恢复，以及 0.5–1.5x 无级变速与 ±5 半音独立变调。
- **软件 DSP 音效 V2**：内置 10 段参数均衡器（PEQ A/B/C 对比）、高低通滤波、音色增强、立体声场扩展、六种算法环境混响、动态响度与防削波保护，支持自定义预设与原声实时切换。

### 2. 歌词体系与视觉表现
- **多轨动态歌词**：支持逐字/逐行歌词、翻译与音译三轨展示、弹簧错峰滚动与长间奏三点提示灯；支持在线与本地曲目跨三方音源手动或批量匹配歌词与封面。
- **多场景歌词延伸**：Android 端提供原生状态栏特效歌词与车载蓝牙 AVRCP 歌词；桌面端提供独立可定制桌面悬浮歌词窗口。
- **沉浸式主题与动效**：支持浅色 / 深色 / 跟随系统外观；Android 端内置可实时预览的播放器主题中心与自定义工坊（支持在线主题包下载与 ZIP 导出）；桌面端内置基于 AudioWorklet 的独立音频分析实验室。

### 3. 实时一起听与社区互动
- **一起听房间**：基于 Socket.IO 长连接，支持自定义房名、4–8 位房号、2–8 人容量、房主/成员播控权限切换与毫秒级切歌/进度同步，提供邀请码、链接与二维码快捷分享。
- **评论与分享**：支持多三方音源歌曲热评、最新评论与楼中楼分页浏览（兼容图文与语音评论）；支持单曲与歌单扫码分享。
- **硬件联动（Android）**：支持 NFC 音乐贴纸读写与系统唤起直达全屏播放。

### 4. 本地曲库、云盘与下载管理
- **本地曲库管理**：支持媒体库与目录授权扫描、歌曲/歌手/专辑/文件夹多维浏览、本地库备份与增量恢复、批量词图匹配。
- **云盘与共享曲库**：支持三方音源个人云盘浏览与播放，以及平台共享云盘音乐上传、投稿审核与私有签名分发。
- **下载与配额体系**：支持音质预检、并发下载任务队列、账号/设备双主体配额与永久额外次数流水，以及自动嵌入音频封面、标签与歌词。

### 5. 账号同步与运营闭环
- **多端增量云同步**：收藏歌曲、收藏歌单、自建歌单与听歌足迹支持基于版本游标与墓碑机制的多端双向同步。
- **完整用户运营体系**：支持邮箱/手机号验证注册登录、登录名与昵称分离、原生发现页积木编排、每日签到阶梯奖励、兑换码中心、原生常见问题（FAQ）与用户提问讨论、意见反馈双向回复提醒。
- **全链路诊断与治理**：客户端内置独立诊断日志库与崩溃留存机制，支持后台策略下发与 Trace 链路排查；支持三方音源托管凭据池、定时巡检刷新与贡献激励计划。

### 6. 管理后台与工程运维
- **实时数据仪表盘**：三行主题一体化大卡（注册增长、设备与账号日活、官网访客与安装包下载）配数字跑动动画，联动待办告警、三方音源凭据池健康度、今日取链缓存命中率与歌曲下载趋势。
- **双库与存储运维**：内置 SQLite ↔ MySQL 5.7 独立部署、全量数据迁移、备份恢复与 Schema 版本结构校验；支持七牛云与 Cloudflare R2 对象存储按用途分流、双向平滑迁移及图片批量压缩。
- **高可用与文档**：支持主机/从机多节点取链分离部署、Redis 热点缓存、定时任务调度与内置在线接口文档中心。

---

## 项目结构

```text
pisamusic/
├── pm/                              # Android 客户端 (Kotlin)
│   ├── app/src/main/java/cn/partialy/pm/
│   │   ├── activity/                # 页面入口与设置/专题页
│   │   ├── bluetoothlyric/          # 车载蓝牙歌词
│   │   ├── di/                      # Hilt 依赖注入
│   │   ├── download/                # 下载队列、存储与配额
│   │   ├── localmedia/              # 本地曲库与批量词图匹配
│   │   ├── logging/                 # 独立诊断日志与上报
│   │   ├── lyric/                   # 歌词解析、匹配与缓存
│   │   ├── network/                 # 网关通信与多三方音源适配
│   │   ├── nfc/                     # NFC 音乐贴纸读写
│   │   ├── player/                  # Media3 播放引擎、DSP 与换源
│   │   ├── statusbarlyric/          # 状态栏歌词渲染
│   │   ├── sync/                    # 曲库多端增量同步
│   │   └── ui/                      # 首页、发现页、播放页与主题工坊
│   └── build.gradle.kts
├── yixi/                            # 桌面端 (Electron + Vue 3)
│   ├── electron/                    # Electron 主进程、IPC、数据库与三方音源服务
│   ├── src/                         # Vue 3 渲染进程、DSP、音频分析与页面视图
│   └── web/                         # 桌面悬浮歌词独立窗口
├── server/                          # 后端与 Web 端工作区
│   ├── src/                         # Node.js + TypeScript 服务端（路由、服务、双库 Schema、实时通信）
│   ├── admin/                       # React 管理后台源码
│   ├── app-h5/                      # 客户端内嵌业务 H5 源码
│   ├── frontend-html/               # 纯静态官方首页与下载页
│   ├── apidoc/                      # 模块化服务端接口文档
│   └── scripts/                     # 数据库校验、配置守卫与运维脚本
└── shared/
    └── pm-action/                   # 跨端统一动作协议 Schema
```

---

## 技术栈

| 端 | 核心技术栈 |
| :--- | :--- |
| **Android (`pm/`)** | Kotlin、Jetpack（ViewModel / Lifecycle / WorkManager / Navigation）、ViewBinding + Jetpack Compose、Hilt、Media3 (ExoPlayer)、OkHttp + Retrofit、Socket.IO、Coil / Glide、Lottie、SQLite |
| **桌面端 (`yixi/`)** | Electron 37、Vue 3、TypeScript、Vite (`electron-vite`)、Pinia、Naive UI、Tailwind CSS、Howler.js、Web Audio / AudioWorklet、PixiJS、Socket.IO、Vitest |
| **后端 (`server/`)** | Node.js (≥ 22.16.0)、TypeScript、Express 5、Socket.IO、`node:sqlite` + MySQL 5.7 (`mysql2`)、Redis、AES-GCM 端到端加密、七牛云 / Cloudflare R2 |
| **管理后台 (`server/admin/`)** | React 18、TypeScript、Ant Design 5、React Router 7、Recharts、Tailwind CSS、Vite |
| **内嵌 H5 (`server/app-h5/`)** | React 19、TypeScript、HeroUI v3、Tailwind CSS v4、Vite |

---

## 环境要求与构建运行

### 环境依赖
- **Node.js**：`>= 22.16.0`（推荐配合 `pnpm`）
- **Android**：JDK 11、Android Studio、Android SDK 36（`minSdk 29`）
- **数据库**：默认内置 SQLite（零配置启动）；生产可选 MySQL 5.7 与 Redis

### 1. 后端、管理后台与内嵌 H5

```bash
# 安装依赖（Server / Admin / H5）
pnpm --dir server install
pnpm --dir server/admin install
pnpm --dir server/app-h5 install

# 配置环境变量（按需编辑数据库、对象存储与密钥等）
cp server/.env.example server/.env

# 同时启动 Server (53380)、Admin (5173/partialy/) 与 H5 (5174/h5/)
pnpm --dir server dev-all

# 生产发布全量构建（输出至 server/dist、server/web-admin、server/web-h5）
pnpm --dir server build:release

# 启动生产服务
pnpm --dir server start
```

### 2. 桌面端 (`yixi/`)

```bash
cd yixi
pnpm install

# 开发模式
pnpm dev

# 类型检查与构建
pnpm build:t

# 打包 Windows 安装包
pnpm build:win
```

### 3. Android 客户端 (`pm/`)

```bash
cd pm

# 构建调试包
./gradlew assembleDebug

# 构建发布包（需通过环境变量提供签名配置）
./gradlew assembleRelease
```

---

## 架构与文档说明

- 服务端模块接口文档位于 `server/apidoc/`（索引见 `server/apidoc/index.md`），启动管理后台后也可在「接口文档」页面在线检索。
- 系统采用插件化多三方音源聚合与路由架构，按统一模型封装检索、播放、歌词、评论、歌单与下载能力，便于学习交流与扩展验证。

---

## 免责声明与许可证

本项目仅供个人学习、技术研究与架构交流使用。项目本身不存储或提供受版权保护的第三方音频内容，所有三方音源能力均依赖外部接口或用户自行配置。请尊重各三方音源平台的服务条款与知识产权，切勿将本项目用于任何商业或侵权用途。
