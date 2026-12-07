# Admin 音源接口登录计划（2026-12-07）
基线 dev 99758d19，独立工作树 feat/admin-source-login。
- Server: loginUpstream.ts KG/WY/QQ 独立适配、登录弹窗配置独立可信私有端点，按音源保存至 runtime_configs（不使用环境变量）、每会话独立 Cookie、响应白名单、禁止公共代理池/缓存；QQ Credential 私有映射。
- loginSession.ts：随机会话、管理员 JWT 绑定、TTL、并发互斥、限量、手机号限频、授权后校验、取消销毁、复用加密存储；单实例或 sticky routing。
- adminMusicCredentialsRouter.ts 新增 capabilities/create/status/sms/send/sms/verify/commit/cancel；Admin 新增接口登录弹窗，原手填保留。
- QR 首期 KG/WY/QQ（QQ 扫码），SMS 适配但默认关闭，完成 HTTPS、日志脱敏及实际授权联调后逐源开启；微信扫码暂不开放。官方额外验证不绕过。
- 保存默认待验证，不覆盖已存在账号。旧查看 Cookie 功能保持；新登录流程不返回任何真实凭据。
- 验证：状态映射、Cookie 隔离、DTO、类型检查；实际人工扫码及短信待授权联调。无客户端与数据库 schema 修改。
