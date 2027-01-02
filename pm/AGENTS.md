# Pisa Music手机端维护入口

继承[根规范](../AGENTS.md)。跨端改动阅读[跨模块契约](../agents/CROSS_MODULE.md)对应章节，联调从 [Server 入口](../server/AGENTS.md)定位。源码路径相对 `pm/`。

## 强制边界

- 账号、搜索、歌单及歌曲界面的平台显示复用 [客户端音源标签](../agents/CROSS_MODULE.md#客户端音源标签)。
- 屏幕方向默认锁定竖屏。设置和全屏播放页共用统一方向控制，详见[屏幕方向](agents/UI.md#屏幕方向)。
- 全屏播放页使用内嵌 Fragment。系统媒体通知、NFC、一起听与应用内入口遵循[播放界面入口](agents/PLAYBACK.md#播放界面入口)。
- 设置首页和子页统一由 `SettingsActivity` 承载 Fragment。设置搜索和外置入口通过统一路由打开目标子页，个人资料沿用独立的 `AccountProfileActivity`。见[设置导航](agents/UI.md#设置导航)。
- 三方歌单入口直接打开独立的 `ThirdPartyAccountsActivity`。见[三方账号与歌单导入](agents/LIBRARY.md#本地数据)。
- NFC 写入由调用页直接打开 `NfcWriteActivity`，关闭时返回调用页。见 [NFC 音乐贴纸](agents/PLAYBACK.md#nfc-音乐贴纸-v12026-12-08)。
- 页面复用现有组件、ViewBinding 和共享状态，长任务由应用级协调器持有。UI 设计参考[设计规范](UI_DESIGN_SPEC.md)及[组件索引](components.md)；对页面进行精调时，若与设计规范冲突，以精调结果为准并同步更新 `UI_DESIGN_SPEC.md`。自本版本起已移除经典页面布局及布局模式设置，统一使用焕新布局。
- 听歌识曲历史在同一 Activity 内切换，最近识别预览沿用列表滑动过渡，其他识曲状态直接切换。历史页的返回键和右上角历史按钮均回到当前识曲会话，重新识别先清除上一轮结果并进入新会话。入口见 `app/src/main/java/cn/partialy/pm/recognition/` 下的 `SongRecognitionActivity.kt` 和 `SongRecognitionSessionManager.kt`。
- 听歌识曲采用进程级会话管理器独立调度 Y/K 请求，复用[双源识曲调度](../server/apidoc/audio/match.md#调度与上游细节)。`PcmAudioRecorder.kt` 最多缓存 15 秒音频，截止时取消在途协程并释放录音。
- 首页「底栏效果」在外观设置和导航栏设置中共用 `SettingsPrefs.BottomNavEffect`。单岛、双岛底盘与选中水滴共用玻璃轮廓及交互态高光，底栏专用材质通过 `PmFeatheredGlassView` 显式启用。导航玻璃层的按压与跟手位移由底栏弹簧驱动。兼容、采样及验收规则见[底栏效果](agents/UI.md#底栏效果)。
- FM 的 K 源采用日夜场景小卡、精选横滑以及完整分类分页，Y 源每日风格采用文字维度 Tab 和彩色小卡，登录后串行设置账号风格并校验取歌返回的标签。大屏横屏首行为紧凑收音机和当前音源快捷区，窄窗口恢复纵向布局。分类区横滑由内部 ViewPager2 消费，纵滑继续由 FM 整页承接。实现与验收见 [FM 控制台](agents/UI.md#fm-控制台)。
- 大屏横屏时，主宿主的二级 Fragment 使用[右侧抽屉栈](agents/UI.md#二级页面导航)，独立页面使用[透明 Activity 抽屉](agents/UI.md#大屏横屏页面抽屉)。适配新入口时核对窗口尺寸、底栏避让和原页面生命周期。
- 平板横屏顶部居中导航与首页、FM、发现的左侧分段器共用 `PmTabletTopTabStyle`。同排空间不足时分段器整行下移并同步页面顶部留白，切出平板顶栏模式时搜索状态交由普通二级搜索页恢复。验收见[大屏布局规则](agents/UI.md#大屏布局)。
- 平板顶栏模式下，右侧二级 Fragment 抽屉和形变侧栏覆盖顶部导航、右上角按钮与底部迷你播放器。迷你播放器保持原位，宽度按居中导航胶囊的可见宽度乘 `1.68` 计算。
- 平板宽幅迷你播放器参与共享形变时，左右控件分组采集后随收拢进度显现，封面圆角取实际布局值。左侧分段器和居中导航共用磨砂及液态玻璃的采样底色。
- `MainActivity` 的二级 Fragment 栈由 `MainSecondaryPageNavigator` 管理，已接入歌单详情、歌单和歌手收藏、我的音乐、词图任务、下载管理、歌手主页、专辑详情、三方红心收藏、歌单分类探索和列表、听歌足迹、排行榜详情、网易云新歌速递、网易云歌手榜与新碟上架、全局及云盘搜索、歌单内搜索、歌曲评论、歌单批量管理、歌手和专辑歌曲批量操作、本地歌单编辑。保留独立入口的页面由 Activity 承载同一个 Fragment。手机二级栈中的搜索键盘、评论输入栏和底部批量操作可隐藏共享迷你播放器，返回「我的」时刷新本地音乐计数。入口和回退见[二级页面导航](agents/UI.md#二级页面导航)。
- 首页、「我的」、云盘、设置和横屏播放器按实际窗口调整布局。新增大屏布局时复用[大屏布局规则](agents/UI.md#大屏布局)。- 使用统一轻提示、品牌加载和输入法避让。短表单整卡移动，长表单只压缩正文，小屏、横屏、大字体时确认按钮保持可达。
- 纯本地模式由 `LocalMainActivity` 承载曲库和离线工具。曲库右上角更多菜单包含导入、扫描、编辑、词图任务和设置。词图任务与设置在当前宿主中打开，返回时保留曲库状态。曲库左上角保留「本地」标题，迷你播放器固定在系统导航栏上方。布局和验收见[离线曲库与工具](agents/UI.md#离线曲库与工具)。
- 下载、播放和同步走现有仓库，异步结果校验账号和代次。媒体路径、临时授权和本机文件引用留在对应私有作用域。
- 自定义音源的前台播放取链复用统一轻提示，取链结束或达到 30 秒时关闭。详见[自定义音源取链提示](agents/PLAYBACK.md#自定义音源取链提示)。
- 新增自定义音源后自动检测，详情也可手动检测。任务在应用进程内独立运行，结束后保存版本对应的测试结果并发送通知卡片。详见[自定义音源取链探测](agents/SERVICES.md#自定义音源取链探测)。
- KLAUTO 清理凭据只接受当前会话的明确拒绝。冷启动同时校验服务端已刷新账号，游客或过期响应不触发清理。启动缓存保留完整权限快照，旧缓存仍按原下载开关恢复。
- 常规及纯本地模式共用[本地曲库](agents/LIBRARY.md#本地音乐与目录扫描2026-12-05)。普通在线播放的本机文件优先规则见[播放规则](agents/PLAYBACK.md#在线歌曲优先使用本机文件)。
- 两种模式均可从歌曲行的「更多」删除单曲。确认框默认移除曲库条目和对应的已完成下载记录，可勾选一并删除音频和关联词图。
- 歌曲「更多」和公开歌曲分享由 `ShareDetailActivity` 打开本地或在线歌曲详情，支持深浅色、手机单栏和平板横屏双栏。两页的数据和操作边界见[歌曲详情](agents/PLAYBACK.md#歌曲详情)。
- 本地歌曲详情支持编辑标签和更换内嵌封面。原音频写回须校验并可恢复，已完成下载还须同步更新文件归属摘要。授权回流与仅曲库更新规则见[歌曲详情](agents/PLAYBACK.md#歌曲详情)。
- 「我的音乐」入场直接绑定已预读的分页结果和内存缩略图，缺图读取与下载文件核验在入场后开始。封面缓存与歌词更新遵循[本地曲库规则](agents/LIBRARY.md#本地音乐与目录扫描2026-12-05)。
- 本地曲库的音频标签、批量词图任务和云盘选歌均覆盖可读的已完成下载。词图任务按稳定条目和文件签名执行，下载仍由完成记录管理。
- 本地列表与播放器按有效 `pm-info` 或可信完成记录提供原曲评论、下载和分享。在线操作使用独立的原曲身份，本机播放与词图匹配使用本地引用。入口与音质展示规则见[在线歌曲优先使用本机文件](agents/PLAYBACK.md#在线歌曲优先使用本机文件)。
- 用户图片按根规范处理。IM 默认压缩和可选原图遵循附件策略，类型、体积、文件名和实际字节必须一致。编辑器、图片查看器、批量预处理和私有附件缓存边界见[通用图片组件](components.md)。
- 涉及账号、加密、配置、更新、设备和同步时核对服务端及桌面端兼容。
- 启动上报和手动检查更新均携带当前版本，弹窗按服务端返回的 `forceUpdate` 决定能否跳过。见[检查更新](../server/apidoc/config/checkUpdate.md)。
- 系统 V2 与网关加签由 `libpm_crypto.so` 执行。Bootstrap 下发的网关签名配置仅用 Android Keystore 保护后写入启动缓存。

## 构建与验证

- `libpm_crypto.so` 在 `app/src/main/cpp/CMakeLists.txt` 中显式启用 16 KB ELF 段对齐。变更 NDK 或原生依赖时，检查成品 APK 中各原生库的 ELF `LOAD` 段和 APK 内偏移是否满足 16 KB 对齐。
- 在 `pm/` 使用 `.\gradlew.bat :app:assembleDebug` 或 `.\gradlew.bat :app:compileDebugKotlin`。macOS 和 Linux 使用 `./gradlew`。
- Android Release APK 自动打包及草稿发布使用 [GitHub Actions 流水线](../.github/workflows/README.md)，支持 `android-v*` Tag 与手动触发。
- 用 `.\gradlew.bat :app:testDebugUnitTest --tests "<类名>"` 执行专项。轻提示与品牌加载已挂 `preBuild`。实际编码和输入法使用 `androidTest`。
- 构建版本见 [Wrapper](gradle/wrapper/gradle-wrapper.properties)、[依赖版本表](gradle/libs.versions.toml)和[应用配置](app/build.gradle.kts)。应用版本见[发布说明](RELEASE_NOTES.md)。

## 按任务阅读

- [界面、导航与权限](agents/UI.md)
- [曲库、下载与同步](agents/LIBRARY.md)，含三方账号歌单导入
- [播放、歌词与音频](agents/PLAYBACK.md)
- [账号、网络与诊断](agents/SERVICES.md)
- [工程结构与构建说明](agents/ENGINEERING.md)
