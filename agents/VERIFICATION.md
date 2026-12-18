# 规则验证入口

在仓库根目录运行 `pnpm verify:rules`，核对专项命令目标、规则文档链接、新增敏感或运行资产、发布包输入和两套共享协议生成物。准备提交时应包含新增的测试与命令。只核对测试入口可执行 `pnpm verify:rules --entries-only`。测试入口通过后按改动范围选择运行下表。

| 范围 | 命令 | 覆盖 |
| --- | --- | --- |
| Server 同步 | `pnpm --dir server test:sync`、`pnpm --dir server verify:sync` | 版本、冲突、父删子墓碑、排序分块、快照完整性 |
| Server 配额和存储 | `pnpm --dir server test:download-quota`、`pnpm --dir server test:file-management` | 预检、重复发链计次、失败回滚、资产引用 |
| Server 诊断 | `pnpm --dir server test:raw-records`、`pnpm --dir server test:fault-reports` | 原始记录鉴权与可见性、故障幂等 |
| Server 协议 | `pnpm --dir server test:pm-doc`、`pnpm --dir server test:listen-together`、`pnpm --dir server test:direct-messages` | 结构迁移、乱序控制、消息作用域 |
| Server API | `pnpm --dir server test:api-rules` | 分页响应边界、管理路由装配、通知及 IM 路由在文档中的覆盖 |
| Admin | `pnpm --dir server/admin test:faq-v2`、`pnpm --dir server/admin test:h5-authorization` | 内容编辑与导入、H5 授权清单 |
| H5 | `pnpm --dir server/app-h5 test:manifest` | 双端路由与实际调用、固定配置参数、导航开关 |
| 官网 | `pnpm --dir server test:website` | 六页脚本顺序、索引规则、重试与页面缓存恢复 |
| 手机端 | 在 `pm/` 运行 `.\gradlew.bat :app:testDebugUnitTest --tests "<类名>"` | 选 IM、日志、同步、下载等专项。真实图像、输入法、安全区使用设备测试 |
| 桌面端 | `pnpm --dir yixi test:sync`、`pnpm --dir yixi test:im`、`pnpm --dir yixi test:service-discovery` | 账号同步与迟到回包、压缩或原图、缓存优先 |

## 隔离运行

- `verify:sync` 运行内存 SQLite。设置专用 `PISA_MYSQL_TEST_URL` 时额外验证隔离 MySQL。使用 `pnpm --dir server verify:databases --sqlite-only` 验证独立安装和 SQLite 复制保护，真实跨库验收使用独立测试库。
- `verify:mysql57` 静态核对定义。DDL、真实迁移、Redis 和设备测试分别记录环境及结果。`verify:setup-http` 启动本地临时 HTTP 服务，使用项目内隔离数据。
- 真机、Electron 安装包、真实音源、真实授权、生产发布回滚等按实际变更人工验收。浏览器验收入口见 [Admin 冒烟说明](../server/admin/tests/rawRecordSmoke/README.md)。
- [盘点快照](RULE_AUDIT_2026-12-18.md)保留原分支证据和待覆盖场景。新增产品规则应更新其所属专题并补对应断言。
