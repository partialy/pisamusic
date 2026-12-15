
# 设备实例验签与串号处理（V2 / Schema v38）

## 身份分层
- 旧 `deviceId` / `fingerprint` 保持兼容，继续用于设备管理、注册防刷、设备消息与原有封禁。签名公钥 SHA-256 为服务端实例 ID，区别安装实例而非直接证明物理硬件。账号历史关系保留；验签实例的认证账号关系单独记录。
- 实例的设备下载归属组由服务端持久化。初始组为同设备类型及旧指纹范围内的 `legacy`，新安装/新密钥不自动获得独立配额；不同指纹本身仍可能被客户端伪造，不将验签等同硬件认证。
- PM 使用 Android Keystore P-256；安装 UUID 存入 no-backup 标记与排除备份的 prefs。Yixi 使用主进程 P-256、Electron safeStorage 加密私钥文件；不写明文私钥。系统加密不可用时保持旧兼容路径，不宣称已验签。密钥绑定原指纹与安装 ID，若原指纹变化需核实处理。

## 上报协议（原路由可选字段，向后兼容）
Android `POST /api/device/report`、PC `POST /api/device/desktop/report`，或各端启动聚合请求的 `device` 对象：
1. 在原参数上增加 `installationId`（1~64 位安全字符）及 `identityPublicKey`（P-256 SPKI DER Base64）。返回短时一次性 `identityChallenge`（120 秒，签名挑战令牌，绑定平台/指纹/旧设备 ID/安装 ID/公钥摘要/随机 nonce）。
2. 客户端对 UTF-8 字节 `pisa-device-proof-v1\n` + 完整挑战值使用 SHA256withECDSA / ASN.1 DER 签名，Base64 编码，原参数追加 `identityChallenge`、`identitySignature` 再上报。校验并在数据库事务内消费 nonce。挑战复用、错误签名、跨实例绑定均拒绝。
3. 返回 `instanceId` 和具有实例 ID/版本的 30 天设备消息 JWT。只有验签成功后的凭证携带可信实例 ID。原客户端无需传入新字段，仍使用旧指纹共享组；新版连接旧 Server 时可兼容缺省挑战响应。挑战或签名无效不应静默退回旧凭证。
4. 已登录的成功上报、认证及成功下载可建立验签实例的账号关联。私钥从不上报，Admin 不显示公钥/挑战/签名，不将它们写入普通日志。

## Admin 操作
从设备列表打开设备详情 → 设备审计日志（实例归属区）。以下接口均 Admin JWT + 现有加密协议，GET 使用 offset/limit 标准分页：
- GET /api/admin/device/:id/instances 或 /api/admin/desktop-device/:id/instances：验签实例、关联账号 ID、首次/最近验签时间、最近 IP、当前组、核实状态、可选目标组。IP 和设备型号仅是辅助证据。
- POST 上述路径 + /review：`{instanceId,target,reason}`，target 为 split（新独立组）、shared（原共享组）或同设备族已存在的组 ID。reason 必填。实例迁移后 tokenVersion 增加，旧实例 JWT 失效；客户端在现有 401 刷新流程或下次启动重新领证。
- GET + /operations：实例拆分/合并历史及管理员、原因。
- GET + /legacy-batches：仅无验签绑定的历史下载批次，含账号、IP、时间、普通/额外/合计次数及人工归属。
- POST + /legacy-batches/review：`{batchId,instanceId,reason}`。仅允许归属到本设备族已核实实例；instanceId=null 撤回到原共享组。已有验签绑定的批次不可直接重新指派。
- GET + /legacy-batches/operations：历史归属操作审计。

首次拆分将设备族置入人工审核模式。未核实新实例和旧无签名凭证的下载/配额请求返回 HTTP 403、errorKey=DEVICE_INSTANCE_REVIEW_REQUIRED，要求更新客户端并核实；不自动禁止正常登录或播放。被迁移的旧验签 JWT 返回 401（设备身份失效）。已核实实例可继续各自组内下载。合并不自动解除审核模式（防止反复生成密钥绕过），核实后可将新实例合并到已有组。

## 配额与历史数据
- 账号周期与账号硬上限仍按 userId，设备周期与设备硬上限按服务器设备族和归属组；全部登录身份和游客在同组共享累计使用量。普通配额上限默认跟随当前认证主体有效档位或后台固定配置。额外次数不占普通周期、仍计入双方日硬上限。
- 成功发链事务在设备族锁、账号锁下重新核实归属、凭证版本、权限和余量；已签名批次附加实例映射。原始批次与单曲明细不修改。实例组拆分/合并携带该实例已验签及人工确认的历史用量；无明确证据的旧批次保留原共享组。人工归属变动有独立不可变审计记录。账号历史注册次数、账号配额状态及永久余额不重置。
- 没有硬件级 attestation/TPM 证明；密钥签名仅证明当前安装持有私钥，重新安装可能生成新实例。不能据此或仅凭 IP 自动判定不同物理设备。
- 线上顺序：备份并先上线 Schema v38 Server/Admin；发布新版 PM/Yixi；受影响用户升级后重新连接/启动并登录；管理员确认实例归属后逐项拆分或合并；有确证才迁移旧批次。原生产数据未自动变更。
- **占位 `ANDROID_ID` 自动隔离（2026-12-15）**：当 Android 设备上报全零或已知占位 `androidId` 且携带 P-256 `identityPublicKey` 时，服务端在首次挑战阶段仅签发挑战不落库，验签通过后自动按 `keyId + model` 生成独立设备记录，并将曾经绑定在旧占位 `fingerprint` 下的该实例及账号关系平滑迁移出来，避免跨地域同型号设备继续串号。
