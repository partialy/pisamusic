# 界面、导航与权限

入口见[模块规范](../AGENTS.md)。源码路径沿用模块相对路径或显式仓库路径。

## 屏幕方向

- 「设置 → 外观设置 → 屏幕方向」提供竖屏（默认）和横屏。旧版「自动」按竖屏读取，已有横屏偏好继续生效。竖屏锁定正向，横屏可在左右两侧翻转。
- `AndroidManifest.xml` 将启动页预设为竖屏，`ui/adaptive/PmScreenOrientationController.kt` 在新页面创建前应用用户设置。扫码和锁屏页各自管理方向。
- 全屏播放器的旋转按钮临时改变宿主方向，播放器随页面重建恢复该方向。收起播放页后恢复当前全局设置。
- 验收覆盖横持设备冷启动和返回应用、全新安装和旧版「自动」升级、设置横屏后重启，以及在两种全局方向下手动旋转播放页再退出。

## 大屏横屏页面抽屉

- 窗口 `sw ≥ 600dp`、`w ≥ 680dp` 且横屏时，主宿主内的二级 Fragment 进入[右侧抽屉栈](#二级页面导航)，独立二级 Activity 使用透明抽屉主题 `Theme.Pm.ActivityDrawer`。独立入口走 `AppActivityTransitions.startDrawerPage`、`launchDrawerPage` 或 `startConfiguredPage`，由 `BaseActivity.setDrawerContentView` 承载，并在 `PmActivityEmbedding` 中登记 `alwaysExpand`。手机和竖屏使用原全屏转场。
- 「联系作者 / 消息」（`ImConversationListActivity`）大屏横屏采用微信式单 Activity 一体左右双栏（`layout-w720dp-h500dp-land/activity_im_conversations.xml`，左 `36%` 会话列表 + `1dp` 分割线 + 右 `64%` 内嵌 `ui/im/ImChatFragment.kt` 与空态占位，不依赖系统 Activity Embedding 分屏，彻底消除多窗口闪屏与占位竞态）：左栏支持选中态高亮、作者端搜索与内联切换「历史归档会话」，普通用户首屏自动在右栏展开官方聊天；从顶部横幅或系统通知直达 `ImChatActivity` 时以右侧 `430dp` 抽屉壳托管同一份 `ImChatFragment`（手机/竖屏全屏托管）。`PmActivityEmbedding` 全站统一登记 `alwaysExpand`。启动页、主宿主、横屏播放器、扫码、图片编辑器、全屏内嵌网页、服务拦截与 NFC 中转保持全屏或系统原生行为。
- `SubSettingsFragment`、`SettingsActivity`、`LoginActivity` 默认 `openAsDrawer=true`，其余直接继承 `BaseActivity` 的抽屉页在 `onCreate` 调 `setDrawerContentView`，子类自定义关闭转场覆写 `applyFinishTransition()` 而不覆写 `finish()`，避免打断 `PmActivityDrawer` 300ms 退场动画。
- `ui/adaptive/PmActivityDrawer.kt` 复用 `SideSheetSwipeContainer`，支持点遮罩、右滑及原页面返回按钮关闭，保留页面内可横滑控件的手势。通过 Insets 避让右侧系统区域。窗口切换使用静止动画，全屏遮罩原地从透明线性淡入到目标浓度，关闭时线性淡回透明，只有抽屉内容水平移动。打开和关闭时，遮罩淡入淡出与抽屉滑动各使用 300ms 线性动画。关闭系统过渡动画或 Animator 时，抽屉直接显示和关闭。
- 歌单与三方红心详情在主宿主内打开搜索时，由 `PlaylistSongSearchOwnerFragment` 推入 `PlaylistSongSearchFragment`，大屏 Fragment 抽屉内也使用同一栈。搜索页保存详情 Fragment 标签和关键词，重建后向恢复的详情页订阅歌曲与操作。独立 Activity 继续用 `HostSearchOverlayController` 提供 320ms 进场和 280ms 退场。两条路径共用 `PlaylistSongSearchResults`，空查询隐藏结果，非空查询防抖后在后台筛选并只应用当前查询和快照。歌单搜索、覆盖层和云盘搜索复用 `layout_playlist_song_search_content.xml` 的氛围背景、搜索框、播放栏与羽化列表，云盘继续按系统昼夜模式设置状态栏图标色。我的音乐本地与云盘主 Tab 切换采用 300ms 双向错层滑入淡出，二级 Tab 与工具条采用 260ms 入场。歌单收藏保留页内搜索与来源筛选。
- 全局搜索空关键词入口与云盘搜索在抽屉入场完成后自动弹键盘，关闭抽屉时同步收起已聚焦输入框的键盘。全局搜索带关键词启动继续直接执行搜索。云盘投稿和投稿记录继续使用同一个 ActivityResultLauncher 接收结果，提交变更后刷新云盘列表。大屏验收覆盖遮罩关闭、右滑、搜索结果打开歌单及返回原抽屉，并对照竖屏的原全屏入口。

## 二级页面导航

- 非抽屉布局从主宿主打开歌手主页、专辑详情或三方红心收藏时，通过 `MainSecondaryPageNavigator` 入栈，复用共享迷你播放器与底部内容边距。歌手主页、专辑详情互相跳转时保留上层页面的浏览状态。返回键优先收起行内搜索或搜索覆盖层。
- 保留独立入口的页面通过原 Activity 承载相同页面。打开全屏播放器后进入歌手主页也走原 Activity，返回时回到当前播放器。K、Y、QQ 的红心收藏共用 `ThirdPartyFavoritesFragment`，保留各来源登录检查、缓存、刷新和批量操作入口。
- 首页歌单分类探索、分类列表和歌单详情共用二级栈。返回分类列表保留列表位置，返回分类探索保留筛选和分组位置，页内搜索优先收起。分类列表的加载更多指示和回顶部按钮避开共享迷你播放器。听歌足迹复用共享迷你播放器，抽屉及独立页面继续使用自己的迷你播放器。
- 词图任务共用 `LocalMediaMatchFragment`。主界面内打开时走二级栈和大屏右侧抽屉，纯本地模式在曲库宿主中打开。两个宿主均避让共享迷你播放器。独立设置入口由 `LocalMediaMatchActivity` 承载同一 Fragment。任务、筛选和分页可恢复，退出页面仅停止界面观察，后台任务继续运行。
- 全局搜索与云盘搜索在主宿主内入栈，空关键词等转场结束后聚焦输入框，带关键词的全局搜索直接展示搜索状态。搜索页及各页内搜索弹出键盘时，通过逐帧 IME 动画（同评论输入栏的 `WindowInsetsAnimationCompat` 管线）丝滑顶起共享或独立迷你播放器，收起时平滑落回，并在动画稳态更新列表底部安全留白。从结果打开歌单或歌手后返回时保留结果页。歌曲评论固定保留输入栏，手机二级栈隐藏共享迷你播放器，沿用底栏的大屏抽屉由外壳统一避让，平板顶栏模式的抽屉覆盖底部迷你播放器。全局搜索与评论仍保留独立 Activity 入口。从全屏播放器打开时通过独立页面返回当前播放器。
- 歌单管理与本地歌单管理、歌单曲目批量管理、红心批量管理、歌手和专辑歌曲批量操作（`ArtistSongBatchFragment`）及本地歌单编辑沿用二级栈。批量页面共用 `PmBatchPageFragment` 和 `PmBatchSelectionController`。在手机端，底栏与共享迷你播放器由 `MainSecondaryPageNavigator` 和 `MainBottomChromeController` 按连续隐藏进度同步移动，页内切换隐藏态使用 280ms 补间，反向或离页从当前进度接续。转场帧由宿主统一通知底栏磨砂刷新，已淡出的迷你播放器跳过重采。「我的」界面本地歌单支持长按直达 `LocalPlaylistManagementFragment`，在列表提交完成后预选并定位该歌单。编辑保留封面选取与统一压缩、草稿退出确认和保存后返回。列表和详情继续通过歌单数据流接收变更。
- 单曲「更多」底部面板为支持评论的歌曲显示「查看评论」。操作在面板关闭后通过已有歌曲在线动作打开评论页，复用原曲身份校验及评论页的导航回退。
- 二级 Fragment 导航栈全局默认转场已切换为 `HyperOsSpringSlideTransitionSpec`（500ms 线性时间轴驱动二阶物理弹簧、4:1 前后视差、最大 50% 纯黑遮罩、前景物理屏幕圆角裁剪与结束后 Outline 精准还原）；重型异步列表页（KG/WY/其他音源歌单详情、歌手主页、专辑详情、三方红心收藏、歌单分类探索、分类列表、听歌足迹、歌曲评论）通过 `SecondaryEnterTransitionDeferrer` 统一支持 80ms 入场门控及动画期间重型渲染顺延/按 key 合并落地。
- **大屏横屏通用 Fragment 右侧抽屉**共用 `R.id.secondaryPageContainer`，位于导航栏和迷你播放器下方。抽屉宽 `430dp`、最大为窗口的 90%，左侧圆角为 `20dp`，纯黑遮罩最大透明度为 `0.24`。入退场和手势复位沿用 HyperOS 弹簧，栈内切换由抽屉外壳负责裁圆角。抽屉复用 `SideSheetSwipeContainer` 的手势仲裁，右侧安全区只由外壳消费一次。
- 主宿主的二级 Fragment 和栈内歌单搜索共用该容器。入口可传 `allowInTabletDrawer = false` 保留大屏根入口的独立 Activity，栈内仍支持深跳。抽屉内的页面保留当前主屏系统栏图标色。此前移除的排行榜、网易云歌手榜、新碟上架、云盘搜索与三方红心薄壳由主宿主直接入栈。
- 点遮罩、右滑和切换主 Tab 前均检查栈内退出确认。取消保留原页，确认后接续原操作。整栈退场开始即禁用抽屉内容输入，并从保存状态排除退场页面。重建后仅栈顶页面可见。
- 底部浮动栏和迷你播放器随抽屉平移，磨砂按转场帧统一刷新。较窄窗口或经典底栏导致横向重叠时，抽屉外壳统一缩短内容区，覆盖列表、评论输入和批量操作栏。页面继续自行处理系统栏和输入法留白。
- 大屏验收覆盖未保存的歌单修改后点遮罩、右滑及切 Tab，退场中旋转重建，窄窗口评论输入和批量操作，以及深色模式三方红心的宿主导航栏图标。
- 迷你播放器卡片（`MiniPlayerCardView`）清零原生 `CardView` elevation，统一通过父容器 overlay 复用 `PmCapsuleOuterShadow` 外镂空双层柔光阴影（与底部悬浮岛、左侧导航栏完全对齐昼夜参数，液态玻璃模式内缩轮廓，磨砂背景采样期间自动避让以免阴影污染玻璃内部）。

- 全局搜索提交后清除输入框焦点并收起键盘。系统返回优先收起可见键盘或恢复大屏搜索折叠的顶栏，其余情况直接交给页面导航。

## 设置导航

- `SettingsActivity` 承载设置首页和子页，入栈和返回复用 `MainSecondaryPageNavigator` 的 HyperOS 弹簧转场。大屏作为一个设置抽屉打开，抽屉内部共用同一 Fragment 栈。当前页面保持 Resumed，栈底保留浏览状态，旋转或主题重建后恢复页面栈。
- 设置搜索、快捷动作、侧栏和播放器等外置入口通过统一路由携带页面与定位参数。首次打开即可展示目标 Fragment，返回时先回设置首页。个人资料使用 `AccountProfileActivity`，登录和系统授权继续走各自入口。
- 验收覆盖外部直达、设置搜索定位、嵌套返回、关闭系统动画、横屏、旋转重建和主题切换，并检查下载目录、蓝牙授权和导入导出等结果仍由发起页面接收。

## 大屏布局

- `ui/adaptive/PmAdaptiveMetrics.kt` 统一计算窗口断点、网格列数和侧边弹层尺寸。首页推荐、「我的」和云盘按可用宽度调整布局，设置主页支持双栏。Activity 分栏规则由 `ui/adaptive/PmActivityEmbedding.kt` 集中注册，业务弹层按窗口宽度复用 `ui/dialog/PmSideSheetDialog.kt`。
- 平板横屏（`layout-w720dp-h500dp-land/fragment_mine_refreshed.xml`）「我的」页面采用纯氛围无头图设计，顶栏左侧静止显示「我的」并在滚过名片区后 200ms 交叉淡变为迷你头像与昵称，右侧提供直跳 `SearchActivity` 的搜索胶囊、通知与侧栏入口；统计区居中展示收藏曲目（仅本 App）、自建与收藏歌单、本地与已下载三项；下方歌单区支持 4–6 列 1:1 封面画廊（`computeMineTabletGallerySpanCount`）与紧凑双列切换，并由 `SettingsPrefs.isMineTabletPlaylistGridMode` 持久化。
- 平板横屏（`layout-w720dp-h500dp-land/fragment_home_refreshed.xml`）首页采用 `56dp` 顶栏与 `36dp` 左右内容边距：左侧为「首页」标题 + `ui/widget/PmGlassSegmentedTabs.kt`（复用底部悬浮岛原生液态玻璃引擎：API 33+ 且开启「液态玻璃」时接入 `PmFeatheredGlassView.liquidGlassEnabled` AGSL 透镜、`PmBottomNavLiquidDroplet` 溢出折射水滴、`PmLiquidDropletPhysics` 6 通道解析弹簧物理与 `PmGlassLightController` 重力感应动态高光，支持 3 态外观自动切换、精准 `wrap_content` 测量、点击水滴滑行、手指按压左右拨动及 `ViewPager2` 手势滚动速度驱动联动，并支持 `setTabBadgeVisible` 槽位右上角红点；「毛玻璃」/「经典」模式或低版本回退标准指示器；`推荐 / 云盘 / 歌单广场`），右侧为搜索胶囊、站内通知（含未读数）与侧栏入口（含红点/气泡）；推荐页焦点区在宽屏横屏（`w ≥ 720dp` 且 `h ≥ 500dp`）下改为「每日推荐 Lottie 大卡 + 音乐空间 + 雷达歌单」三卡同行左右并排（副卡为左上图标 + 左下标题/副标题）。云盘、歌单广场与发现页通过 `PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding` 统一在平板横屏下对齐 `36dp + 系统横向安全区` 左右边距基线。
- 平板横屏发现页（`layout-w720dp-h500dp-land/fragment_discover_{native,checkin,faq}.xml`）完整镜像首页 `56dp` 顶栏、`36dp` 边距与 `PmGlassSegmentedTabs`（`发现 / 签到 / FAQ`，签到未签红点实时同步至索引 `1`）；Tab 0 发现流由 `ui/discover/nativeui/DiscoverAdaptivePlanner.kt` 驱动 1A 高度亲和智能配对 Bento（按 `Banner + 一起听`（`172dp` 等高、轮播指示点内嵌卡片底部）、`萤火 TOP3 + 听歌足迹`（`296dp` 等高）、`热搜 + 常见问题` 三组亲和配对同排 `1+1`，搭档被 Admin 关闭时孤卡自动回退全宽；公告、服务 `1×4`、跨源新歌 `3` 列纵向网格占满 2 列）；Tab 1 签到采用 `0.92 : 1.08` 左右双栏（左 7 天连签 Hero + 双直达卡 + 规则，右 `20dp` 圆角当月日历卡片，流水弹窗继承 `560dp` 居中限宽）；Tab 2 FAQ 抽离 `ui/discover/qa/QaDetailPanelController.kt` 由手机弹窗与平板右栏共用，采用顶部单行工具栏 + `40% : 60%` Master-Detail 左右分栏（左列表选中高亮，右栏常驻 PmDoc 正文、楼中楼评论与底部 `@回复` 输入栏并适配软键盘 Insets）。
- 通用对话框 `ui/dialog/PmSlotDialog.kt` 在大屏横屏下把窗口宽度收敛到 `480dp`（链接导入等弹窗适用）；手机端依据 `R.bool.pm_activity_drawer` 保持原 `WRAP_CONTENT` 行为。
- 横屏播放器使用 `res/layout-land/`，由 `ui/player/controller/PlayerLandscapeImmersiveController.kt` 管理自动沉浸、空白处点击切换和精简播控。沉浸切换期间保持封面和歌词区域尺寸。
- **大屏横屏侧栏按钮形变悬浮卡片**：`isTabletSecondaryDrawerMode()` 下点击首页/FM/发现/「我的」右上角菜单按钮不再整页推走，改为由 `ui/drawer/TabletMorphDrawerOverlay.kt` 以单元素 GPU 裁剪容器承接按钮→轻磨砂悬浮卡片无缝形变（复用 `Spring1D` 与 `PmCapsuleOuterShadow`：点击 `90ms` 浮起外投影 → 前 `35%` 按钮实底淡为实时磨砂玻璃、三条杠缩放渐隐、角标提前隐去 → 进度 `≥ 88%` 触发 `TabletMorphDrawerContentAnimator` 四段显现：头像+扫一扫 → 四宫格微波浪 → 横栏逐行 → 底部四键 1-2-3-4 弹性依次入场）。主画布原地压暗轻遮罩（`tabletMorphDrawerScrim`）。沿用悬浮底栏的大屏窗口继续左移底部悬浮岛与迷你播放器，平板顶栏模式由形变卡片覆盖固定在原位的导航及播放控件。关闭侧栏时内容速隐后逆向缩回圆形、三条杠复现、阴影消散粘回页面。手机端与平板竖屏保持原有 `MainDrawerRevealLayout` 行为。
- **平板横屏顶部三段悬浮导航栏、常驻宽幅迷你播放器与平铺搜索页（`values-w720dp-h500dp-land/tablet_top_nav.xml`）**：
  - 由 `PmAdaptiveMetrics.isTabletTopNavMode(context)` 与 `R.bool.pm_tablet_top_nav` 统一控制，仅平板横屏（`w ≥ 720dp && h ≥ 500dp`）生效，手机竖屏/横屏保持原底部或左侧栏。
  - 顶部壳层由 `MainActivity` 统一托管（`TabletTopChromeHost`）：居中 `ui/widget/PmTabletTopNavBarView.kt`（左侧占位「三条杠」+ 纯文字 `首页 / FM / 发现 / 我的` 无上方图标 + 搜索图标，支持点击/拖动/300ms 长按呼出设置，复用 `BottomNavEffect` 磨砂/液态玻璃/经典与重力感应高光）；右上角保留两个 `42dp` `ui/widget/PmGlassIconOrbButton.kt`（站内通知含未读气泡 + 侧栏菜单，侧栏点击以 `morphAnchorView` 无缝形变展开 `TabletMorphDrawerOverlay`）；左上角各主页去掉大标题与旧右侧按钮，保留跟随居中材质的 `PmGlassSegmentedTabs`（含 300ms 长按设置，「我的」静止留空、滚动后浮出胶囊头像）。
  - 首页、FM、发现的左侧分段器与居中导航共用 `ui/widget/PmTabletTopTabStyle.kt`，包括 `42dp` 胶囊高度、`14.5sp` 文字、`4dp` 指示器内距、玻璃材质与昼夜阴影。按实际宽度避让居中导航，放不下时整条分段移到第二行，页面留白和磨砂随之加高。「我的」昵称在左侧剩余宽度内省略。居中导航和右侧圆钮的背景刷新按顶部采样区域筛选，同帧通知合并。
  - 底部 `layout-w720dp-h500dp-land/home_mini_player.xml` 为主宿主常驻居中播放器，高 `58dp`，宽度取居中导航胶囊实测可见宽度的 `1.68` 倍，受窗口横向边距限制。支持收藏、切歌、播停、播放模式、歌曲更多操作与播放队列。共用该布局的入口按接入能力显示收藏和更多，材质沿用现有底盘设置（跟随底栏/气泡水/经典）。
  - 平板顶栏模式下，`mainDrawerStage` 在页面及其阴影层上方放置二级 Fragment 抽屉和形变卡片，页面遮罩仍负责处理卡片外的空白区域。打开、关闭或拖动抽屉时，顶栏、右上角按钮和迷你播放器在下方原位显示。抽屉内容按系统栏和输入法留白。
  - 大屏顶层平铺搜索页（`MainTopLevelDestination.SEARCH` + `R.id.searchContainer` + `SearchFragment.ARG_TABLET_TOP_LEVEL`）：居中限宽 `880dp`，猜你喜欢 3 列、热门搜索在 `780dp` 以下 4 列，达到 `780dp` 为 5 列。现有横向音源条 `searchSourceCapsuleStrip` 移入 `searchTopChrome`，供发现、联想和结果共用。聚焦或弹键盘时顶部导航与右上角圆钮向上收起（`280ms`），搜索框上移，空输入右侧显示「完成」，迷你播放器由键盘覆盖。切出平板顶栏模式时通过普通二级搜索恢复关键词、音源和结果分类。首次和复用入口共用指定音源校验，指定音源不可用时提示并取消本次搜索。
  - 大屏顶栏模式下 `BottomNavStyleSettingsBottomSheet` 仅展示生效项（导航栏效果、动态边缘高光、迷你播放器底盘与触感反馈），隐藏手机专属样式/位置/折叠配置。

## 导航栏焕新 V2 与通用聚焦式功能引导 PmFeatureGuide V1（2026-12-15）

- **通用聚焦式功能引导（强制复用）**：位于 `pm/app/src/main/java/cn/partialy/pm/ui/guide/`（`PmFeatureGuide`、`PmFeatureGuideOverlay`、`FeatureGuideSpec`、`FeatureGuideMaskView`、`FeatureGuidePositioner`、`FeatureGuidePrefs`、`FeatureGuideCoordinator`、`FeatureGuideMotion`）。后续所有新功能聚焦式遮罩引导统一复用 `PmFeatureGuide.show()` / `complete()`，禁止在业务页面自行实现遮罩或截屏高亮。组件挂载于 Activity 根级 `decorView`，原生 Canvas + `EVEN_ODD` 真实 View 镂空（多目标 `Path.Op.UNION` 合并防重叠反色），支持 `BlockAll` / `PassThroughTarget` 真实手势透传、上/下/左/右/自动定位与指向箭头、Insets 安全区、昼夜主题及独立 `pm_feature_guides` 持久化（仅用户确认/关闭/返回/业务完成记录，切后台/销毁不误标）。Debug 页 `DevDebugFragment` 提供单目标透传预览、多目标拦截预览与引导记录重置入口。
- **导航栏焕新 V2**：`PmFloatingBottomNavView` + `MainBottomChromeController` + `TopLevelPageTransitionController` + `BottomNavStyleSettingsBottomSheet` + `BottomNavFeatureGuide`。配置版本号 `bottom_nav_config_version = 2` 执行一次性迁移（老版本首次升级与全新安装均只迁移一次为：单岛、迷你播放器非常驻、封面长按打开播放界面、点击/长按/拖动触感全开；迁移完成后用户主动切回经典或改任意项均不再被重置）。经典/单岛/双岛底栏全部支持 300ms 长按呼出「导航栏设置」Sheet；点击底栏切换「首页 / 发现 / 我的」时由 `TopLevelPageTransitionController` 驱动与首页顶栏分段器同款的 `320ms` `MAC_DOCK_EASE` 横向推入/推出整页过渡（支持首次挂载 `OneShotPreDrawListener` 防掉帧、中途折返按剩余距离无缝接力及每帧同步重采底部液态玻璃/磨砂，且非液态玻璃悬浮岛指示器对齐点击果冻缩放脉冲）；设置内所有分段器采用「左标题 + 右分段器」布局，常驻开启时「打开播放界面」置灰且点击提示无需设置。底栏首次焕新引导（`bottom_nav_refresh_v2`）在 `MainStartupCoordinator.onStartupFinished` 且无启动弹窗/权限请求/跳转动作/侧栏遮挡时以 `PassThroughTarget` 展示，长按打开设置时调用 `BottomNavFeatureGuide.complete()` 永久收口。

## 离线曲库与工具

- LocalMainActivity 在同一宿主保留 LocalLibraryFragment 与 LocalToolsFragment。曲库顶部只保留「本地」标题，已下载歌曲独立页已移除。右上角更多菜单保留导入文件夹、扫描歌曲和编辑列表，新增「设置」打开离线工具。工具页左上角与系统返回均回到曲库。
- 工具页与曲库切换统一复用 `HyperOsSpringSlideTransitionSpec`（500ms 物理弹簧、4:1 前后视差、最大 50% 纯黑遮罩与前景物理圆角裁剪），支持中途折返平滑过渡及系统关闭动画。`LocalMainMiniPlayerController` 管理系统栏安全区和迷你播放器磨砂。曲库和工具共用固定播放器位置。
- 验收覆盖更多菜单四项入口、手势和三键导航、横竖屏、搜索后进入并快速返回、工具页旋转恢复、纯黑露边与圆角，以及队列关闭后播放器位置。

## 底栏效果

- 「外观设置」与长按底栏打开的「导航栏设置」共用 `SettingsPrefs.BottomNavEffect`，可选磨砂、液态玻璃、经典。默认磨砂。旧开关开启映射为磨砂，关闭映射为经典。设置改动即时刷新底栏，外观设置返回首页时热同步。
- 手机端的滚动磨砂顶栏、磨砂导航栏、跟随底栏的迷你播放器及其设置预览共用 `pm_glass_surface`。浅色为约 94% 覆盖的乳白色，深色为约 90% 覆盖的深灰色。底层文本仅保留淡轮廓，导航选中水滴采样外部背景时也使用同一底色。顶栏沿用原有模糊半径、滚动阈值与底部羽化。
- 单岛和双岛在 API 33+ 使用 1:1 原生分辨率的 `PmBottomNavLens` 绘制 Regular 高透透镜（逆幂折射压缩环、轻量边缘柔化、三通道物理色散、Vibrancy 提饱和、浅/深色逐像素自适应染色及对角双瓣边缘亮线），移除静态 1dp 描边，复用 `PmFeatheredGlassView` 的失效通知、自身分支排除和播放页转场偏移。API 31–32 使用实时磨砂，API 29–30 使用原有降级底色。焕新布局的经典通栏在选液态玻璃时沿用磨砂，继续响应边缘羽化。经典效果使用实底。
- 单岛长胶囊、双岛长胶囊和封面圆岛显式启用底栏专用材质，背景采样模糊为 1.4dp。底盘和水滴通过 `PmBottomNavGlassShape` 共用距离场、亚像素边缘覆盖及交互态细边高光和色散强度。底盘覆盖带略内收，外投影沿同一轮廓对齐；圆弧与直线相切处平缓过渡折射和高光法线。
- 液态玻璃模式下，顶层 `PmBottomNavLiquidDroplet` 用 1:1 AGSL 绘制选中水滴。静止态仅录制目标底栏并轻抬底色。按压、切换和拖动时，水滴按局部包围盒录制外部背景及底栏，保留膨胀溢出、中心微放大、两端挤压回弹，以及单岛滑过中央黑胶封面时的收拢淡化。磨砂档复用选中水滴，Android 13 以下使用 Canvas 磨砂透镜，经典档沿用 `PmBottomNavIndicator`。
- `PmLiquidSpringPhysics` 同步驱动水滴与长胶囊底板。按压时底板四周轻微扩张，拖动时随横向位移有限度偏移，松手回位。点按切换只触发一次居中扩张脉冲。底板和外投影使用同一个变换，按变形后的实际区域采样。图标、标签、点击区域与双岛封面圆岛使用原布局坐标。
- 「动态边缘高光」由 `SettingsPrefs.isBottomNavLiquidSensorHighlightEnabled` 控制（默认开启），外观设置与导航栏设置双入口联动，仅单/双岛 + 液态玻璃 + API 33+ 可用。`PmGlassLightController` 以引用计数共享重力传感器，仅首页前台可见时注册；切后台、省电模式或系统关闭动画时自动停用并回归默认对角光源。
- 验收时检查两处入口的选择同步、动态边缘高光开关、浅深色、单岛与双岛、单岛穿越中央封面、经典通栏、快速滚动、播放页转场及 Android 13 以下降级。底栏材质改动使用同设备、同页面及固定光源的原始 PNG 对比弧顶接缝、背景细节和选中态边缘，并实机检查拖动形变与松手回弹。

## FM 控制台

- 大屏横屏首行由 `HomeFmWideLayoutBinder` 按实际窗口安全宽度、`720dp × 500dp` 断点布局。收音机等比例缩至可用宽度约一半，最大 `500dp`，右侧复用当前源的快捷控件。K 为三列场景波段，Y 为三张纵向横排场景卡，Q 为完整猜你喜欢歌曲列表；精选、分类、BPM、每日风格和相似推荐继续在下方展示。窄窗口恢复原有顺序，保持同一套收音机、播放状态与点击回调。
- Y 源每日风格由 `HomeFmWyStyleBinder` 展示五个维度文字 Tab 与当前维度的完整彩色文字卡网格。复用 `PmAnimatedTextTabs`、`FmCompactCardGrid` 的尺寸断点与等宽末行规则，按稳定标签 ID 配色，适配日夜主题，红色细描边标记正在收听的风格；切换维度仅改变展示，点击风格仍走现有 FM 播控。
- 每日风格选中后需使用有效网易会话，`FmFeedRepository` 串行调用 `/recommend/category/set?category=<分类ID>&tags=<标签ID>` 和 `/recommend/category/songs`，验证响应 `data.tags` 的分类及标签再替换固定播放队列。该设置属于网易账号偏好，同账号不同服务实例共享；请求禁止缓存，账号变化或标签不匹配时停止替换。成功启动后更新选中态。
- K 源场景波段使用 `HomeFmKgConsoleBinder` 和 `item_fm_k_scene.xml`，手机竖屏三列，每个场景按主题展示上游 `home_icon_url` / `home_icon_dark_url`，独立 `icon_url` 位于右下角。缺素材时显示本地文字和图标，选中态蓝色描边。
- 精选频道复用 `HomeHorizontalStripRecyclerView`、首页推荐歌单行数及卡宽规则。方形封面、下方频道名，条带延伸至窗口安全边缘，展示完整推荐目录。
- 分类电台复用文字 Tab 动画 `PmAnimatedTextTabs` 与内部 `ViewPager2`，每个分类完整展示双列无框频道列表，大窗口增加列数。按分类条目数计算分页高度，纵滑由外部 `NestedScrollView` 处理。`FmCategoryGestureHost` 将分类区横滑留在内部分页，即使到达首尾也不触发顶层音源切换。验证标签点击、双向滑动、长短分类切换、纵滑到底和音源 Tab 横滑。

## 原生快捷动作 V2（2026-12-13）

- 快捷动作模块位于 `pm/app/src/main/java/cn/partialy/pm/action/`：`PmActionSchema.kt` 由 `shared/pm-action/generate.mjs` 生成，`PmActionProtocol.kt` 校验 `paramConstraints` 与 `valuePlatforms`，`PmActionRegistry.kt` 统一收口 `supports()` 与 `execute()`，杜绝声明支持但无运行态实现。
- 路由按职责拆分：`PmPageActionRouter.kt` 覆盖 50+ 页面与合法 `tab`（核心导航经 `MainActivity.openNavigation()` + `MainNavigationRequest` 单次消费，兼容经典与焕新布局；独立 Activity 复用 `start()` 与 `AppActivityTransitions`）、`PmDialogActionRouter.kt` 覆盖 15 个 Sheet/弹窗、`PmSettingActionRouter.kt` 复用 `SettingsNavigator` 精准滚动高亮、`PmFaqActionRouter.kt` 直达指定 FAQ 详情。
- `PmActionOverlayCoordinator.kt` 统一管理公告 `AnnouncementDetailBottomSheet` 与问答 `QaDetailBottomSheet` 触发覆盖型弹窗时的临时隐藏、滚动位置保留、关闭后恢复，以及防重入；临时隐藏期间不自动确认公告已读。

## 规范导航与 UI 复用

- 通用线框图标使用 24dp / 24×24 视口，描边端点与连接处使用 round。向下折箭、云上传、加号、减号、圆圈警告、搜索分别复用 `ic_chevron_down_24`、`ic_cloud_upload_24`、`ic_add_24`、`ic_minus_24`、`ic_warning_24`、`ic_search_24`。按场景在控件上设置着色，搜索图标也用于焕新底栏。
- **图标响应式着色与 `tint` 规范（强制）**：通用单色矢量图标（`res/drawable/ic_*.xml`）统一使用响应式颜色 `@color/colorOnSurface`，禁止在图标 XML 中写死纯白（`#FFF` / `@android:color/white`）、纯黑或局部业务色。仅两类特例允许保留自有颜色：① 固有语义彩标/特殊状态色（如一起听绿色信号柱 `ic_listen_together_equalizer`、实心红心 `ic_love_fill_24`）；② 直接传给系统媒体通知 `CommandButton` 的图标（`ic_love_24`、`ic_notification_lyric_*`），因 `@color/colorOnSurface` 指向 `?attr/colorOnSurface` 无法脱离 App 主题被 SystemUI 解析，保留独立可加载的 `#FF000000`。所有需要特定颜色（如深色底纯白、品牌高亮、状态色）的引用处，**必须**在控件侧显式通过 `app:tint` / `imageTintList` / `setColorFilter` 着色，禁止依赖图标自带颜色省略 `tint`。
- 收藏空心与实心分别用 `ic_love_24` 和 `ic_love_fill_24`，媒体通知使用可独立加载的黑色空心图标。歌词开关统一复用两枚 `ic_notification_lyric_*`。通用音符统一用 `ic_music_note_24`，详情气泡使用 `ic_detail_24`，提示继续使用各状态图标。勾选和圆头叉号共用 `ic_check_24`、`ic_close_24dp`，聊天按发送、已读与失败状态着色。上下左右折箭分别使用对应方向的资源，锚点弹层直接切换开关状态的方向，房子轮廓和门复用 `ic_nav_home_24`。播放器主题「经典无底」使用现有 `ic_pm_icon`。

- 本文件只维护手机端实现规则；PC、Admin、Server 规范见[根模块索引](../../AGENTS.md)。
- 修改跨端接口、账号、同步、分享、一起听、发布等公共行为时，按需阅读[跨模块契约](../../agents/CROSS_MODULE.md)对应章节；后端修改另读 [Server 入口](../../server/AGENTS.md)。
- 手机端新页面与界面重构的视觉、配色、淡蓝白顶底渐变、双范式顶栏磨砂/边缘羽化及外观设置联动规范，以 [UI 设计规范](../UI_DESIGN_SPEC.md)（`pm/UI_DESIGN_SPEC.md`）为准；「设置 → 外观设置」顶部新增【整体设置】分组，维护「本地模式优先」开关（默认关闭；开启后启动跳过联网与最小等待直接进入纯本地模式，手动「重连」仍正常联网）与「[屏幕方向](#屏幕方向)」；同时继续维护【启动页配色】（`SettingsPrefs.SplashColorScheme`：晴空蓝 `Sky`[默认] / 丁香紫 `Violet` / 翡翠绿 `Emerald` / 珊瑚红 `Rose`）、「顶栏磨砂」开关、「底栏效果」（见[底栏效果](#底栏效果)）；「设置 → 播放器设置」维护【迷你播放器】独立分组（「迷你播放器底盘」3 模式：跟随底栏[全新默认，磨砂/液态玻璃完全对齐底栏材质与传感器高光、经典用实底] / 气泡水[原气泡水 + 2× 清透微模糊磨砂底层] / 经典[简约实底]，兼容旧 5 模式及旧布尔开关迁移；长按底栏的「导航栏设置」同步提供该分段器并在选气泡水时露出色调与高级设置快捷入口；「气泡水色调」冰川气泡蓝 / 薄荷苏打 / 蜜桃汽水 / 跟随封面主色 / 自定义；「气泡水高级设置」含头部 52dp 模拟预览、色调与双色选取、6 项物理参数、30/60/90/120/不限渲染帧率（默认 30fps）及定时波纹频率（较快 3s / 推荐 5s / 较慢 8s / 关闭，仅实际播放时从封面位置定时扩散，暂停或缓冲时重置计时，手动点击水波不受影响））、「边缘羽化」开关与 `10–40dp`「羽化程度」设置。原「布局模式」与经典布局已于 2026-12-20 清理，统一使用焕新布局（复用 `PmFeatheredGlassView` / `PmTopAmbientBackdropView` 与 `SettingsPrefs`）。
- 新构建 `pm` UI 界面、弹窗、表单、列表行、按钮、开关、卡片等视觉或交互单元前，先查看 [组件索引](../components.md)；有同款或近似 UI 时优先复用对应 layout、drawable、style、Kotlin 封装或交互模式，只有没有合适参考时才新建，新建可复用 UI 后同步补充该索引。
- 三方账号管理的未登录行在 48dp 头像区内居中显示 `FireflySourceSegments` 彩标。已登录行与账号菜单使用圆形账号头像，加载中、缺失或失败时使用 Pisa Music 品牌图标 `ic_pm_icon`，状态标签由 `SongSourceTagBinder` 绑定。
- 全页和内容区的状态统一复用 `PmStateIllustrationView`（纯插画）、`PmStateMessageView`（插画＋空态文案）、`PmPageErrorView`（页面错误＋操作）。列表成功无数据用 `LIST_EMPTY`，有效查询或主动筛选无匹配用 `SEARCH_EMPTY`，未筛选的收藏为空用 `FAVORITE_EMPTY`。明确网络断开、DNS、连接或超时失败用 `NETWORK`，业务、HTTP、配置和其余失败用 `ERROR`。首屏加载完成后才判断空态；有内容时保留内容，刷新失败或分页失败沿用轻提示或页脚。
- 五类插画使用同名 `res/raw` 与 `res/raw-night` Lottie JSON。画布透明，仅保留图形，文案和操作由原生控件渲染；列表内推荐 112dp，独立内容区 152dp，全页错误 184dp。可见才加载/循环，离屏暂停，关闭系统动画显示静帧。具体入口和保留的交互见[状态接入清单](../components.md#pm-状态接入清单)。

本文件用于指导 Codex / Claude Code 在 `pm/` 手机端 App 项目内协作。外层总规则见 `../AGENTS.md`。

- 少量固定互斥选项需要滑动选中胶囊时必须复用 `PmSegmentedControl`；与横向独立筛选胶囊 `PmCapsuleStripView` 区分，尺寸及主题资源使用 `PmSegmentStyle` 配置，可选 `PmSegmentTagStyle` 彩色短标签。默认 `autoSelect = true`（点击或拖动松手后由组件自动调用 `setSelectedId` 驱动动画并回调 `onItemSelected`）；需要业务校验、权限检查、异步拦截或状态单向驱动时显式设置 `autoSelect = false` 并由业务决定是否调用 `setSelectedId`（未变更时拖动自动吸附回原项）。保留原版选中胶囊样式与 240ms 滑移过渡，并支持按住当前选中胶囊横向拖动跟手切项。萤火授权使用 44dp 全宽、明细筛选 32dp，KG/WY/QQ 标签及列表共用 `FireflySourceSegments`。统一使用 Compact 28dp、Standard 32dp、Large 44dp 样式；多项或大字体采用横向滚动自然宽度；禁止新增独立 MaterialButtonToggleGroup 或手动选中背景分段器，页面级 ViewPager2 文字 Tab 及独立筛选条继续使用原组件。

## BottomSheet 高度与确认交互（强制）
- 带固定确认、保存、取消等操作栏且内容可能超高的 Sheet 统一使用 `PmSheetLayout`，直接滚动子项标记 `android:tag="pm_sheet_body"`，其余直接子项先测量并保留自然高度；底部胶囊按钮保持 44dp。短内容仍 wrap_content，长内容只收缩滚动区。不得在 post/GlobalLayout 中读取已被裁切的底栏高度反推列表高度。
- Sheet 上限由 `PmBottomSheet.configureExpanded` / `PmBottomSheet.bindIme` 或现有窗口控制器按可用窗口高度动态处理，导航栏 Insets 不得重复设置监听或累计 padding。输入型 BottomSheet 必须显式通过 `PmBottomSheet.bindIme` 声明所有权：矮 / `wrap_content` 表单用 `SHEET_WHOLE_TRANSLATE`（整卡逐帧上移，禁止内部按钮再叠加平移），高 / 固定高带底部输入栏用 `SHEET_INTERNAL_COMPRESS`（在 `design_bottom_sheet` 层接管 Material 1.12.0 `DISPATCH_MODE_STOP` 回调，外壳仅扣状态栏、内部通过 `MAX_WITH_NAV` padding + `PmSheetLayout` 压缩 `pm_sheet_body`）。小屏、横屏、键盘、大字体和动态长内容需检查底栏可达性。强制启动弹窗不得因按钮裁切失去操作路径；动态多按钮底栏在物理高度不足时独立可滚动。
- 聊天长文编辑 `ImExpandedComposerBottomSheet` 通过 `PmBottomSheet.createDialog(dragHandle = expandedHeader)` 将拖动起点限定在头部，编辑区上下滑动交给输入框。收起入口为头部下拉、系统返回和顶栏收起按钮。
- 萤火计划和 KLAUTO 的短信登录共用两行表单，手机号独占一行，短信验证码与发送按钮同排。`PmSmsLoginSheet` 与兑换码中心共用 `PmBottomSheet.bindIme(..., SHEET_WHOLE_TRANSLATE, maxHeightFraction = 0.85f)` 整卡逐帧跟手避让（禁止内部确认区二次平移），并由 `PmImeActions` 收起键盘；`PmSheetLayout` 优先为确认按钮保留底部空间。手机号用下一项跳转验证码，验证码的完成键复用确认操作。
- 清空搜索历史使用通用 `PmMinimalDialog`，危险确认按钮使用 `pm_dialog_danger`，取消不修改历史。

## 品牌加载动画（强制）
- 所有 PM 原生业务等待态（首屏、列表、分页、投稿、登录、弹窗、请求、图片加载及按钮等待）统一复用 `ui/widget/PmLoadingAnimationView`，资源为昼夜同名 `raw/pisamusic_loading.json` / `raw-night/pisamusic_loading.json`。轻加载用 `PmMessage.loading()`，阻塞任务用 `PmLoadingDialog.show()`；不得再新增不确定进度的系统 ProgressBar、CircularProgressIndicator、旋转 loading 图标或自造普通转圈。
- 动画仅在可见时加载、循环；不可见、离屏、宿主销毁时停止，系统动画关闭或解析失败使用静态回退。列表保留原有空态、错误态与分页行为。真实百分比（下载、上传、配额、容量、播放进度）及播放控件自身状态不当作普通页面加载；下拉刷新必须使用 PmBrandSwipeRefreshLayout，保留系统手势及刷新位置契约。
- 换源解析使用 `PlaybackSourceStateStore.loading` + `MusicController.playbackSourceLoading` + `App.observePlaybackSourceLoading()` 进程级监听并调用 `PmMessage.loading(R.string.pm_source_loading_message)`，延迟 200ms、请求 ID 隔离、finally 清理；已授悬浮窗权限时跨 Activity 切换持续展示不闪烁，切后台隐藏、回前台自动恢复；不为启动静默恢复和后台缓存弹提示。
- 新增或重构加载 UI 后必须全局检索 ProgressBar、CircularProgressIndicator、ic_loading_loop_24、旋转动画及 CSS spinner，按用途确认是否为业务等待态；业务等待态不得引入非品牌转圈。Gradle preBuild 执行 verifyBrandLoadingUsage 检查原生普通进度圈。内置 H5 的 Message 加载统一使用 assets/shared/brand-loading.js 与离线 Lottie Web；更新原生品牌 JSON 时同步生成 brand-loading-data.js，不使用 CDN。

## 开发规范

- 优先组件化、模块化，避免把业务堆进 Activity / Fragment。
- ViewModel 负责 UI 状态和调度，Repository 负责数据来源，播放器逻辑放在 `player/`。
- 提取重复逻辑，一个方法只做一件事。
- 中文注释保持可读性，避免无意义注释。
- 单文件尽量不超过 1000 行；大型 Activity、Fragment、Adapter、工具类要拆分。
- 新增音乐源时，需要同时包含模型、API、Repository、搜索映射、播放地址解析和 UI 来源标识。
- 搜索页联想与热词固定使用酷狗，所选音源用于提交后的搜索结果。`SearchViewModel` 每次输入先取消旧 `suggestionJob`，清空输入或提交时清空提示。`KgRepository.getLinkKeyword` 必须传播 `CancellationException`，不得恢复吞掉取消或阻塞式 Cookie 请求。搜索页音源当前项和下拉选项统一复用 `SongSourceTagBinder` 的 K / Y / W / WN / Q / S / M / 千 / 5 标签，不展示“小蓝 / 小红 / 小黄”。
- KG 联想通过 `KgSearchSuggestionResponse` 统一生成提示文本。新版使用未命名分组的 `RecordDatas[].HintInfo`，旧版使用 `data.lists` 的曲名，按上游顺序去空和去重。提交后的单曲搜索沿用原搜索模型。
- 搜索的单曲和歌单结果复用尾部药丸分页项。滚动到尾部与点按加载更多共用 ViewModel 的在途请求门闩，成功后推进页码，失败保留已见结果并由尾部按钮重试。实际向下滚动才触发自动分页，首屏内容不足时也可手动加载。
- 保持系统后端 Retrofit client 与第三方音乐源 client 分离，不要把系统 AES-GCM 拦截器混入 KG / WY / KW。

## 验证要求

- Android 构建：`.\gradlew.bat assembleDebug`
- Android 单元测试：`.\gradlew.bat testDebugUnitTest`
- 涉及 Release 配置或签名时再运行 `.\gradlew.bat assembleRelease`
- 涉及后端契约时，配合 `../server/` 验证 `/api/health`、`/api/config/check-update`、`/api/config/discover` 和加密配置接口。
- UI 密集流程仍需要真机或模拟器手动测试，例如播放、搜索、下载、发现页、反馈、更新弹窗。

## 通用 UI 组件补充

- 搜索结果页通过固定双页 ViewPager2 和 `PmAnimatedTextTabs` 切换单曲与歌单。首次滑入歌单页时按当前关键词、音源发起搜索，切回时保留各页结果和滚动位置。新查询或音源变更时重置对应结果。
- 居中确认类弹窗优先使用 `cn.partialy.pm.ui.dialog.PmMinimalDialog`，支持单/双按钮、隐藏标题、确认按钮文字颜色和深浅色资源自动适配。平板与展开大屏默认按窗口测量宽度显示，最大 `384dp`，显式指定 `widthDp` 时优先使用指定值。手机沿用原测量方式。
- 需要居中承载自定义表单、列表、封面选择等内容时，使用 `cn.partialy.pm.ui.dialog.PmSlotDialog`；它复用 `PmMinimalDialog` 的卡片样式、深浅色资源、入退场动画和底部 T 形按钮区。默认 `content slot` 可滚动；需要固定歌曲信息、封面头部等场景时使用 `header slot + content slot + 底部按钮` 三段式，只让中间选项或表单内容滚动。
- 一起听房间二维码使用 `ListenTogetherQrDialog`，内容承载在 `PmSlotDialog` 中，二维码编码官网加入链接并提供房间号复制。
- 带头像/封面信息头部、左侧图标和右侧文案的操作菜单使用 `cn.partialy.pm.ui.dialog.ActionMenuBottomSheet`；菜单动作在 Sheet 关闭后执行，歌曲更多菜单和一起听成员管理菜单复用该容器。
- 已移除旧 `ModernDialog` 及其废弃布局，居中确认弹窗统一使用 `PmMinimalDialog` / `PmSlotDialog`，底部弹窗统一使用 `PmBottomSheet`。
- 原生业务轻提示统一使用 `ui/message/PmMessage.info/success/warning/error`（支持 Activity、Fragment 及进程级无宿主重载）；旧 `BaseActivity.showMessage` 已移除。通过 `ui/overlay/PmOverlayRuntime` 检测权限：已授悬浮窗权限时走进程级 `TYPE_APPLICATION_OVERLAY` 跨 Activity 零闪烁展示，普通消息支持在 App 外显示，Loading（`PmMessage.loading` 与 `PmLoadingDialog`）严格限制仅在 App 内显示（切后台隐藏、回前台自动恢复），息屏/锁屏禁止弹出并自动隐藏；未授权限或挂载失败自动回退原 Activity/Dialog `TYPE_APPLICATION_PANEL`。消息卡片 `ui/banner/PmNotificationBanner` 同样支持悬浮窗优先（`PmBannerOverlayHost`，仅包裹顶部区域透传下方触摸）+ 无权限回退；后台 IM / KLAUTO 在有悬浮窗权限时弹出悬浮窗卡片并发送系统状态栏通知留痕（`IMPORTANCE_DEFAULT`），无悬浮窗权限时降级为系统横幅通知（`IMPORTANCE_HIGH`）。四态图标配半透明黑色胶囊，安全区/IME 上方居中、最多三行、点击透传；同窗同类型同文本 800ms 去重，Error/Warning 优先于 Success/Info，低优先级直接丢弃，不排队。返回 `MessageHandle.dismiss()`，0ms 常驻也可被替换，旧 Handle 不会关闭新提示。
- Dialog/BottomSheet 在 `show()` 后调用 `PmMessage.register(dialog)`，通用弹窗封装已注册；独立窗口同样显式注册，detach 自动注销。消息仅在有效前台宿主展示，Activity 暂停、Fragment View 销毁、Dialog 关闭时清理，不跨页携带。WebView JS Message、确认 Dialog、带操作 Snackbar、后台通知保持各自职责。
- 所有 `BottomSheetDialog` 统一通过 `cn.partialy.pm.ui.dialog.PmBottomSheet` 与 `R.style.ThemeOverlay_Pm_BottomSheetDialog` 创建（已在 `Theme.Pm` 通过 `bottomSheetDialogTheme` 设成默认，并绑定 `Widget.Pm.BottomSheet.Modal` 透明外壳与 260ms/240ms 平移动画）；全站 Sheet 统一使用 `bg_bottom_sheet.xml`（24dp 顶部大圆角 + 1dp 顶描边，浅 `#FFFFFF` / 深 `#1A1D24`）。可下拉关闭的 Sheet 顶部居中显示 `include_pm_bottom_sheet_handle.xml`（`36dp × 4dp`）且不显示右上角 `×`；禁止关闭的 Sheet（`SplashActionBottomSheet`、`AnnouncementDetailBottomSheet(automatic = true)`）隐藏手柄并保留顶部留白；底部提交/关闭按钮统一使用 `44dp` 高度全圆角胶囊（`Widget.Pm.SheetButton.Primary` 固定 315° `#38BDF8 → #0077FF` 渐变 / `Widget.Pm.SheetButton.Secondary` 灰底）。单选 Sheet（`showSettingsOptionPicker`、播放/默认下载音质及头像选择）采用无确认按钮的即时单选样式（左对齐标题、`13dp` 圆角淡蓝选中底、紧跟名称后的胶囊 `badge`、右侧 `ic_check_24` 圆角对勾；点击已选直接关闭、未选立即应用）；下载歌曲前音质选择（`showDownloadQualityConfirmDialog`）采用底部 Sheet（歌曲头 + 新版选项行 + 底部 44dp 取消/渐变确认）。播放队列 Sheet 标题左对齐、搜索/清空按钮靠右。
- 保存/提交成功紧接关闭或导航时统一使用 `PmMessageFlow.showSuccessThenFinish/showSuccessThenNavigate`，成功提示后等待 800ms；STOP/DESTROY 取消、检查 finishing/destroyed/STARTED，调用方消费成功事件并禁止重复提交。登录必须等待 800ms 后再完成专属消息流程，最终有效时关闭。Android 13+ 复制使用系统反馈，低版本用 Success，失败仍 Error。
- `:app:verifyMessageUsage` 随 preBuild 检查旧消息入口和直接 Toast；唯一白名单为 `GlobalExceptionHandler.copyErrorStack` 调试故障降级的复制反馈，禁止新增普通 Toast。

## 公告模块规范

- 冷启动声明 `announcementVersion=2`，首页和设置手动拉取同时携带 `appVersion` 与 `type=mobile`，契约见[公告与专属消息](../../agents/CROSS_MODULE.md#公告内容排版协议pmdoc-v1与专属消息)。
- `AnnouncementContent`（`schemaVersion=1`）由 `AnnouncementContentRenderer` 原生渲染。文本块支持粗体、颜色、斜体叠加，图片由 Coil 异步加载。
- 前往支持系统浏览器、复用侧栏容器的应用内网页（可选顶栏）、发现与设置页。高亮块还支持复制和内置协议，导航类高亮带下划线，复制用独立图标。已发布的 `gotoUrl` 继续可读，外部网页使用 HTTPS。
- 启动仅弹出第一条未读或每次展示的公告，从 Sheet 显示起按单调时钟计算 `waitSeconds`，只限制确认按钮。前往立即可点，手动打开可立即关闭。成功前往或高亮跳 App 页执行确认，失败保留弹窗。
- `SystemRepository` 持久化启动自动弹出的非 `showEveryTime` 的确认 ID，并独立于页面生命周期调用加密已读接口。请求使用设备上报维护的 `messageToken` 作为 `x-pm-device-token`，未登录时保持匿名。

## 专属消息模块规范

- 专属消息代码集中在 `directmessage/`：`DirectMessageRepository` 只负责加密接口访问与身份快照，`DirectMessageCoordinator` 负责队列和触发时机，`DirectMessageAckDispatcher` 在后台异步回执；不要把消息业务堆回 Activity。
- `SplashActivity` 每次设备上报必须保存服务端 `id` 与 `messageToken`；设备消息只通过 `x-pm-device-token` 使用该 30 天凭证，不能传设备 UUID，也不能将凭证写进日志或 UI。
- 每个 App 进程只保存临时 dismissed 集合，不写本地永久已读。启动、登录、注册完成后读取 `/api/messages/unread`，账号与设备未读合并后按服务端创建时间依次弹出；点击“我知道了”必须立即切换下一条，再后台异步调用 `/api/messages/:id/read`。失败不阻塞、不提示，未确认消息下次启动仍会出现。
- 专属消息首条展示起共享 3 秒单调时钟截止时间；第一条等待结束后同一队列后续消息无需再次等待。启动弹窗顺序为专属消息优先，专属消息流程未结束前不得叠加系统公告。

## 意见反馈（2026-11-29 重构）

- 图片通过 `/api/feedback/uploads` 获取对象存储凭证，上传后由 `/api/feedback/v3` 绑定图片会话。头像、账号歌单封面与云盘投稿申领上传凭证时携带 `uploadProtocol=2`，客户端按返回的 POST、PUT 或分片协议处理；云盘音频分片从 Content URI 读取区间。见[对象存储协议](../../server/apidoc/storage/overview.md)。

- 提交、记录页、未读红点与汇总弹窗全部要求登录：`FeedbackFragment` 与 `FeedbackHistoryFragment` 在 `onCreate` 用 `registerForActivityResult` 拉起 `LoginActivity`，登录成功后继续原意图，取消则 `finish`。新版 `FeedbackFragment` 上报 `/api/feedback/v3`，提交前再次复查 `AccountSessionStore.loggedIn`，401 提示重新登录并保留草稿。
- 表单由后端配置驱动（`GET /api/config/feedback-form`，内存缓存 + 默认值兜底见 `feedback/FeedbackFormRepository.kt`）。经典和焕新模式共用 `include_feedback_type_picker.xml`，在右侧通过 `PmAnchoredSelect` 选择反馈类型，下方显示选中类型的 `hint`。描述字数上限、图片数量与单张大小按配置动态生效。表单包含反馈类型、描述、图片、四行备注和可选的「附带日志」。提交返回 400 时强制刷新一次配置再提示重试。
- `FeedbackFragment` 在提交前批量处理所有已选图片，最长边限制为 1920 像素，WebP 输出不超过 1MiB 与服务端配置的较小值。按实际输出大小校验单张上限，整批通过后申请凭证并上传。转换失败使用统一提示，保留草稿和已选图片。
- 记录页 `FeedbackHistoryRepository` 仅使用账号 JWT（`GET /api/feedback`、`GET /api/feedback/:id`），遇到 401 刷新账号 Token 重试一次；仅实际打开已回复未读记录详情才提交 `POST /api/feedback/replies/mark-read { ids: [id] }`；独立进程协程合流，成功逐条更新，失败可重开重试，marked=0 查询详情对账。状态三态为 `pending`（未处理）/ `replied`（已回复）/ `processed`（已关闭），详情展示回复文字、回复图片、备注与回复时间。
- 未读来源：启动聚合 `unreadFeedbackReplies { total, limit, items }` 只对当前登录账号下发，`FeedbackUnreadStore` 是唯一状态源（`StateFlow<Int>`）。`FeedbackReplyCoordinator` 在专属消息流程之后、公告之前汇总弹一次（进程内只出示一次，热刷新不重复；展示、关闭、查看列表均不标读），点「查看」仅跳记录页；抽屉 `drawerFeedbackButton` 与动态菜单 `app_action=feedback` 项共用该状态渲染红点，未登录不显示。

## 侧栏动态菜单与网页容器（2026-11-24）

- KLAUTO 侧栏行由 `DrawerDynamicMenusController` 应用 `kl_auto` 的显隐、标题、图标及颜色。XML 和旧配置默认隐藏，本地模式回退也隐藏。见 [侧栏菜单契约](../../server/apidoc/config/getSidebarMenu.md)。
- `SidebarMenuRepository` 通过 `POST /api/config/startup`（携带 `sidebarMenuSchemaVersion=3`）聚合字段 `sidebarMenu` 及兜底接口 `GET /api/config/sidebar-menu?schemaVersion=3` 同步配置，快照与已消除一次性红点（`"$id:$badgeVersion"`）持久化于 `AppConfigStore`（namespace `sidebar_menu`）；本地模式下内置项回退默认样式及显隐，动态区块与宫格隐藏。
- `main_drawer_content.xml` 内置固定顺序为「导入歌单 → 萤火计划 → KLAUTO → 链接导入 → 定时关闭 → 主题外观」（已移除原列表的检查更新与系统公告），头像区固定在滚动容器上方，右侧胶囊与吸底栏的「扫一扫」共用扫码入口。吸底栏按「扫一扫 / 反馈 / 设置 / 切换本地」排列，点击「切换本地」进入纯本地模式 `LocalMainActivity`。`DrawerQuickActions` 管理主题切换和 KLAUTO 入口点击；`DrawerDynamicMenusController`（`ui/drawer/`）负责：1）应用内置固定项的显示/隐藏、名称覆盖与自定义图标（`SidebarIconBinder.bindBuiltinIcon`）；2）在 `drawerDynamicListSectionContainer` 依次渲染多个有序动态横栏区块（有标题显示小字标题，无标题自动渲染 16dp 边距分割线）；3）根据 `gridSection.position` 在 `drawerGridTopContainer` / `drawerGridBottomContainer` 渲染后台配置的宫格，固定每行四列并随列表滚动，启用且有入口时才显示。`SidebarIconBinder` 支持 `default`/`none`/`image`/`svg`（替换 `currentColor` 适配主题色）/`preset`（`SidebarPresetIconRegistry`）；入口点击同时支持 `web`、`fullscreen_web` 与 13 项 `app_action` 原生页面/功能跳转（`discover`、`announcements`、`check_update`、`feedback`、`scan`、`settings`、`login`、`profile`、`about`、`share_app`、`data_management`、`download_settings`、`playback_settings`）。
- 首页（`MainActivity`）、发现页（`DiscoverFragment`）、我的页（`MineFragment`）的三条杠按钮外层叠加红点，由 `SidebarMenuUiState.hasUnreadOnceRedDot` 汇总横栏与宫格中存在任意按规则可见红点的入口（非本地模式）。
- **定时红点规则（2026-11-30）**：`model/SidebarBadgeRuleDto.kt` 与 `ui/drawer/SidebarBadgeRuleResolver.kt` 是 item 级 `badgeRule` 的唯一判定入口，显隐只依据 `mode`（`off` / `always` / `scheduled`）+ `period`（`hourly` / `daily` / `weekly` / `monthly`）+ 周期内分钟窗口 + UTC+8 当前周期（用 UTC `Calendar` 装载北京日历字段）+ 本周期是否已点击，与入口承载的业务无关；横栏与宫格共用 `SidebarMenuUiState.shouldShowRedDot()`。`scheduled` 从周期起点显示，点击后按 `$id:$badgeVersion:$period:$周期起点时间戳` 写入消除键、本周期隐藏，跨周期键失效自动重现；写入时清理同一 item 旧键，复用 `AppConfigStore` 的 `sidebar.dismissed_badges`，不新增持久化。`always` 恒显不受点击影响，`off` 回退旧 `dot_once` 消除逻辑。动态菜单不再叠加 `feedback` 等业务未读特判，固定抽屉反馈按钮的账号未读红点保留。`SidebarMenuRepository` 以 60 秒定时 + `MainActivity.onResume` 重发 `StateFlow`，不新增网络请求。字段说明见[侧栏菜单接口](../../server/apidoc/config/getSidebarMenu.md)。
- WebContentActivity（原生顶栏）、FullscreenWebContentActivity（全屏安全区）和 WyWebPlaylistLoginActivity 使用 WebPageErrorOverlayController 在原生容器覆盖 PmPageErrorView，仅在主框架加载失败时出现，保留重试与关闭；DiscoverFragment 原生状态区保留重试与反馈。普通/全屏 H5 敏感数据方法统一使用 PisaHostData 消息通道，发现页使用 PisaDiscoverHost；AndroidWebHost 保留非敏感 UI 方法。WebHostApiPolicyManager 读取动态策略，WebHostSystemApiProxy 使用独立 h5_system_okhttp 客户端，复用服务发现及 AES-GCM，不自动注入凭证、禁止重定向，按授权规则设置凭证。账号变化通知仍使用 pmAuthChanged。契约见 ../server/apidoc/config/h5ApiProxy.md。
- 列表行采用类歌曲列表排布（`item_feedback_history.xml`）：左侧 40dp 缩略图（无图时使用反馈类型图标居中 + 浅色圆角底占位）、中间上类型下描述、右侧上时间（今日 `HH:mm`，非今日 `yyyy-MM-dd`）下线条药丸状态（未处理橙色 / 已处理绿色）。点击单条打开 `FeedbackDetailBottomSheet` 展示类型、状态、反馈时间、处理时间（已处理时）、联系方式（空显示「未填写」）、描述与图片附件（点击复用 `dialog_image_preview.xml` 全屏放大预览）。

## 设置中心焕新（2026-12-07）

- SettingsActivity、SubSettingsFragment 与缓存/同步/导入导出/歌词颜色/状态栏歌词等设置页面统一加载独立 *_refreshed.xml（经典布局已移除），原业务配置、入口、权限检查、数据与播放行为保持不变。设置首页焕新为共享页内搜索、账号信息、无独立底色的全宽分组，顶栏按「我的」三层磨砂叠加与滚动策略；二级页共享 SubSettingsItem 与 SubSettingsAdapter，SettingsSectionGrouping 统一展示功能分组，未知设置项原样保留。复杂页使用现有通栏控件、灰底说明及与首页统一的三层磨砂顶栏。
- 设置搜索仅本地，SettingsSearchIndex 维护真实标题、稳定 item ID、路径及深层 View ID；新增或删除设置项时同步索引和可见性条件。音源质量/下载能力及 Debug 专属入口分别过滤。搜索只导航和高亮，不触发开关、清理或其他副作用。
- SettingsHeaderController 复用 PmTopAmbientBackdropView、PmFeatheredGlassView 和现有 Insets 扩展，支持实时外观设置；SettingsBandController 复用同一 SettingsHeaderController；SettingsTargetPulse 采用 overlay 高亮避免覆盖控件背景。状态栏歌词采用原生经典/焕新布局与共享控件，不再使用 H5 或 JSBridge。
- 焕新设置所有层使用 pm_glass_fallback_surface，与氛围渐变终点一致；首次布局前预留顶栏空间，RecyclerView 短列表保持透明顶栏，实际滚动以首条装饰边界为准。

- 手动检查更新统一使用 ManualUpdateChecker（设置、pm:// check_update），复用全屏 PmLoadingDialog、SplashActionBottomSheet.showUpdate 与 AppUpdateInstaller；进程内单飞、120s 冷却使用单调时钟，冷却期不请求直接 Message「已是最新版本」。删除独立检查更新 Activity 与 HTML，启动自动检查不受影响。

## PM 设置中心 V2（2026-12-08）

- 一级入口顺序：个人账号、播放设置、音效设置、状态栏歌词、下载设置、外观设置、播放器设置、数据管理、存储与缓存、日志与诊断、实验室（NFC 音乐贴纸）、问题反馈、公告、检查更新、分享应用、关于我们；开发者调试仅 Debug，设备 ID 固定底部。经典与焕新首页共同消费 SettingsRegistry，搜索由 SettingsSearchIndex 与 SettingsNavigator 负责，保留稳定 item ID 及 View ID。
- 个人资料与账号安全同页分组；播放失败处理保留原业务逻辑；主题归入外观设置，动态背景、封面联动及迷你播放器归入 PlayerSettingsFragment。非气泡水模式不展示色调和高级参数，不清空保存值。
- 音效首页保留总开关、预设、运行状态、A/B；基础调音和 PEQ、音色增强、空间音效、环境混响、输出与保护分别由 AudioEffectModuleFragment 展示，共享 AudioEffectsManager，不重建音频链。普通歌词设置仅保留播放器快捷 Sheet 与 LyricSettingsContentBinder。状态栏歌词使用 StatusBarLyricControls、StatusBarLyricPrefs 与 ColorPickerBottomSheet，保持位置、宽度、五档字号、十套配色、权限及悬浮预览契约，新增独立样式、参数、换行动画与帧率设置；默认样式显示原双色区，其他样式通过参数 Sheet 配色，重置不关闭总开关。
- 数据管理保留收藏同步入口、备份与概览；CacheManagementFragment 提升一级；DiagnosticsSettingsFragment 独立承载日志中心、故障上报与诊断导出。关于我们不再重复提供检查更新。
- 原配置 Key、数据库、服务端协议不变。设置搜索支持模块导航、原生控件及背景/气泡水 Sheet 定位；设备及 DSP 播放连续性仍需真机验收。

## 权限管理与顶部通知卡片 V1（2026-12-10）
- Debug 包开发者调试提供独立模拟预览，复用生产 Banner API；不调用权限申请或真实消息接口。
- 权限统一使用 `permission/PermissionRegistry` / `PmPermissionManager` 查询，`PermissionRequestController` 串行申请；首次引导只申请通知、音乐访问，全文件访问、相机、附近设备（车载蓝牙歌词）、悬浮窗、安装更新等按需由用户主动申请。照片选择器不扩大图库授权；已授权项只读，不在 App 内主动撤销。
- `FirstLaunchPermissionCoordinator` 在启动阻塞检查和通知流程结束且 Main RESUMED、有窗口焦点后推进。V1 不可备份 AtomicFile 仅记录引导尝试和关闭，不记录真实授权。旧版升级缺少权限亦引导一次；拒绝不阻断在线播放或重复弹系统框，全部满足自动收起，上滑可永久关闭本轮引导。
- 顶部通知统一使用 `ui/banner/PmNotificationBanner`（Activity 内按需挂载，与 PmMessage 互不替代）。16dp 无边框独立磨砂复用 PmFeatheredGlassView.NONE（API 33+ 按圆角启用 1:1 液态玻璃折射与对角双瓣高光，低版本回退磨砂；IM 18dp 消息横幅同步支持并在液态态隐藏静态描边），卡片外触摸透传，队列去重、优先级与常驻挂起恢复，按前台可见时间计时；宿主销毁清理。不得为 App 内通知申请系统悬浮窗或新建后台服务。未来 App 消息复用 BannerSpec，业务已读状态不由卡片关闭事件自动变更。详见 [实施记录](../docs/2026-12-10-pm-permission-banner-v1-plan.md)。

## 发现页原生 FAQ V2（2026-12-11）

- `DiscoverNativeFragment` 使用「发现 / 签到 / FAQ」三页。常见问题摘要的「全部」打开 FAQ Tab，带 `sourceFaqId` 的摘要直接打开原生详情。
- 底栏「发现」进入发现流。显式指定「签到」或「FAQ」的导航在首次创建时将目标作为分页器和顶栏的初始 Tab，页面已创建时直接定位目标。页内 Tab 的平滑切换在分页器首次布局后启用。
- `ui/discover/qa/` 提供搜索、详情、提问与本人历史，详情 Sheet 展示答案、评论和楼中楼，输入栏固定在底部。行内 `ActionBinding` 走已有分发器，兑换码 Sheet 关闭后恢复问答。
- `network/qa/` 复用系统加密请求与账号会话。内容、评论权限及分页契约见 [FAQ V2](../../server/apidoc/faq/overview.md#原生问答接口)。

## 全屏播放 Fragment 与连续形变转场

- `ui/player/PlayerOverlayFragment.kt` + `res/layout/fragment_player_overlay.xml` + `res/values/ids_player_overlay.xml`（`pm_player_overlay_container`）统一承载 `ClassicPlayerFragment` / `AppleMusicPlayerFragment`。系统媒体通知和应用内入口共用[播放界面入口](PLAYBACK.md#播放界面入口)。
- `BaseActivity` 在 `android.R.id.content` 层按 `elevation = 64dp` 常驻热复用挂载全屏覆盖层（`openEmbeddedPlayer` / `isEmbeddedPlayerOpen` / `onEmbeddedPlayerCollapsed` / `onEmbeddedPlayerDismissed`）：宿主页保持 `1.0` 静止无压暗无涂黑，收起仅隐藏容器、暂停渲染与停帧并禁用返回回调，二次打开复用热视图树；同时按 `resolveDefaultEmbeddedPlayerAnchor()` 对接 `MiniPlayerCardView` 与 `PmFloatingBottomNavView` 封面圆岛。
- `PlayerJellySpringMath`、`PlayerMorphInertia`、`PlayerMorphModels`、`PlayerInteractiveMorphGesture` 与 `PlayerJellyTransitionController` 采用单组件双布局连续形变：形变由 `overlayRoot` 独占绘制（`MiniPlayerCardView` 暂存宿主的可见性请求，真实迷你条暂停旋转。下探和回弹停稳后，同帧隐藏转场层并应用最近的宿主可见性。`morphContainer.alpha` 恒为 `1f`）；封面中心基于不旋转的 `miniPlayerVinylHost` 测量且仅旋转内部 `coverImage`；高度比 `r = H / h` 驱动自适应单行收拢系数 `d`（`3.6h → 1.4h` 排成单行锚定 `cardTop`，`1.4h → 1.0h` 锁定内部行仅收底边并叠加 `0..0.10h` 速度拖尾）；单一主歌名与行内歌手后缀 `playerMorphInlineTitleRow` 全程可见，按混合背景亮度保持可读对比并使用 GPU `clipBounds` 零抖动避让右侧控件；`EXPAND_SPRING = (145, 0.90)` 从实际按压缩放顺滑抬起，实底迷你模式下播放器背景保持 `1.0` 不透明（仅玻璃/水波尾段让出透明度）；`HomeMiniPlayerBinder` 按压反馈关闭透明度写入防止竞争。
- 在覆盖层内触发歌曲下载依赖宿主继承 `BaseDownloadActivity`（`DownloadManagementActivity`、`FavoritePlaylistsActivity` 已升级），`PlayerOverlayFragment` 通过公开方法 `startSongsDownloadFlow` 调起下载流程。
- 平板横屏宽幅迷你播放器的左右控件由 `PlayerMiniControlsCapture` 分组采集，在收拢时随胶囊两侧渐显。标题只避让右侧控件，封面按实际圆角方形收拢。
