# Server 功能分离部署 V2（取链缓存集中主节点）

默认 standalone；master 是唯一公开业务入口并集中维护 L1 内存、Redis 共享缓存与 MySQL 持久层，worker 仅执行纯上游取链回源（`protocol=2`）。所有节点使用同一个 MySQL、Redis、凭据加密密钥与内部 Token，不需要新的数据库表或 Schema 升级。组网地址支持 RFC1918 私有 IPv4 和 100.64/10 CGNAT IPv4；不接受公网 IP、主机名、任意代理 URL。

## 环境配置

主机：

```dotenv
SERVER_ROLE=master
SERVER_NODE_ID=master
DB_TYPE=MYSQL
PORT=53380
INTERNAL_API_TOKEN=<至少32字符的随机值>
MYSQL_URL=<共享数据库>
MUSIC_LINK_REDIS_URL=<共享Redis>
MUSIC_CREDENTIALS_KEY=<与现有部署相同>
```

从机：

```dotenv
SERVER_ROLE=worker
SERVER_NODE_ID=worker-01
SERVER_NODE_NAME=香港服务器
SERVER_NODE_IP=10.0.0.2
SERVER_MASTER_IP=10.0.0.1
SERVER_MASTER_PORT=53380
SERVER_MODULES=music-link
PORT=53380
DB_TYPE=MYSQL
MYSQL_URL=<同一数据库>
MUSIC_LINK_REDIS_URL=<同一Redis>
MUSIC_CREDENTIALS_KEY=<同一密钥>
INTERNAL_API_TOKEN=<同一内部Token>
```

从机先校验数据库版本、加载只读配置并连接 Redis，监听自身组网地址，再向主机 HTTP 注册。注册失败关闭监听并退出，不提供业务服务。主机校验注册连接来源 IP、节点 ID、共享 Redis 请求代次、MySQL 安装标识和协议版本；从机只接收声明主机 IP 的请求。节点之间必须通过组网直接通信，不能使用改变来源地址的代理；组网须加密，所有节点保持系统时间同步。禁止将 /internal 路径转发至公网；Token 不可与客户端未来 API-KEY 复用。

新注册节点默认停用，重启保留配置。节点 ID 与地址绑定。移除前须先保存停用、停止从机进程、在 Admin 明确确认已停机。更换地址须移除旧记录后重新启动注册。

## Admin

系统与安全 → 应用基础 → 节点管理（/system/nodes）。

启用从机并关闭主机取链后，仅**缓存未命中需要回源**的第三方播放、下载候选、官网和定时新取链经主机轮询调度到从机纯回源；缓存命中（L1 / Redis / DB）直接由主机返回，不转发从机。云盘签名仍在主机。主机独占接管一次性启用主机并停用所有从机，不依赖页面草稿 revision，无需重启；已发出的请求自然完成。全部节点不可用时，已缓存请求仍可命中，未命中回源返回 503，不自动回退主机。心跳默认 10 秒，探测超时 2 秒，取链超时 20 秒，可动态修改。关闭心跳后不使用探测结果筛选，按启用节点轮询；可手动探测。请求超时或结果不确定时不自动重复执行，也不继续自动下载换源。配置保存在 runtime_configs 的 nodes.deployment。

| Method | 路径 | 说明 |
| --- | --- | --- |
| GET | /api/admin/nodes | 当前配置与内存健康状态 |
| PUT | /api/admin/nodes | 整体保存，revision 冲突返回 409；移除节点要求 confirmedStoppedIds |
| POST | /api/admin/nodes/local/takeover | 立即主机独占取链 |
| POST | /api/admin/nodes/:id/test | 手动探测 |

管理接口继续使用现有 Admin JWT、加密链路，返回标准响应。

## 内部接口

认证头 X-Internal-Token；所有接口只允许组网访问。注册接口仅主机提供，从机只提供健康和两种取链执行入口。

| Method | 路径 | 说明 |
| --- | --- | --- |
| POST | /internal/nodes/register | id、name、ip、port、modules、protocol=2、epoch、installationId |
| GET | /internal/health | nodeId、protocol(=2)、modules、ready、mysqlReady、redisReady、active、epoch、paused |
| POST | /internal/music/link | 纯上游回源：request、purpose、epoch、deadline（不查/写缓存、不持锁、不探测、不记统计/贡献） |
| POST | /internal/music/link/fresh | 同上，支持 credentialId 指定凭据，健康检测绕过一切缓存 |

内部 `/internal/music/link` 响应包含 `result`（含上游响应与可序列化 `deferredCredentialAttempt` 延迟计次元信息）、`events`、`credentialIds` 与 `nodeId`；主机统一校验 `epoch`/租约、执行媒体探测、合并取链日志、入账贡献与凭据计次，并按「DB → Redis → L1」顺序回写缓存。禁止从机执行公开业务鉴权、重复扣次、缓存读写或数据库迁移。

## Redis 与维护

- 复用 pisa:music-links:v1: 缓存、MySQL 持久缓存、原有音源 TTL 及媒体探测策略。Redis 为多机模式必需依赖（既是共享缓存，也是控制面）；master 启用 L1 内存加速并按「L1 优先 → Redis → DB」读取，entry 携带本地失效代次与控制面 `epoch`，Redis 不可用时返回 503 且不返回旧 L1、不无锁回源。worker 强制关闭 L1，仅执行纯上游回源。
- 凭据轮询游标原子递增；刷新锁续租，写共享缓存时 Lua 原子验证所有权，持久缓存事务提交前复核租约。单机模式保留原缓存行为。
- Redis 控制键 pisa:nodes:v1:control 保存暂停状态和请求代次，避免已经超时或延迟到达的旧请求在清理结束后重新执行。该键不应被人工清理或主动淘汰；若 Redis 重启丢失控制状态，先恢复 Redis，然后从 Admin 执行主机独占接管恢复本机调度。
- 全层或 Redis 缓存清理及数据库维护先暂停新取链，等待主机执行及所有已注册从机在途任务（含统计提交）结束；即使心跳关闭也执行独立排空探测。任何从机无法确认排空则拒绝清理/维护，不能把断网视为任务结束。维护失败后通过既有数据库管理恢复入口恢复，停用并确认停机后移除离线节点，再重试。
- 从机不运行定时任务、奖励结算、清理任务或空闲 MySQL 统计写入。配置按取链请求惰性刷新（最多缓存 5 秒），健康探测仅做只读数据库检查。
- V1 仅支持一个 Master 进程。升级数据库 Schema、切换 MySQL 目标或变更内部协议前，必须先停所有从机，再升级主机，最后升级并启动从机。不可混合新旧版本写入同一业务库。内网真实部署需验证双向连通、时钟与密钥配置。

## 验证

```bash
pnpm --dir server build
pnpm --dir server verify:config
pnpm --dir server test:nodes
pnpm --dir server test:schema-v2
pnpm --dir server/admin build
```

指定 MUSIC_CACHE_TEST_REDIS_BIN 为本机 redis-server 可执行文件，test:nodes 会启动随机端口、禁用持久化的隔离 Redis，使用实际 HTTP 路由和独立 Node 进程验证缓存互通、注册校验、动态接管、超时及排空。不指定时跳过需要真实 Redis 的用例。线上真实 MySQL 及实际组网双向联调仍需部署验收，不能用模拟数据库测试代替。客户端 API-KEY 暂未实现，独立预留在主机外部取链入口。
