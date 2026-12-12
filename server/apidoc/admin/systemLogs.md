# 系统日志：后台登录审计

GET /api/admin/system-logs/login

必须持有有效 Admin JWT。响应 no-store，标准分页 data={list,total,offset,limit,hasMore}。
可选查询：offset、limit（最大100）、username（精确账号）、ip（精确客户端IP）、outcome（success/failure/error）、from/to（毫秒时间戳，含边界）。

日志字段：id、username、outcome、reason、clientIp、peerIp、userAgent、host、protocol、httpStatus、durationMs、createdAt。
按 createdAt DESC,id DESC 排序。仅记录进入后台登录处理器的主动认证请求，不记录用户端登录、令牌验证、请求体、密码、密码哈希、Cookie 或令牌。失败原因不区分账号不存在和密码错误。
使用现有 Express trust proxy 策略解析客户端 IP，同时记录 TCP 对端 IP；部署必须只允许可信反向代理转发。UA 为客户端自报信息。
审计写入失败时不发放登录令牌，返回503；默认保留90天，复用每日认证历史清理。
Schema V42 新增 admin_login_audit_logs；SQLite 与 MySQL 5.7 迁移保留历史数据。
管理端路径：系统与安全 / 系统日志 / 登录日志，支持筛选、详情及右键原始数据，只读。
