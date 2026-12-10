# PM 车载蓝牙歌词 V1 实施计划与验收

日期：2026-12-10；分支：feat/pm-bluetooth-lyric-v1；基线：dev 8bdc537b。
决策 Q1–Q6 均为 A：单 Media3 会话代理、指定设备/自动识别/手动、三种显示模式、歌词设置入口、仅 AVRCP、接受共享系统媒体卡片副作用。

## 架构与边界

真实 ExoPlayer → 原 PlaybackIntentForwardingPlayer → BluetoothLyricSessionPlayer → 唯一 MediaLibrarySession。
Media3 1.11.1 的 ForwardingSimpleBasePlayer.getState / State.Builder.setPlaylist(timeline, currentTracks, currentMetadata) / invalidateState 只覆盖当前媒体元数据。真实 MediaItem、Timeline、媒体 ID、缓存、队列与播放控制不修改。Session 封面加载使用 Media3 CacheBitmapLoader，避免每句歌词重复请求同一封面。已核对缓存的 MediaSessionLegacyStub：onMediaMetadataChanged 会触发 updateMetadataIfChanged，并向系统 MediaSessionCompat 发布新元数据。车机 AVRCP 是否即时刷新仍须实机验证。

MusicService 独立启动/关闭 BluetoothLyricController，不新增 service，不依赖状态栏歌词开关、Activity 或服务端。PlaybackClock 提供平滑时间轴和媒体/位置代次，当前歌曲和本地匹配版本变更取消旧请求；会话代理额外校验 mediaId 和真实 timeline window UID。关闭、断连、切歌立即恢复元数据。

## 文件级实现

- bluetoothlyric/BluetoothLyricConfig.kt、BluetoothLyricPrefs.kt、BluetoothLyricDeviceProfile.kt：默认关闭；设备授权、持久化与字段覆盖。蓝牙设备 ID 和配置仅本机，排除系统 cloud-backup/device-transfer，不上传或写入日志。
- bluetoothlyric/BluetoothRouteMonitor.kt、BluetoothLyricActivationPolicy.kt：A2DP profile、AudioDeviceCallback、系统连接/播放广播；Android 13+ 查询媒体属性对应设备，旧系统要求唯一正在 A2DP 播放的设备，未知/混合输出保守不激活；启用且播放期间 2 秒低频复核。手动授权仅绑定当次设备地址，不持久化，断连或切换设备后失效。
- bluetoothlyric/BluetoothLyricTimeline.kt、BluetoothLyricScheduler.kt：一次预处理、二分定位、下一边界调度、默认 500ms 限频、相同内容去重、只输出最新句，考虑播放速度与时钟外推限制。LRC 不能推断真实间奏，沿用行边界；有明确时长的逐字词长于 5 秒的间隙才切换间奏，短间隙保留上一句。
- bluetoothlyric/BluetoothLyricMetadataMapper.kt：标题歌词、歌手栏歌词、双行（下一句或翻译回退），保留专辑、封面、ID 和时间轴。
- bluetoothlyric/BluetoothLyricController.kt、BluetoothLyricState.kt：激活策略、歌词加载、并发取消、测试 3 秒文本、会话恢复、状态统计和播放诊断事件。测试只在当前确认且播放中的已激活设备有效。
- player/BluetoothLyricSessionPlayer.kt、PlayerEngine.kt、MusicController.kt、service/MusicService.kt：元数据代理和生命周期接入，不替换真实队列、不新增会话；外部播放、暂停、变速保护原样保留。
- lyric/LyricRequestCoalescer.kt、LyricRepository.kt：只合并重叠的同歌远端 loadLyrics，取消请求后仍有效的消费者可接管一次，本地歌词匹配保持原语义，不保留额外结果缓存。
- activity/LyricSettingsActivity.kt、BluetoothLyricSettingsActivity.kt、BluetoothLyricDevicesActivity.kt、SettingsActivity.kt、SettingsRegistry.kt：复用 SubSettingsActivity/Adapter 经典与焕新双布局、设置搜索、设置选项 Sheet 和确认弹窗。设备配置只覆盖修改过的字段，可恢复继承全局。
- AndroidManifest.xml、res/values/strings_bluetooth_lyric.xml、res/xml/backup_rules.xml、data_extraction_rules.xml：权限和页面声明、中文入口、备份排除。API 29–30 BLUETOOTH；31+ BLUETOOTH_CONNECT 按需申请，不扫描、不申请定位。

## 默认值与输出

指定设备、标题歌词、下一句、补偿 0ms（-3000..3000，100ms 步进）、限频 500ms（250/500/1000/1500）、间奏恢复歌名、暂停恢复原始信息。正补偿提前，负值延后；音频路由未确认时无论何种模式都恢复原始信息。旧系统暂停可能无法确认 A2DP 路由，因此保守恢复原始信息，即使关闭暂停恢复选项。

## 验收

P0：锁定版本 API 和 legacy bridge 静态核对完成；编写代理/系统媒体元数据设备端测试。实际车机显示为发布前独立验收项。
P1–P5：核心、路由、生命周期、设置、诊断与测试按上面文件实施。默认关闭，无额外歌词请求/蓝牙轮询；没有 ROOT、Shizuku 或新增依赖。

本机构建：在 pm 下执行 gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest。
测试文件：BluetoothLyricRulesTest、LyricRequestCoalescerTest、BluetoothLyricSessionPlayerTest、BluetoothLyricLegacyBridgeTest。

实机检查：真实车机（至少一款）、Android 10/11 与 Android 12+ 的权限及路由、三种显示字段、锁屏连续播放、快速切歌/Seek/变速/缓冲、切换音效渲染器与播放器重建、蓝牙按键、一起听、同时开启状态栏歌词、断连与关闭恢复、手机扬声器不推送。车机可能仅在切歌时刷新或截断文本；PM 只能确认 Session 元数据更新，无法获得显示回执。未通过真实车机验证前不得宣称全车型兼容。Android Auto/AAOS 和厂商协议不在 V1。

## 2026-12-10 开发验收结果

- compileDebugKotlin、assembleDebug、assembleDebugAndroidTest 成功。
- testDebugUnitTest 共 793 项，8 项失败。基线 dev 8bdc537b 隔离快照复跑相关五个测试类（22 项），失败用例集合完全一致：酷狗登录 2、音乐服务播放源 1、缓存续传 3、发现页 1、歌词弹簧动画 1；本次新增 8 项及设置回归 4 项全部通过。
- 设备端 Session 代理与 legacy bridge 测试已编译；ADB 无已连接设备，未执行设备端测试，也未验证真实车机显示、权限交互及实际页面效果。发布前保留实机验收门槛。
