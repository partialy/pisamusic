# GitHub Actions 流水线说明

本目录承载 monorepo 的 CI/CD 流水线，按模块路径或 Tag 命名隔离触发条件，避免跨端相互误触发。

---

## 一、Server 自动部署（`deploy-server.yml`）

- **触发条件**：推送至 `main` 分支且改动命中 `server/**`（或部署脚本自身），或手动执行 `workflow_dispatch`。
- **构建产物**：
  - `server/dist/`（基于 `server/tsconfig.build.json`，排除 `*.spec.ts` / `*.case.ts` / `*.test.ts`）
  - `server/web-admin/`（Admin 管理后台）
  - `server/web-h5/`（客户端内嵌业务页面和页面清单）
  - `server/frontend-html/`（静态官网）
  - `server/static/`、`server/discover/`、`package.json`、`pnpm-lock.yaml`、`.env.example`
- **服务器部署拓扑（`/www/wwwroot/node/pm-server`）**：
  - 后端服务与静态站均位于 `/www/wwwroot/node/pm-server`：
    - 后端运行目录：`/www/wwwroot/node/pm-server`（宝塔 Node 脚本 `/www/server/nodejs/vhost/scripts/pm_server.sh`）
    - Admin 后台：`pm.hs.partialy.cn` -> `/www/wwwroot/node/pm-server/web-admin`
    - 官网：`pisamusic.partialy.cn` -> `/www/wwwroot/node/pm-server/frontend-html`
  - 部署脚本 `deploy/deploy-server.sh` 自动保护 `.env`、`data/`、`uploads/`、`.user.ini`、`.well-known/`，保留近 3 版产物快照并在健康检查失败时自动回滚。
  - 数据库备份通过宝塔计划任务独立执行，流水线解包后直接进入发布流程。
  - 本地运行 `pnpm verify:rules`，核对两套工作流的发布包输入及生产构建的测试排除规则。

### 需配置的 GitHub Secrets（Environment: `ali-deploy`）

在 GitHub 仓库的 `Settings → Environments → ali-deploy`（`deploy-server.yml` 通过 `environment: ali-deploy` 绑定）中配置以下 Secrets：

| Secret 名称 | 说明 | 示例 / 当前值参考 |
| --- | --- | --- |
| `SERVER_HOST` | 目标服务器 IP 或域名 | `114.55.15.1` |
| `SERVER_PORT` | SSH 端口 | `52022` |
| `SERVER_USER` | SSH 登录用户 | `root` |
| `SSH_PRIVATE_KEY` | Ed25519/RSA 私钥全文（建议单独生成部署密钥并写入服务器 `~/.ssh/authorized_keys`） | `-----BEGIN OPENSSH PRIVATE KEY----- ...` |

---

## 二、Android APK 打包（`build-android.yml`）

- **触发条件**：推送 `android-v*` Tag，或在 Actions 手动运行 `Build Android APK`。手动运行时可选择待打包的分支；流水线从该提交的 `pm/app/build.gradle.kts` 读取 `versionName` 和 `versionCode`，自动生成对应 Tag（例如 `android-v3.7.0`）。
- **打包环境**：`ubuntu-latest`、JDK 17。流水线从 Google 官方仓库下载并校验 Command-Line Tools 19.0，在独立 SDK 目录安装 Android SDK 37.2 和 Build Tools 37.0.0。使用 Gradle Wrapper 执行 `:app:assembleRelease`，并校验 APK 签名、包名及版本号。
- **发布流程**：构建通过后将已签名的 APK 交给发布 Job，为实际打包提交创建 Tag，提取 `pm/RELEASE_NOTES.md` 对应版本日志并暂存至 GitHub Draft Release。同版本 Tag 已存在时必须指向同一提交，重复运行保留已有草稿和同名资产。正式发布在 Release 页面手动完成。
- **产物名称**：`PisaMusic-Android-v<version>.apk`，同时在 Actions 保留 3 天构建产物。

### 需配置的 GitHub Secrets（Environment: `android-release`）

在仓库 `Settings → Environments → android-release` 或 `Settings → Secrets and variables → Actions` 的 Repository secrets 中配置以下各项：

| Secret 名称 | 说明 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `pm210.jks` 的完整 Base64 文本，可复制本地 `jks-key.txt` 内容 |
| `ANDROID_KEYSTORE_PASSWORD` | JKS 密钥库密码 |
| `ANDROID_KEY_ALIAS` | 签名密钥别名 |
| `ANDROID_KEY_PASSWORD` | 签名密钥密码 |
| `PM_ENC_V2_PEPPER_HEX` | 与服务端 Android 发布配置对应的密钥，使用 64 个十六进制字符 |

流水线在临时目录还原 JKS，并映射到现有 Gradle `PM_RELEASE_STORE_FILE`、`PM_RELEASE_STORE_PASSWORD`、`PM_RELEASE_KEY_ALIAS` 和 `PM_RELEASE_KEY_PASSWORD` 环境变量。签名文件在构建步骤退出时清理。

### v3.7.0 测试方式

- 手动：确保工作流文件已存在于 GitHub 默认分支，配置上述 Secrets 后，在 Actions 选择 `Build Android APK`，点击 `Run workflow` 并选择包含 v3.7.0 的分支。
- Tag：在已包含流水线和 v3.7.0 代码的提交上创建 `android-v3.7.0`，推送至 GitHub 触发自动构建。

## 三、PC 客户端打包（预留 `build-yixi.yml`）

- 触发路径：`paths: ["yixi/**"]`（支持 Tag 如 `yixi-v*` 或 `workflow_dispatch`）。
- Runner：`windows-latest` + Node 22 + pnpm（输出 NSIS `.exe`、`latest.yml`、`.blockmap`）。
- 可选上传 GitHub Release 或对接 Admin 发布接口完成自动更新资产入库。
