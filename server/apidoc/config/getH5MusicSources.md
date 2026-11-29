# H5 音质说明

- Method: GET
- Path: `/api/config/h5-music-sources`
- 鉴权：无需登录，强制明文白名单，不影响启动配置加密策略。
- 响应不缓存；实时读取 Admin 音源配置的有效投影，仅返回启用音源和音质名称，不返回网关地址、签名配置或其他启动字段。

成功响应示例：

```json
{
  "code": 0,
  "msg": "ok",
  "success": true,
  "data": {
    "sources": { "kg": { "enabled": true } },
    "qualities": { "kg": [{ "key": "kg:128", "label": "标准" }] }
  }
}
```

未启用音源不出现在两张映射表中；无音质档位的已启用音源返回空数组。停服返回 HTTP 403（业务码 -233），配置暂不可用返回 503，其他读取异常返回 500。
