# 获取当前身份用户权限与音源投影

供客户端在登录、切换账号或退出登录后即时同步当前身份的下载权限与生效音源能力（无需重启应用重新调用冷启动接口）。

- **请求方法**：`GET`
- **请求路径**：`/api/config/user-permissions`
- **需要鉴权**：可选 `Authorization: Bearer <UserToken>`（携带了无效/过期 Token 时返回 `401`，不静默降级为游客；未携带按游客跟随全局开关返回）
- **加密模式**：端到端加密（`x-pm-random` + 信封体）

---

## 响应数据

```json
{
  "code": 0,
  "msg": "ok",
  "data": {
    "downloadEnabled": false,
    "musicSources": {
      "sources": {},
      "qualities": {},
      "kuwo": {}
    }
  },
  "success": true
}
```

- `downloadEnabled`：`boolean`，当前身份是否允许下载（优先级：账号单独配置 > 全局默认开关；游客直接跟随全局默认开关）。
- 当 `downloadEnabled = false` 时，响应中的 `musicSources.sources[*].capabilities` 会一并移除 `"download"`，且后端 `/api/song-downloads/v2/prepare` 与下载取链 `/api/music/v2/:source/song/url?purpose=download` 会在事务内拦截包含 `cloud` 网盘在内的所有音源下载请求并返回 HTTP `403`。

- musicSources.apiRouteMode / apiRouteRevision 同启动配置。新版 PM / Yixi 在在线交互搜索、联想、搜索热词等已迁移入口按需检查（30 秒节流、并发合流）；不增加后台常驻轮询，失败保留最近有效配置。
