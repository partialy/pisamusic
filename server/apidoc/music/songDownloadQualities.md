# 单曲下载音质查询 V1

GET /api/music/v2/:source/song/download-qualities?id=...，支持 kg/kg-lite/wy/qq。
KG 可选 album_id、album_audio_id。沿用设备鉴权与账号鉴权，检查音源下载能力，不扣播放/下载次数。
转发 music-service 新版逐曲音质接口；需要配置 msBaseUrl。
data: {source,songId,qualities}，exists=true 才展示（且与当前客户端/服务端支持的取链目录匹配）。
保留文件大小及权益元数据，不使用 VIP 字段限制音质。失败或没有可用音质不回退静态目录。
现有最低档播放路由独立保留（非 VIP 播放开启时路由最低档，VIP 及下载不受影响）。
旧 nonVipQualityCount 固定返回 5。
