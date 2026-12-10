# PM 权限管理与顶部通知卡片 V1（2026-12-10）

## 已确认决策
Q1 A 自动串行申请；Q2 B 文件访问按需；Q3 B 必要权限满足自动收起；Q4 B 旧用户缺权限也引导一次；Q5 A 基础和扩展权限；Q6 A 全原生 Activity 按需宿主；Q7 A 单卡队列；Q8 A 独立磨砂。

## 实现与边界
- permission/：PmPermission、PermissionRegistry、PmPermissionManager、PermissionRequestController、PermissionGuidePrefs、FirstLaunchPermissionCoordinator。minSdk 29，Android 13+ 通知 POST_NOTIFICATIONS / READ_MEDIA_AUDIO，29–32 音乐 READ_EXTERNAL_STORAGE。Android 11+ 全文件授权仅由用户主动进入系统设置；SAF 目录授权单独识别，不强制申请。相机、照片选择器、悬浮窗、安装更新在权限查看中显示。同步车载蓝牙歌词 V1 后补充附近设备权限（Android 12+ BLUETOOTH_CONNECT，按需授权，不进入首次引导）。照片选择器无需广泛图库授权。
- 首次引导仅通知、音乐访问；MainStartupCoordinator 原有 onStartupReady 语义不变，新增启动通知全部处理后回调。Main 取得焦点且 RESUMED 后显示常驻卡并串行申请。不可备份 AtomicFile 保存 V1 流程尝试及关闭标记，不缓存真实权限。全部满足自动关闭；拒绝后不重弹系统框，仍可点击设置或上滑永久关闭引导。Android 10–12 通知已关闭或永久拒绝时只展示卡片，避免自动跳系统设置。已完成引导且用户后来撤销权限不自动重新引导。
- ui/banner/：Activity 内 Overlay、PmFeatheredGlassView NONE、16dp 圆角、9dp 四周 elevation、12dp 水平边距、状态栏安全区+8dp、独立磨砂、320/240ms 入出场、35% 高度或上滑速度阈值、99+ 角标。单卡片队列按优先级和 FIFO；常驻允许临时通知抢占，独立挂起栈防止互相反复抢占。计时只在前台可见且未拖动时运行，宿主停止时解绑并在返回时恢复，销毁时释放。
- 对外入口 PmNotificationBanner.show(activity, BannerSpec, onClick, onDismiss)；返回 BannerHandle.update/dismiss/isShowing。durationMs=null 常驻，指定毫秒数自动关闭。点击关闭可配置。宿主按 Activity 生命周期隔离，不影响 PmMessage、系统悬浮窗和启动阻塞弹窗。真实 App 消息接入留待后续。
- PermissionSettingsActivity：继承 SubSettingsActivity，注册 SettingsRegistry 首页与关键词搜索；右侧真实状态，未授权可申请，已授权只读，返回自动刷新。原本地扫描和下载流程复用权限检测及映射，保留其业务专属回调和 SAF 选择器。

## 验收
- JVM: BannerQueueTest、PermissionRegistryTest、SettingsRegistryTest。
- 构建：pm/gradlew.bat :app:assembleDebug :app:testDebugUnitTest。
- 真机待验：Android 10–12 / 13+、全新安装、旧版覆盖、拒绝/永久拒绝、协议/升级/公告、切后台和旋转、系统设置返回、明暗/经典焕新/大字体、卡片滑入/上滑/点击/延时/队列。不得通过清除用户设备数据擅自测试首次安装。
