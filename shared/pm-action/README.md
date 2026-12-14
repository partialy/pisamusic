# PM Action Protocol

Source of truth: schema.json. Generated TypeScript files are self-contained in each deployment context; Kotlin schema is generated for the Android parser. Never edit generated files.

- Generate: node shared/pm-action/generate.mjs
- Check: node shared/pm-action/generate.mjs --check
- TS parser tests (Node 22): node --experimental-strip-types --test shared/pm-action/protocol.case.mjs
- Migration mapping tests: node yixi/node_modules/typescript/bin/tsc --target es2022 --module commonjs --skipLibCheck --strict --outDir build/pm-action-tests/ts server/src/shared/pmAction/migrationMapper.ts; node --test shared/pm-action/migration.case.mjs
- Kotlin parser: compile PmActionSchema.kt, PmActionProtocol.kt, ProtocolCases.kt with Kotlin 2.3.10 and Gson; run cn.partialy.pm.action.ProtocolCasesKt shared/pm-action/test-cases.json. No Gradle or APK build is required for parser tests.

An operation with no platforms or an enum option with an empty platform list is defined but not yet executable. Do not advertise it in Admin until the relevant handlers and runtime capability tests exist. Native host action authorization is separate from the syntax validator.
Current implementation milestone: 原生快捷动作 V2（56 个页面枚举含可选 `tab` 参数及关联约束、15 个弹窗枚举、新增 `open_setting` 与 `open_faq`、共 17 个动作类型，支持 `categories` / `optionGroups` / `paramConstraints`）。Admin 和协议 UI 元数据均为简体中文；生成器校验中文元数据与约束完整性。不新增动作级降级字段或版本协商接口，新动作通过公告版本投放规则及客户端发版节奏控制。


`open_url` accepts HTTP/HTTPS browsing destinations without credentials; the independent native action origin allowlist remains HTTPS-only. Legacy HTTP sidebar links are migrated without changing the URL or display mode.
