# Pisa Music手机端（iOS / iPadOS）维护入口

继承[根规范](../AGENTS.md)。本模块为原生 Swift / SwiftUI 工程，使用同一应用目标支持 iPhone、iPad，最低系统版本为 26.2。

## 工程结构

以下路径相对 `ios/PisaMusic/`。

| 目录 | 职责 |
| --- | --- |
| `PisaMusicApp.swift` | 应用入口、全局播放展示状态与外观设置注入 |
| `App/` | 主导航、窗口级导航状态、类型化路由和二级页面分发 |
| `Core/Models/` | 跨业务共享的曲目、集合和目录数据模型 |
| `Core/Catalog/` | 音乐目录接口 `MusicCatalogRepository`、本地模拟目录和模拟素材数据 |
| `Core/Playback/` | 播放服务接口、模拟播放实现、共享可观察播放状态 |
| `Features/` | 按首页、FM、发现、我的音乐、搜索、音乐集合详情、播放器、设置拆分业务页面及其状态 |
| `Features/Player/Presentation/` | 播放器窗口级展示状态、具名锚点、弹簧几何过渡及拖动收回 |
| `Shared/` | 可跨功能复用的自适应布局、工具栏和基础视图 |
| `Assets.xcassets/` | 应用资源与统一色彩 |

- 主导航采用首页 / FM / 发现 / 我的四个入口，搜索由顶栏进入当前导航栈。第一版 FM、发现展示明确占位，首页包含推荐、云盘、歌单，随听空间入口保留注释，供后续恢复。
- `TabView(.sidebarAdaptable)` 在宽屏 iPad 默认采用系统侧边栏。iPhone 和紧凑窗口通过 `FloatingBottomDock` 在安全区展示两个独立液态玻璃胶囊（上方迷你播放器、下方四项导航），隐藏系统 TabBar。宽屏 iPad 共享底部迷你播放器卡以复用展开锚点。每个 Tab 使用独立 `NavigationStack`，窗口级 `AppRouter` 保存选择和路径，新增二级页面通过 `AppRoute` 注册。
- 原生玻璃统一使用 `Shared/NativeGlassSurface.swift` 封装 SwiftUI `glassEffect`，仅在模拟器无 Metal 设备时使用系统磨砂降级。底部卡片没有额外整块不透明画布，滚动内容继续透过材质显示。内容卡片优先使用普通色面和背景色。
- 一级业务页视觉对齐 [Android 焕新设计规范](../pm/UI_DESIGN_SPEC.md)，由 `Shared/PisaTheme.swift` 集中维护蓝白氛围、浅深色画布与五组语义渐变色；手机窄窗口使用紧凑文字栏目，宽窗口使用系统分段控件，复用紧凑横排卡、区块标题和无外框列表。
- 首页焦点区遵循 Android 推荐布局（每日推荐、音乐空间、雷达歌单），宽窗口按实际内容宽度横向排列。每日推荐复用 `pm/app/src/main/res/raw/pisa_daily_*.json` 与同名 `raw-night` 资源第 30 帧的静态图（导出时保留品牌图形反向遮罩），保留每周七套浅深色主题，首屏无 Lottie 运行依赖。
- 内容使用实际可用宽度自适应网格，播放器宽屏并排显示封面和控制面板，窄屏使用纵向滚动布局。支持深浅色及动态字体，避免按设备型号固定布局。
- 迷你播放器跨 Tab 始终占位，滚动时不收起。封面及歌名/歌手区域通过 `PlayerPresentationHost` 与 `PlayerPresentationCoordinator` 在同一窗口使用实际胶囊锚点，弹簧展开为完整播放界面；下拉时按手势进度缩小，越过阈值弹簧收回，未越过阈值恢复展开。播放队列、上一首、播放/暂停、下一首、进度调整统一调用 `PlaybackStore`。
- 第一版正常启动使用 `MockMusicCatalog` 与 `MockPlaybackService`，首页、我的、搜索、歌单详情及播放队列共享统一模拟数据。搜索页由 `SearchViewModel` 管理查询和分类，`SearchHistoryStore` 管理窗口级历史，支持热搜、联想与结果联动。我的页面使用模拟资料及曲库快照。播放器只模拟队列、进度和播放状态，暂无实际音频输出。
- 通过 `MusicCatalogRepository` 与 `PlaybackService` 约束数据读取和播放命令，业务组件不直接依赖模拟数据实现。后续按需替换成真实服务，将 URLSession 请求、DTO、鉴权、缓存和持久化归入 Core 或业务数据层。Server 接口以[接口文档](../server/apidoc/index.md)为准；账号、播放、下载等跨端业务阅读[跨模块契约](../agents/CROSS_MODULE.md)对应章节。
- 用户 Token 等敏感凭证后续使用 Keychain 管理，普通外观偏好使用 AppStorage。图片上传接入时按根规范实现统一压缩策略。

## 构建与验收

- 用支持 iOS 26.2 SDK 的 Xcode 打开 `PisaMusic.xcodeproj`，选择 `PisaMusic` Scheme 和 iPhone / iPad 模拟器运行。
- UI 调整时可打开 `PisaMusic/App/ContentView.swift` 的 SwiftUI Canvas（Option + Command + Return），选择横竖屏、轻量首页、搜索或搜索结果预览。使用 Canvas 设备选择器切换 iPhone / iPad，静态检查时使用 Selectable 模式。Debug 支持 `--preview-page=library` / `search` / `searchResults` / `player` / `radio` / `discover` 启动参数以便截图。
- 仓库根目录编译命令：

  ```sh
  xcodebuild -project ios/PisaMusic.xcodeproj -scheme PisaMusic -configuration Debug -destination 'generic/platform=iOS Simulator' -derivedDataPath ios/DerivedData CODE_SIGNING_ALLOWED=NO build
  ```

- 基础验收覆盖 iPhone 竖屏及横屏、iPad 横竖屏及分屏窗口，Tab 切换与各自返回栈、迷你播放器展开与队列弹层、浅色/深色和大字体。
- 使用 Xcode 文件系统同步组自动发现 `PisaMusic/` 下的 Swift 文件，构建产物不入库。
