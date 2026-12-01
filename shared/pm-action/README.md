# PM Action Protocol

Source of truth: schema.json. Generated TypeScript files are self-contained in each deployment context; Kotlin schema is generated for the Android parser. Never edit generated files.

- Generate: node shared/pm-action/generate.mjs
- Check: node shared/pm-action/generate.mjs --check
- TS parser tests (Node 22): node --experimental-strip-types --test shared/pm-action/protocol.case.mjs
- Migration mapping tests: node yixi/node_modules/typescript/bin/tsc --target es2022 --module commonjs --skipLibCheck --strict --outDir build/pm-action-tests/ts server/src/shared/pmAction/migrationMapper.ts; node --test shared/pm-action/migration.case.mjs
- Kotlin parser: compile PmActionSchema.kt, PmActionProtocol.kt, ProtocolCases.kt with Kotlin 2.3.10 and Gson; run cn.partialy.pm.action.ProtocolCasesKt shared/pm-action/test-cases.json. No Gradle or APK build is required for parser tests.

An operation with no platforms or an enum option with an empty platform list is defined but not yet executable. Do not advertise it in Admin until the relevant handlers and runtime capability tests exist. Native host action authorization is separate from the syntax validator.
Current implementation milestone: sidebar wire v3, announcement content v2/delivery v3, H5 host integration, theme/search/open_playlist/playback_control and native dialog handlers. Admin and protocol UI metadata are Chinese; generator rejects untranslated fields. Trusted PC standalone windows have an action-only bridge (not legacy data access). The direct song-by-ID action is intentionally out of scope; playback_control remains supported. Runtime integration, Hilt generated components, and force-update verification are pending; do not deploy this intermediate state.


`open_url` accepts HTTP/HTTPS browsing destinations without credentials; the independent native action origin allowlist remains HTTPS-only. Legacy HTTP sidebar links are migrated without changing the URL or display mode.
