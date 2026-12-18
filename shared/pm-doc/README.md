# PMDoc v1 统一内容协议

唯一真源：`shared/pm-doc/schema.json`。生成文件位于 Server、Admin、Yixi 与 PM，禁止直接手工编辑生成产物。

## 常用命令

- 生成跨端产物：`node shared/pm-doc/generate.mjs`
- 校验产物同步：`node shared/pm-doc/generate.mjs --check`
- 运行服务端协议与服务单测：`pnpm --dir server build && node --test server/dist/services/pmDocService.spec.js`

## 约定

- 仅允许白名单内的扁平两层结构（`blocks` + `inlines`），禁止存储裸 HTML 或内联 CSS。
- 文本颜色使用 6 种语义色（`brand` / `emerald` / `amber` / `violet` / `rose` / `muted`），由各端自动映射浅/深色主题。
- 跳转动作统一复用 `shared/pm-action` 的 `ActionBinding`；外链仅允许无凭据 `https://`。
- 客户端反序列化遇到未注册的 `block.type` 时必须静默跳过，保证未来新增业务块向前兼容。
