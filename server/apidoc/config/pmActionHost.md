# H5 统一原生动作宿主

H5 使用 `utils/pmAction.ts`，不直接调用历史 JavaScriptInterface `openLogin` 或自定义 scheme 导航。

```ts
const result = await pmAction.openPage('settings');
const login = await pmAction.openLogin();
const capabilities = await pmAction.getCapabilities();
```

由实际用户点击触发；SDK 支持主文档中 `a[href="pm://action/open_page?page=settings"]` 的真实点击。直接 JS 跳转、iframe 和外部协议导航不执行。普通浏览器与 Admin 预览无原生执行权限。链接执行结果通过 `pmActionResult` 自定义事件返回。

Android 通过 `PisaActionHost.postMessage` (WebViewCompat WebMessageListener)、PC 通过独立 sandbox preload 和主进程授权 IPC。两端校验来源、实际主文档、有效宿主和一次性用户输入；原生确认后再执行。文档切换、请求超时或来源撤销阻断尚未执行的请求。

PC 独立带顶栏/无顶栏网页在初始地址通过独立 Origin 校验后，可加载相同沙箱 Preload 的仅动作模式；主进程核验真实父窗口、活动窗口和主文档。仅动作模式不继承旧网页账号、配额及系统 API 权限，依赖旧宿主验证的业务 H5 页面仍应使用内嵌宿主。本阶段未对独立窗口进行实际运行联调。

普通 `open_url` 网页跳转允许合法 HTTP / HTTPS 地址（包括开发环境 localhost），不允许账号密码或其他 scheme。网页可以打开不代表获得原生动作授权，可信来源仍必须为精确 HTTPS Origin。

## Origin 配置

Admin → 动态配置 → 可信原生动作来源（安全配置），ID `trusted_action_origins`，类型 `string_array`。仅允许精确 HTTPS Origin，例如 `https://h5.example.com:8443`，不能包含路径、认证信息或通配符。固定内置来源为 `https://pisamusic.partialy.cn` 与 `https://pm.hs.partialy.cn`；动态项由宿主通过现有系统配置接口独立读取，不接受页面自报的来源。动态新增来源需要重新打开网页，撤销在下一次授权检查时生效，读取失败不新增动态权限。

`getActionCapabilities()` 返回当前宿主可用操作名称（不表示每一组参数都支持）。统一结果 `{ success, code, message? }`；具体操作与错误码见 `shared/pm-action/schema.json`。已执行的业务动作不自动重试；文档销毁后不能保证结果仍可送达页面。

## 原生快捷动作 V2 协议与发布约束

- **能力范围**：56 个页面枚举（含可选 `tab` 参数及 `paramConstraints` 关联校验）、15 个弹窗枚举、新增 `open_setting`（`section` + `item` 关联校验）与 `open_faq`（`id`），共 17 个动作类型；历史 URI 与 `ActionBinding { default, overrides? }` 结构保持不变。
- **不设自动降级层**：服务端与客户端不新增 `fallback` / `minVersion` 字段或动作能力上报接口。未升级的旧客户端会拒绝未知动作或未知参数。
- **推荐发布顺序**：① 先部署新版 Server（放行新协议解析与保存）→ ② 发布新版 Pisa Music手机端 / Pisa Music桌面端 → ③ 升级 Admin → ④ 在具备版本投放规则的公告或目标版本升级后的问答/发现页/侧栏中配置 V2 新动作。
