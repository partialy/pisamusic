# PM 可复用 UI 位置索引

本文件用于记录 `pm/` Android 端已经存在的可复用 UI、布局样式和交互位置。新建页面、弹窗、表单、列表行、按钮、开关、卡片等 UI 前，先在这里查找是否已有同款或近似实现。

## 使用规则

- 先查本文件，再新建 UI。
- 如果已有同款或近似 UI，优先复用对应 layout、drawable、style、Kotlin 封装或交互模式。
- 如果现有 UI 只是视觉相似但业务不同，复用样式和结构，不要强行复用业务绑定逻辑。
- 如果确实没有合适参考，可以新建；新建后把可复用位置补回本文件。
- 地址优先写项目内相对路径；暂时找不到准确位置时写 `待补充`。

## 基础控件

- 轮廓 `TextInputLayout` 复用 `Widget.Pm.TextInput.Outlined.Material3` 或 `.MaterialComponents`，圆角为 12dp。自定义输入框的聚焦描边、浮动标签和光标直接引用 `@color/pm_text_input_highlight`。
- 登录和资料页改密弹窗共用 `Widget.Pm.TextInput.Outlined.AccountPassword` 与 `Widget.Pm.TextInputEditText.AccountPassword`，显隐按钮沿用 Material 的密码切换动画。
- 登录、注册、找回密码和资料页绑定邮箱或手机号共用 `Widget.Pm.VerificationCodeAction` 文字按钮样式，按钮文案统一引用 `get_verification_code`。

| UI 类型 | 用途 | 优先参考位置 | 相关封装 / 样式 | 备注 |
| --- | --- | --- | --- | --- |
| 页面内容左基线 / 顶部前导按钮 | 普通页面外层内容、返回与菜单按钮 | `pm/app/src/main/res/values/dimens.xml`、`pm/app/src/main/res/values/styles.xml` | `pm_page_content_start`、`Widget.Pm.PageLeadingAction`、`ic_chevron_left_24.xml`、`ic_menu_24.xml` | 除播放主界面外，可见内容统一从 12dp 开始；返回箭头和三条杠使用 48dp 点击区。返回图标直接使用 `ic_chevron_left_24`。嵌套列表不得把页面 padding 与 item padding 重复叠加。 |
| 滑动轨道 / 进度条 | 细轨道、小圆点滑块、百分比类调节 | `pm/app/src/main/res/layout/bottom_sheet_lyric_settings.xml` | `bg_lyric_settings_seekbar_progress.xml`、`bg_lyric_settings_seekbar_thumb.xml` | 歌词不透明度示例，主题色走 primary。 |
| 开关 Switch | 设置项开关、底部面板开关 | `pm/app/src/main/res/layout/item_sub_settings_switch.xml`、`pm/app/src/main/res/layout/bottom_sheet_lyric_settings.xml` | `cn.partialy.pm.ui.widget.PmSwitch`、`Widget.Pm.SettingsSwitch` | 新增原生开关优先用 `PmSwitch`；标准开关本体为 40dp × 24dp。 |
| 数字步进器 | 小范围数字加减，例如字号差值 | `pm/app/src/main/res/layout/bottom_sheet_lyric_settings.xml` | `bg_lyric_settings_stepper.xml` | 适合 2-8、12-30 这类小范围配置。 |
| M3 输入框 | 表单输入、房间名、邀请码、登录信息 | `pm/app/src/main/res/layout/layout_listen_together_bottom_sheet.xml`、`pm/app/src/main/res/layout/include_playlist_import_kg_login.xml` | `TextInputLayout` / `TextInputEditText` | 表单不要直接裸写普通输入框，优先参考这些 M3 输入框。 |
| 主按钮 / 次按钮 | 提交、创建、加入、保存等动作 | `pm/app/src/main/res/layout/layout_listen_together_bottom_sheet.xml`、`pm/app/src/main/res/layout/include_playlist_import_kg_login.xml` | Material Button、现有 drawable 背景 | 优先沿用已有圆角、填充、描边和禁用态做法。 |
| 图标按钮 | 播放页工具、加减、更多、关闭等图标操作 | `pm/app/src/main/res/layout/activity_player.xml`、`pm/app/src/main/res/layout/bottom_sheet_lyric_settings.xml` | `ImageButton` + 项目 drawable 图标 | 工具类操作优先图标化，补充 contentDescription。 |
| 分段按钮 | 三选一/少量互斥选项 | `pm/app/src/main/res/layout/bottom_sheet_lyric_settings.xml` | `MaterialButtonToggleGroup`、`lyric_settings_segment_*` color selector | 对齐方式示例，选中态使用 primary，不走默认粉紫色。 |
| 动画分段胶囊 | 少量互斥选项：排序、帧率、授权方式、图标视图切换 | `ui/widget/PmSegmentedControl.kt`、`item_artist_songs_header.xml`、`layout-w720dp-h500dp-land/fragment_mine_refreshed.xml` | `PmSegmentItem`、`PmSegmentStyle`、`PmSegmentTagStyle` | 保留原版选中胶囊样式与 240ms 滑移 + 文字/图标颜色过渡，支持纯图标与图文项（`iconRes`、`contentDescription`、`iconSizeDp`），支持按住当前选中胶囊横向拖动跟手切项（跨项轻触感，松手无跳变吸附）；默认 `autoSelect = true` 点击/拖动自动切换选中态并回调 `onItemSelected`，需要业务校验或拦截时设为 `autoSelect = false` 并由调用方手动调用 `setSelectedId`（未变更时自动吸附回原项）；支持多项、禁用、等宽（容器 match_parent）、自然宽度、可配置昼夜资源。统一采用 Compact 28dp、Standard 32dp、Large 44dp 样式；自然宽度滚动容器用于多选项和动态数量。 |

## 弹窗与底部面板

- 通用阻塞加载层 `PmLoadingDialog.show(activity, message, timeoutMs)`（亦支持进程级无 Activity 重载）返回支持更新文案和主动关闭的句柄，默认 15 秒超时并显示「加载超时」。已授悬浮窗权限时使用进程级 `TYPE_APPLICATION_OVERLAY` 跨 Activity 零闪烁展示并拦截返回键与触摸，切后台/锁屏移除窗口并暂停动画、回前台自动恢复；未授权限或挂载失败自动回退 `Dialog(activity)`。三方账号贡献与所有阻塞加载统一显示随主题切换的居中卡片、64dp 品牌动画和文案。`ImageUploadController` 通过 `updateMessage()` 切换图片处理、上传阶段，超时由业务任务管理。关闭时清理动画和计时器。位置见 `ui/dialog/PmLoadingDialog.kt`、`ui/overlay/PmOverlayRuntime.kt`、`res/layout/dialog_pm_loading.xml`。
- 启动流程使用的升级、网络异常等 `SplashActionBottomSheet` 必须禁止遮罩点击、返回及下滑关闭，通过面板按钮继续、重试或退出；启动错误和协议弹窗同样不可取消，生命周期仍可主动释放。

| UI 类型 | 用途 | 优先参考位置 | 相关封装 / 样式 | 备注 |
| --- | --- | --- | --- | --- |
| 居中确认弹窗 | 简短确认、危险操作确认、提示、启动协议 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/PmMinimalDialog.kt` | `pm/app/src/main/res/layout/dialog_pm_minimal.xml` | 普通确认类弹窗优先使用；支持按钮文字颜色、指定宽度和正文最大高度；启动协议使用红色“退出”和蓝色“同意”。背景浅色 `#FFFFFF`、深色 `#2A2D34`，深色边框与按钮分割线使用 `#3D424C`。 |
| 专属消息提示弹窗 | 启动、登录或注册后依次展示的后台专属消息 | `pm/app/src/main/java/cn/partialy/pm/directmessage/DirectMessageDialog.kt` | 复用 `dialog_pm_minimal.xml` 的居中视觉与窗口参数 | 标题固定“提示”，按钮固定“我知道了”；一个 App 进程只共享首次 3 秒倒计时，后续消息直接可点。 |
| 居中自定义内容弹窗 | 表单、列表、封面选择等 slot 内容 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/PmSlotDialog.kt` | `pm/app/src/main/res/layout/dialog_pm_slot.xml` | 支持固定 `header slot`、可滚动 `content slot` 和底部按钮三段式；歌曲信息头部等固定内容放 header，中间选项或表单滚动，并复用 `PmMinimalDialog` 的日夜背景、文字和分割线颜色。 |
| 歌单链接导入弹窗 | 从侧栏粘贴分享文案并打开在线歌单 | `ui/dialog/PlaylistLinkImportDialog.kt`、`res/layout/dialog_playlist_link_import.xml` | `PmSlotDialog`、M3 `TextInputLayout` 自定义尾部图标、`ic_paste_24` | 默认不弹键盘、不读剪贴板；手动粘贴替换文本，查询期间显示加载并防重复操作，失败保留输入；支持酷狗 gcid 与网易公开歌单，按主链接识别分享副本并校验详情，成功打开对应平台既有详情页。 |
| 一起听二维码弹窗 | 展示房间二维码、房间号及复制操作 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/ListenTogetherQrDialog.kt` | `dialog_listen_together_qr.xml`、`PmSlotDialog` | 二维码统一编码官网 `/scan` 加入链接。 |
| 普通 BottomSheet 容器 | 统一 24dp 大圆角底部面板、顶栏手柄与通用封装 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/PmBottomSheet.kt`、`pm/app/src/main/res/layout/include_pm_bottom_sheet_handle.xml` | `bg_bottom_sheet.xml`、`ThemeOverlay.Pm.BottomSheetDialog`、`Widget.Pm.BottomSheet.Modal`、`Widget.Pm.SheetButton.Primary/Secondary` | 全站 BottomSheet 统一使用 24dp 顶部大圆角 + 1dp 顶描边（浅 `#FFFFFF` / 深 `#1A1D24`）；可关闭面板顶部居中显示 `36dp × 4dp` 手柄、无右上角 `×`；不可关闭面板隐藏手柄；底部主/次按钮统一 44dp 全圆角胶囊（主按钮固定 315° 晴空蓝渐变，次按钮浅 `#F2F4F8` / 深 `#1E222B`）。 |
| 固定操作栏 Sheet 高度分配 | 长内容与小屏适配 | `ui/widget/PmSheetLayout.kt` | 直接滚动子项 `android:tag="pm_sheet_body"`；自然测量固定项后限制滚动区 | 短内容不撑高，底栏 44dp 按钮优先保留，禁止 post 手动反推底栏高度。 |
| 通用操作菜单 | 顶部信息头、图标和文案操作行 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/ActionMenuBottomSheet.kt` | `layout_action_menu_bottom_sheet.xml`、`item_action_menu_row.xml` | 动作在 Sheet 关闭后执行；支持普通色和危险色操作。 |
| 底部圆角选项选择器 | 设置、播放音质、默认下载音质、头像选择等即时单选列表 | `pm/app/src/main/res/layout/layout_bottom_radius_options_sheet.xml` | `SettingsOptionPickerBottomSheet.kt`、`QualityPickerBottomSheet.kt`、`OptionPickerRows.kt`、`item_settings_option_sheet_row.xml`、`ic_check_24.xml` | 顶部手柄与左对齐标题、无底部确认按钮、自适应高度（最大 78% 屏高）；`13dp` 圆角选中淡蓝底、紧跟主标题右侧的全圆角胶囊 `badge`（正常态品牌浅底蓝字、禁用态灰底灰字）、右侧 18dp `ic_check_24` 圆角对勾。点击已选中项直接关闭（返回 `null`），点击未选中项立即应用并关闭；音质禁用项复用 `enabled=false` 置灰与回调。 |
| 下载音质选择弹窗 | 下载歌曲前选择音质 | `pm/app/src/main/res/layout/layout_download_quality_bottom_sheet.xml` | `QualityPickerBottomSheet.kt`、`include_song_info_header.xml`、`OptionPickerRows.kt` | 底部 Sheet 形态：顶部手柄 + 固定歌曲信息头 + 可滚动新版圆角音质选项 + 固定底部 44dp 取消/渐变确认按钮；点击选项切换选中态，点确认后提交，默认选中项不可用时回退首个可用项。 |
| 下载配额不足弹窗 | 下载前配额校验不足提示 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/SongDownloadQuotaDialog.kt` | `PmMinimalDialog` | 复用单按钮居中弹窗，按受限维度逐行展示日/周/月/总数剩余配额。 |
| 歌曲更多菜单 | 歌曲操作菜单 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/SongMoreMenu.kt` | `ActionMenuBottomSheet`、`PmAnchoredMenu` | 歌曲业务保留在该入口；常规页面复用 `ActionMenuBottomSheet`，本地音乐页行尾 `⋮` 调用 `SongMoreMenu.showAnchored` 弹出同款锚点卡片菜单。 |
| 音乐分享 Sheet | 歌曲 / 歌单链接与二维码分享 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/ShareBottomSheet.kt` | `bottom_sheet_share.xml`、`include_share_info_header.xml`、`ShareQrBitmapFactory` | 顶部封面信息、居中二维码、一起听同款蓝色 M3 链接输入框和复制图标；未登录不创建分享记录。 |
| 歌单操作菜单 | 歌单详情、分享、收藏、删除和在线转本地 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/PlaylistActionBottomSheet.kt` | `ActionMenuBottomSheet`、`ShareBottomSheet`、`ShareDetailActivity`、`PlaylistCoverRequestBinder` | 本地歌单详情右上角与“我的”页本地歌单列表的更多菜单复用同一 Sheet，支持详情/编辑/删除，不显示分享、收藏或转换；本地详情页顶部独立分享按钮也隐藏。KG/WY 仍可分享和转换，封面支持模板、本地文件和远程尺寸回退。 |
| 一起听成员管理菜单 | 房主转让、移出成员 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/ListenTogetherMemberActionMenu.kt` | `ActionMenuBottomSheet`、`PmMinimalDialog` | 仅房主点击其他成员时显示，危险操作使用红色并二次确认。 |
| 收藏歌单更多菜单 | “我的 → 歌单”中的 KG/WY 等非本地歌单 | `pm/app/src/main/java/cn/partialy/pm/ui/mine/MinePlaylistsTabFragment.kt` | `PlaylistActionBottomSheet`、`PlaylistDeleteConfirmation` | 与歌单详情及本地歌单列表复用统一操作 Sheet；传入当前收藏和管理器，保留详情/分享/收藏状态/删除确认，取消独立 `MinePlaylistMoreBottomSheet` 与 `bottom_sheet_mine_playlist_more.xml`。 |
| 公告底部弹窗 | 首页结构化公告原生内容展示 | `pm/app/src/main/res/layout/layout_announcement_bottom_sheet.xml` | `AnnouncementDetailBottomSheet`、`AnnouncementContentRenderer`、`PmBottomSheet` | 复用统一 24dp 大圆角底板（手动打开显示手柄，启动自动强制展示隐藏手柄）；正文由 `AnnouncementContentRenderer` 原生渲染；“我知道了”使用 44dp 次按钮，“前往”使用 44dp 渐变主按钮。 |
| 启动页多操作面板 | 启动断网重试、版本更新下载与跳转 | `pm/app/src/main/java/cn/partialy/pm/ui/dialog/SplashActionBottomSheet.kt` | `layout_splash_action_bottom_sheet.xml`、`layout_app_update_bottom_sheet.xml`、`PmBottomSheet`、`PmImageGalleryView` | 断网走通用多操作面板；版本更新走 App Store 风格 BottomSheet（顶部“发现新版本+时间 / 跳过更新”渐蓝或置灰不可跳过提示，主体含默认兜底图标与名称、46dp 药丸“立即更新”、对半开“加速下载 / 官网更新”、更新日志与横向截图画廊），首页启动与设置页手动检测统一复用。 |
| 横向滚动图片画廊 | 更新弹窗新功能预览、通用多图横滑展示 | `pm/app/src/main/java/cn/partialy/pm/ui/widget/PmImageGalleryView.kt` | `PmImageGalleryView`、`ImagePreviewDialog` | 独立横向 `RecyclerView` 画廊（默认 `124dp×216dp`、`16dp` 圆角、Coil 加载），点击任意图片默认拉起全站 `ImagePreviewDialog` 放大与左右切换，空列表自动隐藏。 |
| 通用 3D 内凹弧面图片滚动器 | 任意页面 Banner / 封面 / CD 轮播展示 | `pm/app/src/main/java/cn/partialy/pm/ui/widget/coverflow/PmCoverFlowBannerView.kt` | `PmCoverFlowConfig`、`PmCoverFlowItem`、`PmCoverFlowShape`、`PmCoverFlowMath`、`app:pmcf_*` | 固定 5 槽位按虚拟索引就地复用池（稳态仅绘 3 张，翻页仅回收 1 个离屏槽位），支持 Kotlin 与 XML 双配置；默认方形 1:1、18dp 圆角、无限循环、5s 自动滚动、切换震动默认关 / 长按震动默认开且均独立可配、开启悬浮倒影（预乘 Alpha 模糊消除圆形/CD 黑边并按圆底镜像裁剪）/滑动窗口胶囊进度指示器（`maxVisibleIndicators` 默认 10，超限两侧渐缩渐隐 3 个微缩圆点，中部滑动带跳动回中动效，支持 `DOTS`/`NUMBER` 纯数字 `1/30` 样式）/主色氛围光晕；仅当前居中图片支持单击/双击/长按回调；`isCd=true` 统一渲染 0° 正向 CD 盘面（复用 `CompactDiscRenderer` 与 `CoverFlowPaletteExtractor`）；基于实测速度标定常规单张 / 快滑 2~10 张（高次方尾部减速）；预览调试台见 `DevDebugFragment`（`CoverFlowPreviewController`）。 |
| 微动画锚点菜单 / 下拉 Select | 页面右上角三点菜单、底部多选「操作」向上弹层、歌曲行锚点菜单、筛选/音源/排序下拉 Select | `ui/widget/anchoredmenu/PmAnchoredMenus.kt`、`PmAnchoredPopup.kt`、`AnchoredPopupShadowLayout.kt`、`AnchoredMenuMotion.kt` | `PmAnchoredMenu`、`PmAnchoredSelect`、`PmAnchoredPopupHandle`、`PmAnchoredVerticalPlacement`、`AnchoredPressHelper`、`pm_anchored_menu_*` | 三态状态机（expanded/mounted/closing）、Choreographer 二阶弹簧、PM 原生浅 `#FFFFFF` / 深 `#2A2D34` 卡片、按内容自然宽度自适应（带最小/最大约束）与独立双层阴影画布（不吃本体 alpha）、行按压缩放反馈；支持 `ABOVE`/`BELOW`/`AUTO` 纵向定位（向上弹出自动翻转位移方向与缩放锚点）、`aboveGapDp`、`onDismiss` 回调与 `dimmed`（置灰但可点，如未登录批量下载引导）；三点菜单收起卸载后执行回调一次，下拉 Select 换项轻触感并立即刷新后再播收起动画（支持触发器箭头同步切换上下方向）。 |
| 聚焦式功能引导遮罩 | 新功能上线引导、新手势教学、入口变更高亮提示 | `ui/guide/PmFeatureGuide.kt`、`PmFeatureGuideOverlay.kt`、`FeatureGuideMaskView.kt`、`FeatureGuidePositioner.kt`、`FeatureGuidePrefs.kt`、`FeatureGuideCoordinator.kt`、`FeatureGuideMotion.kt`、`FeatureGuideSpec.kt` | `PmFeatureGuide.show/complete/resetAll`、`FeatureGuideSpec`、`GuideTarget`、`GuideShape`、`GuidePlacement`、`GuideInteraction`、`GuideShowPolicy` | 挂载于 Activity 根级 `decorView`，原生 Canvas + `EVEN_ODD` 真实 View 镂空（多目标 `Path.Op.UNION` 合并防反向填充）+ 柔和描边，真实底栏/动效持续渲染不截屏；支持 `BlockAll` / `PassThroughTarget` 真实手势透传、上/下/左/右/自动定位与无缝指向箭头、状态栏/导航栏安全区避让、昼夜主题、系统返回键关闭与独立 `pm_feature_guides` 持久化（仅用户关闭/确认/返回/业务 `complete()` 永久记录，切后台/销毁不误标）；预留 `stepIndex`/`totalSteps` 多步骤扩展。所有业务聚焦式引导统一复用本组件，不在业务页自写遮罩。 |
| 悬浮底栏与导航设置 Sheet | 主页经典/单岛/双岛底栏及长按呼出设置面板 | `ui/widget/PmFloatingBottomNavView.kt`、`ui/widget/PmBottomNavLens.kt`、`ui/widget/PmBottomNavLiquidDroplet.kt`、`ui/widget/PmGlassLightController.kt`、`ui/widget/PmLiquidSpringPhysics.kt`、`ui/home/MainBottomChromeController.kt`、`ui/dialog/BottomNavStyleSettingsBottomSheet.kt`、`ui/home/BottomNavFeatureGuide.kt` | `bottom_sheet_bottom_nav_style_settings.xml`、`PmSegmentedControl`、`PmSwitch` | 双层柔光外投影、类 macOS Dock 缓动、1:1 AGSL 透镜底盘与真折射水滴、长胶囊按压扩张和拖动跟手、可选重力动态边缘高光。经典、单岛、双岛支持长按 300ms 呼出设置。分段器采用「左标题 + 右分段器」布局，设置包括「底栏效果」「动态边缘高光」「打开播放界面」和点击、长按、拖动三项触感。 |

## 萤火贡献中心

- 页面：`activity/CredentialContributionLoginActivity.kt`、`res/layout/activity_credential_contribution_login.xml`；三栏「贡献榜 / 我的 / 明细」，旧独立历史 Activity 与布局已移除。
- `ui/credentialcontribution/FireflyLeaderboardPage.kt`、`FireflyMyContributionsPage.kt`、`FireflyRewardsPage.kt` 共用 `FireflyUi.kt` 与现有 retained pager、动画 Tab、顶部羽化列表、音源标签、品牌加载和空状态组件。
- `ContributionAuthBottomSheet.kt` + `bottom_sheet_contribution_auth.xml` 复用 `PmBottomSheet`、`PmSheetLayout`、`PmMinimalDialog` 与 `CredentialContributionViewModel`；关闭时取消未完成授权。音源及登录方式均使用 44dp 等宽 `PmSegmentedControl`，KG/WY/QQ 标签使用现有音源昼夜语义色；明细筛选复用 32dp 分段控件，更新选中状态不重建。二维码白底不随主题反色。
- 萤火授权与 KLAUTO 登录的短信模式共用 `include_pm_sms_login_fields.xml`、`include_pm_sms_login_action.xml`、`PmSmsLoginSheet.kt`。表单沿用修改手机号的全宽号码框和验证码同行按钮。与兑换码中心统一接入 `PmBottomSheet.bindIme(..., SHEET_WHOLE_TRANSLATE, maxHeightFraction = 0.85f)` 整卡逐帧跟手避让，表单在可用窗口内滚动，确认区固定底部且不二次平移，收键盘走 `PmImeActions`。
- 成长值进度卡兼容服务端可空字段；本人进度、前三名和榜单行均展示账号头像，旧服务端或加载失败时使用默认头像；昵称保持脱敏。旧服务端不支持榜单时显示友好占位，不生成假数据。

## 设置与表单

| UI 类型 | 用途 | 优先参考位置 | 相关封装 / 样式 | 备注 |
| --- | --- | --- | --- | --- |
| 设置普通行 | 设置页入口、右侧摘要、箭头 | `pm/app/src/main/res/layout/item_settings_row.xml` | `SettingsActivity` | 新增设置入口优先复用。 |
| 设置开关行 | 设置页开关项 | `pm/app/src/main/res/layout/item_sub_settings_switch.xml` | `PmSwitch`、`Widget.Pm.SettingsSwitch` | 不要为设置开关另写一套样式。 |
| 无图标二级设置页 | 播放、下载、数据等分组设置页 | `pm/app/src/main/res/layout/activity_sub_settings.xml`、`item_sub_settings_*.xml` | `SubSettingsFragment`、`SubSettingsAdapter`、`SubSettingsItem`、`SongSourceTagBinder`、`PlaybackSettingsFragment`、`DownloadSettingsFragment`、`DataManagementFragment` | 子页只声明标题、分组和 Option / Navigation / Info / Switch；`Info` 是只读信息行，不显示箭头、不响应点击；`Option` 支持可选 `sourceTag` 在标题右侧复用 `SongSourceTagBinder` 展示 `K` / `Y` 标签；`summary` 可选，有说明时使用较小、较淡的第二行，无说明时保持原单行布局。 |
| 缓存分类卡片 | 设置/工具页统计卡片 | `pm/app/src/main/res/layout/include_cache_category_card.xml` | `CacheManagementFragment` | 有标题、说明、大小、操作按钮。 |
| 登录表单 | 账号/第三方导入登录表单 | `pm/app/src/main/res/layout/activity_login.xml`、`pm/app/src/main/res/layout/include_playlist_import_kg_login.xml` | `LoginActivity`、`WyPlaylistLoginActivity` | 输入框、验证码按钮、扫码占位可参考。 |
| 本地歌单创建表单 | 新建歌单，仅输入名称并与初始歌曲事务保存 | `pm/app/src/main/res/layout/dialog_create_local_playlist.xml` | `LocalPlaylistCreateDialog`、`PmSlotDialog`、`dialog_account_profile_edit_username.xml` | “我的”、单曲和批量添加共用，使用昵称弹窗同款 M3 单行输入；创建时不提供封面选择，支持失败重试与提交防重；封面编辑仍由 `PlaylistEditActivity` 承载。 |
| 账号资料 | 原生账号资料查看和编辑 | `activity_account_profile.xml`、`activity_account_profile_refreshed.xml`、`include_account_profile_avatar_chip.xml`、`bg_section_bar_emerald.xml`、`bg_account_profile_stat_icon_rose.xml` | `AccountProfileActivity`、`RefreshedAccountProfileView`、`AccountPasswordDialog.kt`、`PmDatePickerBottomSheet` | 两种布局共用底部居中的头像更换药丸，均区分「昵称」与「登录名」两行。经典模式从底部保存；焕新模式顶部为 3 列 64dp 语义渐变统计卡（Rose/Amber/Sky，无水印），分组标题带 `3.5×14dp` 多彩竖线（Sky/Emerald/Violet），滚动磨砂顶栏与右上角保存呈现；性别使用通用选项 Sheet，生日使用可复用 `PmDatePickerBottomSheet`，签名使用页内 M3 多行输入框。改密复用 `PmSlotDialog` 与三个密码输入项。 |
| 三列日期滚轮 BottomSheet | 生日等公历年月日选择与清除 | `layout_pm_date_picker_sheet.xml`、`bg_bottom_sheet.xml`、`include_pm_bottom_sheet_handle.xml` | `PmDatePickerBottomSheet`、`PmDateWheelState`、`PmDateWheelLimits`、`PmBottomSheet` | 复刻 `SettingsOptionPickerBottomSheet` 容器样式（24dp 顶圆角、拖手、导航栏安全区、`PmMessage.register`），三列 `NumberPicker` 按 `minDate..maxDate` 与闰年动态联动，越界平滑夹紧最大值；未传初始值默认定位 `2000-01-01`，支持可选「清除」按钮。 |
| 双列时间滚轮 BottomSheet | KLAUTO 定时等 24 小时 `HH:mm` 选择 | `layout_pm_time_picker_sheet.xml`、`bg_bottom_sheet.xml`、`include_pm_bottom_sheet_handle.xml` | `PmTimePickerBottomSheet`、`PmBottomSheet` | 同 `PmDatePickerBottomSheet` 规范，双列 `NumberPicker`（00–23 时、00–59 分，循环滚动 + 实时 `HH:mm` 预览）与 44dp 底部胶囊按钮。 |
| 纯文本协议 | 服务协议、隐私政策正文 | `pm/app/src/main/java/cn/partialy/pm/activity/setting/SettingAboutFragment.kt` | 复用页面内统一文本 Sheet，保留原文换行 |
| 故障上报能力卡片 | 本地故障统计和立即上报 | `pm/app/src/main/res/layout/activity_data_management.xml` | `DataManagementFragment`、`FaultReportRepository`、`PmMinimalDialog` | 与导入与导出页其他卡片统一使用圆角卡片、指标磁贴和 TonalButton；无待上报数据时禁用按钮，确认上传复用通用居中弹窗。 |

## 列表、卡片与行项目

| UI 类型 | 用途 | 优先参考位置 | 相关封装 / 样式 | 备注 |
| --- | --- | --- | --- | --- |
| 通用歌曲列表行 | 搜索、歌单详情、收藏、本地/已下载、云盘、首页每日推荐、发现新歌、歌手主页、专辑详情 | `item_song_list.xml` | `SongListItemBinder`、`SongListPlaybackStateObserver`、`PlayingSpectrumView` | 全站标准：行尾不外露下载按钮，下载统一收口至 `SongMoreMenu`；仅按页面策略配置红心收藏（`showLove`）与更多（`showMore`）；当前歌曲歌名/歌手使用 primary，封面显示三线频谱，播放时跳动、暂停时静止。首页/发现横向网格与骨架态均复用本组件。 |
| 播放器队列歌曲行 | 播放器队列 | `item_song_list.xml` | `PlayerQueueAdapter`、`SongListItemBinder` | 复用通用歌曲行，末尾操作按队列状态显示删除或拖动手柄。 |
| 歌单列表行 | 我的歌单、选择歌单、搜索歌单 | `item_mine_playlist_row.xml`、`item_pick_local_playlist_row.xml`、`item_search_playlist.xml` | `MinePlaylistsAdapter`、`SearchPlaylistAdapter` | 封面、标题、副标题、更多按钮参考。 |
| 首页推荐歌单卡片 | 首页横向/网格歌单卡片 | `item_home_recommend_playlist.xml` | `HomeRecommendPlaylistAdapter`、`HomePlaylistGridAdapter` | 首页歌单卡片优先复用。 |
| 首页功能卡片 | 云盘、每日推荐、雷达歌单入口 | `item_home_feature_card.xml` | `HomeFeatureCardsAdapter` | 第一张固定进入云盘共享音乐空间，三张卡片使用无内嵌文字的简约底图并由布局统一叠字；卡片固定 `128dp × 170dp`，横向间距 `10dp`，约露出半张第三卡；外部阴影保持 `1dp`，底部使用 `80dp` 的透明到深色渐变羽化层承载标题/描述；“今日推荐”左上显示动态 `M-d 周X` 日期标签，不得恢复为静态日期。 |
| 首页每日歌曲 / 发现跨源新歌网格 | 首页横向 6 行与发现页横向 4 行歌曲网格 | `item_song_list.xml`、`item_discover_new_songs.xml` | `HorizontalSongGridAdapter`、`HomeDailySongGridAdapter`、`HomeHorizontalStripRecyclerView` | 统一复用通用歌曲行；Adapter 固定 90% 屏宽、72dp 行高与骨架/播放态/红心联动；首页「今日歌曲推荐」按 6 行 420dp 展示，发现页「跨源新歌速递」按 4 行 288dp（`@dimen/discover_new_songs_rv_height`）展示（遵循通用歌曲行标准，不外露行尾下载按钮）。 |
| 云盘数据概览与功能专区 | 首页云盘 Hero 指标卡片、三入口卡片与最近更新预览 | `fragment_cloud_music.xml`、`bg_cloud_music_entry_card.xml`、`bg_cloud_music_summary.xml`、`bg_cloud_music_icon_history.xml` | `CloudMusicFragment` | 包含共享音乐空间 Hero 卡片（3指标：歌曲总数、我的贡献、最近更新）、功能专区（搜索云盘、我要投稿双列卡片 + 投稿记录全宽卡片）、最近更新预览（前 3 首）。 |
| 云盘独立搜索页 | 云盘全局检索与全量分页浏览 | `CloudMusicSearchActivity`、`activity_loved_songs_search.xml` | `CloudMusicSearchActivity`、`CloudMusicListAdapter` | 复用收藏搜索同款布局，默认展示全部云盘歌曲支持滑动分页加载，输入关键词实时防抖检索。 |
| 搜索发现态 / 联想建议 | 搜索页历史、猜你喜欢、大家都在搜与实时联想 | `activity_search.xml`、`item_search_recommend.xml`、`item_search_hot_rank.xml`、`item_search_suggestion_direct.xml`、`item_search_suggestion.xml` | `SearchDiscoverySampler`、`SearchHeaderScrollPolicy`、`SearchRecommendAdapter`、`SearchHotRankAdapter`、`SuggestionsAdapter`、`PmFeatheredGlassView`、`bg_search_guess_*.xml`、`ic_left_top_24.xml` | 发现/联想态走范式一（淡蓝白顶底 + 4–20dp 清透磨砂羽化 + 滚动期搜索框通透切换），搜索框内置 `clearInputButton` 一键清空；发现态取消快捷入口卡，由 `SearchDiscoverySampler` 从 `search/hot` 展平去重后随机抽「猜你喜欢」6 条（2 列 4 色 + 2 灰左浅右极浅单层 16dp 渐变卡，点「换一批」带旋转动效且仅重抽本区）与「大家都在搜」15 条（无框排行，前三序位色高亮，仅 `reason` 非空时显示描述，无热度与热/新角标）；联想态首行展示「搜索 “xxx”」直搜入口、关键词不区分大小写高亮及右侧 `ic_left_top_24` 回填按钮，新输入取消旧 `suggestionJob` 并清空旧提示。 |
| 搜索音源选择器 | 搜索页当前音源与下拉选项 | `activity_search.xml`、`SearchActivity.kt` | `PmAnchoredSelect`、`SongSourceTagBinder` | 触发器随展开状态切换上下折箭，弹出卡片保留仅显示 K / Y / W 等音源标签，换项轻触感即时生效并播收起动画；不展示“小蓝 / 小红 / 小黄”平台别名。 |
| 搜索结果分页 | 搜索页单曲及歌单结果列表 | `item_search_load_more.xml`、`SearchLoadMoreAdapter`、`PmTopFadingRecyclerView` | `SearchActivity`、`SearchViewModel` | 结果态顶栏与单曲/歌单 Tab、音源选择固定透明不磨砂，下方单曲与歌单列表改用 `PmTopFadingRecyclerView`（范式二 4–16dp 顶部羽化，联动外观设置边缘羽化与羽化程度）；列表尾部药丸显示加载更多、加载中或重试，点击与滚动共用对应列表分页状态。 |
| 封面缩略图 | 封面选择、歌单封面列表 | `item_dialog_local_cover_thumb.xml` | `CreateLocalPlaylistCoverPickerAdapter` | 封面选择网格参考。 |
| 我的页面入口行 | 我的页收藏、本地、下载管理、设置和自建歌单入口 | `item_mine_favorites_row.xml`、`item_mine_local_music_row.xml`、`item_mine_cover_title_row.xml`、`item_mine_local_playlist_section_header.xml`、`item_mine_playlist_empty.xml` | `MineMyOverviewAdapter`、`MineMyTabFragment` | “下载管理”固定放在“我的音乐”下方、“设置”上方；固定入口和分组头由 Overview Adapter 承载；本地歌单分组头左侧为批量管理入口（`ic_list_check_24`，进入 `LocalPlaylistManagementActivity`），右侧保留新建入口；自建歌单行通过 ConcatAdapter 接在后面；页面级 RecyclerView 保持回收，Mine 根层固定 Header Overlay，AppBar 只负责头像折叠与 Tab 吸顶。 |
| 下载管理页 | 查看、搜索和批量删除下载任务 | `activity_download_management.xml`、`item_download_task.xml` | `DownloadManagementActivity`、`DownloadTaskAdapter` | 复用本地音乐的双文本 Tab 和本地歌单管理页的搜索/多选/底部操作栏；分为“下载中 / 已完成”，删除确认复用 `dialog_local_music_delete_confirm.xml`，可选择一并删除已记录的音频与歌词文件。 |
| 本地歌单批量管理页 | 搜索、选择及批量删除本地歌单 | `layout_pm_batch_selection.xml`、`item_pm_batch_playlist.xml` | `LocalPlaylistManagementActivity`、`PmBatchSelectionController`、`PmBatchPlaylistAdapter` | 只读取 `CollectedPlaylistType.LOCAL`；筛选、全选和反选基于完整快照，界面先显示 40 条并在临近末尾追加，底部直出红色 `删除(N)`，删除确认复用 `PlaylistDeleteConfirmation`，列表状态以 `playlistsFlow` 为权威。 |
| 本地歌单歌曲批量管理页 | 搜索、选择及批量管理指定歌单歌曲 | `layout_pm_batch_selection.xml`、`item_pm_batch_song.xml` | `LocalPlaylistSongManagementActivity`、`PmBatchSelectionController`、`PmBatchSongAdapter` | 复用统一多选骨架与歌曲多选行；只读取目标本地歌单歌曲；支持防抖搜索、40 条窗口滑动分页、全选/反选与「操作」向上弹出 `PmAnchoredMenu`（下载 / 添加到 / 删除），删除确认复用 `PmMinimalDialog` 危险色弹窗，状态以 `playlistsFlow` 与数据库快照同步。 |
| 我的收藏歌曲批量管理页 | 搜索、选择及批量管理收藏歌曲 | `layout_pm_batch_selection.xml`、`item_pm_batch_song.xml` | `LovedSongsManagementActivity`、`PmBatchSelectionController`、`PmBatchSongAdapter` | 复用统一多选骨架与歌曲多选行；只读取我的收藏歌曲；支持防抖搜索、40 条窗口滑动分页、全选/反选与「操作」向上弹出 `PmAnchoredMenu`（下载 / 添加到 / 删除），取消收藏确认复用 `PmMinimalDialog`，状态通过 `LoveManager.loveListFlow` 同步。 |
| 主界面侧拉栏账号头与功能卡 | 系统账号、设置/扫码、三方账号管理、链接导入和定时关闭 | `main_drawer_content.xml` | `MainActivity`、`ThirdPartyAccountsRepository`、`SongSourceTagBinder` | 底栏复用设置、扫码、反馈同款 64dp 图文按钮；常驻显示「扫一扫 / 反馈 / 设置 / 切换本地」（点击切换至 `LocalMainActivity` 纯本地模式）。顶部系统账号保留；三方账号改为“导入歌单 + K/Y 标签 + >”单行入口，标签只有已校验有效时亮起，其余灰色；点击整行进入三方账号管理，导入按钮位于管理页底部。 |
| 定时关闭 Sheet | 四档快捷时长、自定义时长、完整歌曲开关、剩余时间、更新与取消 | `bottom_sheet_sleep_timer.xml`、`bg_bottom_sheet.xml`、`bg_lyric_settings_stepper.xml` | `SleepTimerBottomSheet`、`PmBottomSheet`、`SleepTimerManager`、`SleepTimerRules`、`MusicController.setSongEndedInterceptor` | 复用统一 24dp 圆角容器、顶栏手柄、`PmSwitch`、步进器与 44dp 渐变/灰底按钮；快捷区不显示标题，四档使用等距 60dp 圆形双行按钮，上方为数字、下方为 `min`。未选中为透明背景、中性色圆边框和文本，选中为淡 primary 背景、primary 边框和文本。默认四档为 5/15/30/60 分钟，可在“播放设置 → 定时配置”修改；“自定义”范围 1～1439 分钟。完整歌曲开关只显示标题，倒计时结束转入等待态，并在自然播放完成时同步拦截自动续播后暂停。 |
| 定时快捷配置 Sheet | 修改定时关闭的四个快捷档位 | `bottom_sheet_sleep_timer_presets.xml` | `SleepTimerPresetSettingsBottomSheet`、`PlaybackSettingsFragment`、`SleepTimerManager.presets` | 位于“设置 → 播放设置 → 定时配置”，四个 Material 数字输入分别对应 Sheet 的四个圆形按钮，范围均为 1～1439 分钟，保存后播放设置摘要立即刷新。 |
| 我的页 VIP 到期标签 | 有效系统 VIP 的到期时间 | `fragment_mine.xml`、`bg_mine_vip_expiry_tag.xml` | `MineFragment.applyMineProfileTexts`、`AccountSessionStore` | 位于邮箱下方，复用音源标签的细边框、浅底、同色字视觉但使用金色；仅有效 VIP 显示，画面只显示本地时区 `yyyy-M-d HH:mm:ss` 时间。 |

## 播放相关

- 歌单与收藏独立搜索页的 52dp 播放栏使用不透明矩形 `bg_playlist_search_play_all.xml`，无分割线，0 首不播放；歌单详情、歌单及收藏搜索、云盘搜索、本地音乐和首页「今日歌曲推荐」共用 `Widget.Pm.GradientPlayAction`，按钮直径 36dp，内边距 4dp。
- 定时关闭自定义时间使用一起听同款双卡片和圆形加减按钮，小时/分钟可编辑，1～1439 分钟归一化；底部按钮上方显示预计停播时间。

| UI 类型 | 用途 | 优先参考位置 | 相关封装 / 样式 | 备注 |
| --- | --- | --- | --- | --- |
| 播放队列 BottomSheet | 当前播放列表、清空、队列空状态 | `pm/app/src/main/res/layout/bottom_sheet_playlist.xml` | `PlayerActivity`、`PlaylistAdapter` | 顶部居中手柄、左对齐粗体标题、右侧搜索与清空按钮。 |
| 歌单详情推拉门折叠工具条 / 搜索栏 | 四类歌单共用大封面 Header、双按钮、顶栏三动作及 52dp 折叠工具条 | `pm/app/src/main/res/layout/activity_playlist_detail.xml`、`item_playlist_detail_header.xml`、`playlist_detail_sticky_play_all.xml` | `ui/playlistdetail/PlaylistDetailHeaderController`、`PlaylistDetailContentAdapter`、`PlaylistDetailInteractionController`、`PmAnchoredSelect` | 与“我的”页同构：全宽封面信息区位于 `CollapsingToolbarLayout` 的 parallax 层，顶部 Header 按相同 200dp进度渐显，唯一 52dp 工具条作为 AppBar 固定子项随内容上移，完全吸顶时切为直角背景；顶栏固定搜索/分享/更多（标题最多 1 行尾部省略），工具条左侧为与「今日歌曲推荐」共用的蓝色渐变圆形播放按钮 + 13sp 曲目数，右侧排序按钮通过 `PmAnchoredSelect` 即时切换默认/歌名 A-Z/歌手 A-Z。不得加入 RecyclerView Header、Anchor 手动位移或双工具条切换。 |
| 歌单列表底部状态 / 增量加载指示器 | 歌单详情流式拉取剩余歌曲底部加载指示器与到底提示 | `pm/app/src/main/res/layout/item_playlist_detail_status.xml` | `PlaylistDetailContentAdapter.StatusViewHolder`、`CircularProgressIndicator` | 包含 18dp 旋转 `CircularProgressIndicator` 与 14sp 次级文字；流式加载中显示指示器与“正在加载剩余歌曲…”，全部完成或无更多时隐藏指示器并显示“已经到底了~”，初始与空搜状态自适应居中。 |
| 收藏独立搜索页 | 从“我的收藏”右上角进入，实时过滤收藏歌曲 | `pm/app/src/main/res/layout/activity_loved_songs_search.xml` | `LovedSongsSearchActivity`、`PlaylistDetailContentAdapter`、`HomeMiniPlayerBinder` | 查询为空时保留搜索栏与迷你播放器；按歌名/歌手过滤展示，播放仍使用完整收藏列表并按 `type + id` 定位。 |
| 歌单收藏独立搜索页 | 从“歌单收藏”右上角三点菜单的“搜索”进入，实时过滤收藏歌单 | `pm/app/src/main/res/layout/activity_favorite_playlists_search.xml` | `FavoritePlaylistsSearchActivity`、`HomePlaylistGridAdapter`、`HomeMiniPlayerBinder` | 无播放全部工具条；按歌单名称过滤展示 3 列卡片网格，点击跳转对应平台歌单详情。 |
| 歌词设置面板 | 四分区设置、固定预览、滑轨、分段按钮、长按步进器 | `pm/app/src/main/res/layout/bottom_sheet_lyric_settings.xml` | `LyricSettingsSheet`、`LyricSettingsStepper`、`LyricSettingsSheetWindow` | 与一起听 Sheet 一致：左右/顶部 16dp、标题高 40dp、首内容/分区间距 12dp、底部 16dp、卡片左右内边距 12dp、步进按钮 30dp；复用原背景/卡片，固定头部与预览，下方独立滚动，最大约 80% 可用窗口，IME 或小窗口不足时收起并暂停预览；预览测量按最新 16dp 外边距计算。 |
| 迷你播放器 | 52dp 底部悬浮黑胶胶囊、环形进度、气泡水底盘、队列弹窗与按压反馈 | `pm/app/src/main/res/layout/home_mini_player.xml` | `HomeMiniPlayerBinder`、`MiniPlayerCardView`、`MiniPlayerCoverMotion`、`MiniPlayerProgressRingView`、`MiniPlayerSparklingWaterView`、`MiniPlayerPressFeedback`、`PlayerQueueBottomSheet`、`MiniPlayerWaterSettingsBottomSheet` | 全站宿主页（含纯本地模式 `LocalMainActivity`）共用，点击经 `BaseActivity.openEmbeddedPlayer(sourceAnchor = mini.miniPlayerCard)` 触发果冻展开；含 44dp 黑胶 + 38dp 旋转封面 + 42dp 环形进度与 195° 缓冲流光 + 500ms AVD 播放键 + 队列键直开 `PlayerQueueBottomSheet` + 气泡水 Canvas 底盘（4 模式、色调联动、播放/队列键触发水波、仅播放时封面定时波纹 3/5/8s/关闭（暂停或缓冲时重置计时）与高级设置实时预览 Sheet）。高级设置使用有界 Sheet 高度与加权滚动区，固定 68dp 操作栏（44dp 胶囊按钮），导航栏 Insets 只处理一次，不手动测量已布局的子控件。 |
| 内嵌全屏播放器与连续形变转场 | 全站（在线/纯本地/抽屉页）点击 MiniPlayer 或封面圆岛单组件双布局连续形变与自然收尾 | `ui/player/PlayerOverlayFragment.kt`、`ui/player/PlayerJellyTransitionController.kt`、`ui/player/PlayerJellySpringMath.kt`、`ui/player/PlayerMorphInertia.kt`、`ui/player/PlayerInteractiveMorphGesture.kt`、`ui/player/PlayerMorphModels.kt`、`res/layout/fragment_player_overlay.xml`、`res/values/ids_player_overlay.xml` | `BaseActivity.openEmbeddedPlayer`、`PlayerHostBridge`、`AppleCoverGalleryController.setMorphState`、`PmFloatingBottomNavView.resolvePlayerAnchorView`、`PlayerActivity` | 宿主页保持 `1.0` 静止无压暗，形变期间独占渲染（真实迷你条 `INVISIBLE` 暂停旋转，终点同帧交还显示权）；封面中心取自不旋转 `miniPlayerVinylHost` 且仅旋转内图；高度比 `r = H / h` 驱动 `3.6h → 1.4h` 单行收拢并锁定顶边，底边携 `0..0.10h` 速度拖尾收尾；单一主歌名 + 行内歌手后缀全程可见、亮度自适应高对比、GPU `clipBounds` 防侵入按钮；展开弹簧 `145/0.90` 从按压缩放顺滑抬起，外部通知/NFC/深链仍走 `PlayerActivity` 薄壳。 |
| 播放按钮缓冲态 | 主播放按钮和迷你播放器缓冲反馈 | `pm/app/src/main/res/drawable/ic_loading_loop_24.xml` | `PlaybackButtonStateRenderer` | VectorDrawable 只承载图形；Media3 `STATE_BUFFERING` 时由 ObjectAnimator 以 1.5 秒周期持续旋转，销毁时必须释放。 |
| 动态歌词背景 | 单 Canvas 封面色板光场与静态模糊回退 | `ui/player/background/FlowingCoverBackgroundView.kt`、`PlayerBackgroundController.kt` | `PlayerFlowBackgroundConfig`、`SettingsPrefs` | 动态完全隐藏模糊纹理；1250ms 色板插值保留运动相位，30/15fps 与系统禁动画/生命周期降级。 |
| 动态背景设置 Sheet | 歌词样式同款细滑轨、三段色彩模式、独立预览与草稿保存 | `bottom_sheet_dynamic_background_settings.xml` | `DynamicBackgroundSettingsSheet`、同一背景 Controller | 默认/自定义摘要；标题右侧 refresh 图标仅重置草稿；复用歌词不透明度 SeekBar drawable 和三段选择颜色，16dp 外边距、12dp 分组卡片内边距、圆角预览；固定取消/保存区，`DynamicBackgroundSettingsWindow` 根据安全窗口分配列表高度，小窗口先隐藏预览；取消丢弃、保存原子写入、关闭释放 15fps 预览，无曲使用默认色板。 |
| 播放器四列操作宫格 | 播放器更多操作，复用原生 Sheet 并按上下分区 | `PlayerActionGrid`、`layout_action_menu_bottom_sheet.xml` | `SongInfoHeaderBinder`、`BottomSheetDialog` | 固定四列，关闭当前 Sheet 后触发选择的动作。 |
| 播放设置 Sheet | 播放器「更多 → 播放设置」 | `bottom_sheet_playback_settings.xml`、`PlaybackSettingsSheet` | `PmBottomSheet`、`PmSheetLayout`、`SubSettingsAdapter`、`PlaybackSettingsControls` | 经典和焕新沿用二级设置行。屏幕常亮使用扫码页的 `ic_lighting_24`，与无源自动下一曲一起用 `PmSwitch`。播放失败处理及与其他应用同时播放复用 `showSettingsOptionPicker`。 |
| 歌曲评论页 | KG/WY/QQ 单曲评论、楼中楼、语音药丸与图集 | `activity_song_comments.xml`、`SongCommentsActivity`、`SongCommentAdapter`、`CommentTextFormatter`、`CommentVoiceWaveView` | Material `AppBarLayout`、`RecyclerView`、内置 `repliesBox`、Payload 局部刷新 | 顶栏滚出渐显迷你歌曲条，歌曲卡展示 `KG` / `WY` / `QQ` 标签；QQ 楼中楼点击「共 X 条回复」分页加载；每条主评对应稳定槽位与柔和卡片楼中楼（22dp 头像、`楼主` 标签），展开/收起及语音进度经 `DiffUtil` Payload 局部刷新，不触发头像/图片重载闪屏，收起自动锚定主评；回复过滤楼主、4 档不带秒时间、Emoji + 贴纸徽章；图片点击调用 `ImagePreviewDialog` 支持同评论多图左右滑与缩放。 |
| 通用多图缩放预览弹窗 | 评论图片、云盘投稿封面、反馈历史图全屏查看 | `ui/dialog/ImagePreviewDialog.kt`、`ui/widget/ZoomableImageView.kt`、`res/layout/dialog_image_preview.xml` | `ViewPager2`、`ZoomableImageView`、Coil、SystemBars Insets | 全屏纯黑遮罩，支持双指 1x–4x 缩放、双击 2.5x/1x 切换、放大拖拽与 `ViewPager2` 边缘手势协同左右切图、多图页码 `1 / N` 指示与单击关闭。 |
| 通用图片编辑器 | IM 图片发送、反馈表单附件、相册头像 | `ui/imageeditor/`、`res/layout/activity_pm_image_editor.xml` | `PmImageEditorContract`、`PmImageEditorActivity` | 支持多图缩略图切换、裁剪、旋转、涂鸦与打码。每张图片保存带源指纹的归一化指令，保留最近 20 步撤销，当前图工作边长最多 2048px。缩略图、变换和合成由 `PmImageEditorRenderer` 后台执行，批量导出逐项校验并清理失败产物。反馈和头像使用返回图继续走对应压缩策略，IM 原图策略保留。 |
| 双页播放器 | 中央封面/歌词横向切页与顶部分页指示器 | `player_page_cover.xml`、`player_page_lyrics.xml` | `PlayerPagesController`、`PlayerPagesAdapter`、`PlayerPageIndicatorView` | 固定两页与单一状态来源，现有控制栏不参与切页；两页歌名/歌手紧接 headerBar，均在一起听时隐藏并保留标题槽；胶囊坐标不变。 |
| 深浅色通用兜底封面 | 歌曲/歌单缺图、初始占位与加载失败 | `drawable-nodpi/default_music_cover.webp`、`drawable-night-nodpi/default_music_cover.webp` | `SongListItemBinder`、`PlaylistCoverRequestBinder`、`MinePlaylistCoverResolver` | 同一个资源 ID 按 App 深浅色显示草地白天/窗台黑夜披萨；仅展示兜底，不写入元数据，不替换已选模板、收藏特色图或品牌头像。 |
| 封面 CD 与紧凑歌词 | 左侧半圆缺口封面、右侧半露 CD、三句单行歌词 | `PlayerCoverStageLayout`、`PlayerCoverNotchEdge`、`CompactDiscView`、`CompactDiscRenderer`、`CompactLyricsView` | `SongCoverRequestBinder`、`CoverFlowPaletteExtractor`、`SongCoverUrl`、`SongSourceTagBinder`、`CompactLyricRules` | 加载新图期间保留旧封面/CD，候选全部失败才用主题兜底；CD 共用背景原始主色采样，外圈淡亮色、约 20 道较宽同心纹，整盘旋转。缺口为黑点 1.125 倍；切歌 1 秒合拢、1 秒停留、1 秒展开，连续切歌合并；隐藏/离开取消复位，遵循系统禁动画。 |
| 经典封面长按唱片切歌 | 竖屏长按经典封面唤起 40% 高度无遮罩圆形唱片切歌卡片 | `ui/player/cdswitcher/ClassicCoverCdSwitcherController.kt`、`ClassicCoverCdDeckView.kt`、`ClassicCdArtworkLoader.kt`、`ClassicCoverFlyingDiscView.kt`、`layout_classic_cd_switcher_overlay.xml` | `CompactDiscRenderer`、`PlayerCoverStageLayout`、`PmSwitch`、`SettingsPrefs` | 固定预分配 5 槽位动态复用（稳态仅绘 3 张可见唱片，±2 隐藏预载，有界 12 首 LRU 缓存），全正向 0° 无旋转；无全屏暗遮罩保持原封面亮堂；标题栏为「播放队列 (x/N)」+ 右侧「自动收起」`PmSwitch`；左右首尾循环微阻尼触感预览不切歌，居中唱片上拖释放联动顶部旧 CD 收起居中、飞盘贴合渐隐换面与新 CD 抽出，下拖或当前曲上拖柔和回弹。 |
| 完整歌词渐隐与方向仲裁 | 普通/逐字歌词透明边缘与纵向浏览 | `LyricsFadeLayout`、`PlayerLyricsRecyclerView`、`KaraokeLyricsView` | `PlayerSwipeDirectionPolicy` | 中央横向交给 Pager，纵向保留浏览/中线 Seek/三秒恢复；多指重置本次方向，系统边缘返回优先。 |
| 歌词行 | 普通歌词 RecyclerView 行 | `pm/app/src/main/res/layout/item_lyric_line.xml` | `LyricsAdapter` | 非卡拉 OK View 的普通歌词行。 |
| Accompanist-Lyric | 类 Apple Music 的整页同步歌词与逐字渲染 | `player_page_lyrics.xml`、`include_lyric_settings_preview.xml` | `AccompanistLyricsHost`、`LyricSettingsSheet` | 通过 ComposeView 复用上游逐字绘制，PM 管理横向左/中/右与当前行上/中/下的布局，沿用 PM 歌词数据和播放时间轴。完整歌词页支持点行跳转，两级 Sheet 预览使用现有无声样本。“样式参数”复用独立参数 Sheet、色板和恢复默认按钮。 |
| 卡拉 OK 歌词 View | 逐字歌词渲染 | `pm/app/src/main/java/cn/partialy/pm/ui/player/KaraokeLyricsView.kt` | `LyricDisplayStyle`、`SecondaryLyricCanvasDrawer` | 自绘歌词，不要用普通 TextView 代替；支持翻译/音译共用槽位与按主词进度染色。 |
| 歌词副歌词线条切换 | 歌词页右下角音译/翻译切换胶囊与圆形按钮 | `pm/app/src/main/java/cn/partialy/pm/ui/player/SecondaryLyricToggleView.kt` | `player_page_lyrics.xml`、`SecondaryLyricMode` | 双轨为竖向药丸 `音`/`译` 二选一，单轨为圆形单字；默认 60% 次级色，激活 100% 纯白。 |
| 歌源标签 | KG/WY/KW/QQ/SODA/MIGU/CLOUD/LOCAL 标签 | `pm/app/src/main/java/cn/partialy/pm/ui/widget/SongSourceTagBinder.kt` | `song_tag_*` 颜色资源 | 歌源标识统一从这里绑定；KG/WY/QQ/SODA/MIGU/CLOUD 显示 16dp 圆角描边方块 `K` / `Y` / `Q` / `S` / `M` / `C`，QQ 用淡绿色，汽水用绿色，咪咕用淡红色。酷我 `W` 和 `WN` 共用橙色，`WN` 按字宽自适应并保持至少 16dp 高。Cloud 使用青绿色。LOCAL 保留自适应矩形，禁止调用方单独设置来源文案、背景或 padding。 |

## 状态、错误与 WebView

- `PmMessageHost` 胶囊中心位于窗口安全区域顶部起 33%，单曲下载与新建歌单分别显示业务成功消息；新建本地歌单成功提示必须在弹窗关闭后发出，且不重复通用计数提示。

| UI 类型 | 用途 | 优先参考位置 | 相关封装 / 样式 | 备注 |
| --- | --- | --- | --- | --- |
| 空态与错误插画 | 列表空、搜索空、收藏空、通用错误、连接异常、KG/WY 云盘未登录 | `ui/widget/PmStateIllustrationView.kt`、`PmStateMessageView.kt`、`PmPageErrorView.kt` | 同名 `res/raw`、`res/raw-night` Lottie 资源（含 `pm_cloud_kugou_unauth`、`pm_cloud_netease_unauth`） | 插画仅承载图形。容器负责可访问文案、平台去登录药丸、重试及反馈等动作。 |
| 个人云盘容量环 | 52dp 个人云盘容量环形进度与百分比 | `ui/local/cloud/CloudCapacityRingView.kt` | `item_local_cloud_capacity_header.xml` | 浅/深双主题自适应，支持系统动画开关，未知容量显示 `—%`。 |
| 列表加载 / 错误状态 | 歌单详情、列表加载失败 | `item_playlist_detail_status.xml` | `PlaylistDetailActivity`、`SongCommentAdapter`、`SearchActivity` 等 | 加载、重试、错误展示参考；评论加载行与搜索页初始加载复用同一布局。`CircularProgressIndicator` 默认 `gone`，显示时需显式置 `VISIBLE`。 |
| 通用 WebView 页面 | 联系我们、配置 HTML 内容等仍需网页承载的页面 | `pm/app/src/main/res/layout/activity_web_content.xml` | `activity/web` 相关页面 | 服务协议和隐私政策不再使用此容器。 |
| 云盘投稿中心 | 云盘投稿、投稿记录与重新提审统一页面 | `activity_cloud_music_submission.xml`、`include_cloud_music_submission_editor.xml`、`item_cloud_music_submission_history.xml`、`dialog_image_preview.xml` | `CloudMusicSubmissionActivity`、`CloudMusicSubmissionViewModel`、`CloudMusicSubmissionHistoryAdapter` | 使用 edge-to-edge 与顶部 HeaderBar 标签切换“我要投稿 / 投稿记录”；采用反馈同款虚线上传框、选中即时图片/卡片预览展示、全屏大图预览与一键清除，支持系统文件选择、URI 流式直传、元数据编辑确认、审核进度历史列表与驳回/待审状态下的重新提审。 |
| 分享详情页 | App 内打开音乐分享链接或本地查看详情 | `pm/app/src/main/java/cn/partialy/pm/activity/ShareDetailActivity.kt` | `activity_share_detail.xml`、`bg_share_detail_*`、`SongSourceTagBinder`、`ShareBottomSheet` | 歌单来源使用歌曲列表同款 K / Y 标签；本地详情右侧复用分享 Sheet，外链通过 `pisamusic://scan?type=music-share` 唤醒时右侧收藏 KG/WY 歌单。 |
| WebView 主框架错误 | 网页打开失败后的原生覆盖层 | `ui/web/WebPageErrorOverlayController.kt` | `PmPageErrorView` | 保留原网页、重试与关闭路径。子资源错误不替换整页。 |
| 安全区 / 系统栏与键盘适配 | edge-to-edge padding、双策略 IME 动画与键盘显隐 | `pm/app/src/main/java/cn/partialy/pm/ui/insets/SystemBarsExt.kt`、`PmImeInsetsPolicy.kt`、`PmImeAnimationController.kt`、`PmImeActions.kt` | `bindImeInsets`、`applySystemBarsInsets`、`PmBottomSheet.bindIme`、`PmImeActions` | 新输入页与弹窗按 5 种窗口模式归口，禁止同 root 重复注册 Insets 监听。 |
| 扫码页工具层 | 扫码返回、手电筒、相册识别 | `pm/app/src/main/res/layout/zxing_capture.xml` | `PortraitCaptureActivity`、`QrImageDecoder`、`ic_chevron_left_24.xml`、`ic_lighting_24.xml`、`ic_image_24.xml` | 保留 `@id/zxing_barcode_scanner` 以兼容 JourneyApps；顶部操作区避让状态栏/刘海，返回按钮与提示文案同一行；底部 25% 居中手电筒、右下角相册按钮使用 AppCompat 矢量图标。 |

### PM 状态接入清单

| 场景 | 入口与插画选择 |
| --- | --- |
| 普通列表空 | 本地音乐的本地、歌手、专辑、文件夹、KG/WY 占位，本地编辑和扫描，无曲目歌单，歌单/曲目管理，下载管理及下载列表，云盘歌曲与投稿记录，歌单分类/广场，导入候选，反馈历史、评论、播放队列、添加到本地歌单。默认 `LIST_EMPTY`。 |
| 搜索或筛选无结果 | 全局单曲/歌单、云盘、本地、我的收藏与歌单曲目、收藏歌单、管理/导入、歌单分类及匹配歌词。有效搜索或主动筛选完成且列表为空时用 `SEARCH_EMPTY`。 |
| 收藏为空 | 我的收藏歌曲、收藏歌单、收藏管理和「我的 → 歌单」使用 `FAVORITE_EMPTY`。 |
| 页面或首屏读取失败 | 全局搜索、首页推荐、歌单分类列表/广场、发现、云盘、投稿记录、反馈、分享、歌单详情、评论、普通/全屏 WebView、网易网页登录和设置内容页。业务、配置、HTTP 和未知错误用 `ERROR`，明确断网、DNS、连接或超时失败用 `NETWORK`。 |
| 保留现有交互语义 | 启动请求失败会自动进入本地模式，启动拦截沿用独立页面。字段校验、权限引导、无匹配能力提示、分页尾部错误、已有内容上的刷新错误和一次性消息保留轻量呈现。 |

## 待补充

| UI 类型 | 用途 | 优先参考位置 | 相关封装 / 样式 | 备注 |
| --- | --- | --- | --- | --- |
| PmMessage / 全局消息 | 轻加载、操作结果 | `ui/message/PmMessage.kt`、`PmMessageFlow.kt` | `bg_capsule_message.xml`、`ic_msg_{info,success,warning,error}_24.xml` | 胶囊点击透传；结果提示沿用优先级和 800ms 去重。`PmMessage.loading(activity)` 在浅色模式显示暗底浅色动效，在深色模式显示灰底深色动效，32dp 动画及静态回退按胶囊底色选取。关闭由调用方控制，操作结果可替换它。 |
| 品牌加载动画 | 轻加载胶囊、全屏遮罩、首屏、列表、分页、按钮及投稿等待 | `ui/widget/PmLoadingAnimationView.kt` | `raw/pisamusic_loading.json`、`raw-night/pisamusic_loading.json` | 跟随当前 Activity 的昼夜主题，可见才播放，系统动效关闭或解析失败时回退品牌静态图标；下拉刷新使用 PmBrandSwipeRefreshLayout，内置 H5 使用 shared/brand-loading.js（同源 JSON + 离线 Lottie Web）。Debug 包「设置 → 开发者调试」可预览两种样式。 |
| 我的页背景更换 | 点击折叠头图后更换 | `ui/mine/MineHeaderBackgroundController.kt`、`MineHeaderBackgroundStore.kt` | `fragment_mine.xml`、`ActionMenuBottomSheet`、`PmLoadingDialog` | 相册图转为 WebP 副本，验证后原子写入应用私有数据目录。网易云选项仅对有效登录态显示，头像入口优先处理头像点击。 |
| 我的页折叠顶栏账号入口 | 折叠时点击头像与标题 | `ui/mine/MineFragment.kt` | `fragment_mine.xml` | 保留原折叠阈值，已登录展示账号头像与用户名并打开资料，未登录展示 App Logo 与「Pisa Music」并打开登录。 |
| 骨架屏 / 占位加载 | 列表加载占位 | 待补充 | `bg_skeleton_rounded.xml` | 需要确认真实使用位置。 |
| 顶部标题栏 / 返回栏 | 原生页面顶部导航 | `activity_home_playlist_explore.xml`、`activity_playlist_detail.xml`、`activity_settings.xml` | `Widget.Pm.PageLeadingAction`、`ic_chevron_left_24.xml`、`pm_page_content_start` | 自定义顶栏使用 48dp 公共前导按钮；MaterialToolbar 同样使用 `ic_chevron_left_24`。 |
| 图片裁剪 / 头像选择 | 图片选择、头像裁剪 | 待补充 | 待补充 | 需要确认当前推荐实现。 |
## 最近补充

- 本地歌单编辑页：`activity_playlist_edit.xml`、`PlaylistEditActivity`、`ui/playlistedit/`；复用详情渐变背景及进入动画、一起听 Outlined 输入框颜色、`CreateLocalPlaylistCoverPickerAdapter` 与 `PmMinimalDialog`。首行封面在左，自适应宽“更换封面”药丸按钮在右上方，下方依次为两行名称、三行描述与全宽保存按钮；输入框统一 12dp 圆角，字数统计使用主题淡色。保存中旋转图标加文案，禁用操作，返回提示放弃草稿。`styles_playlist_edit.xml` 提供 M3 输入框与封面圆角。

- App 分享 Sheet：`ui/dialog/AppShareBottomSheet.kt`、`res/layout/bottom_sheet_app_share.xml`，从设置“关于”下方进入；复用 `include_share_info_header.xml`、`ShareQrBitmapFactory`、Material3 BottomSheet、Coil 与 PmMessage。图标/名称/版本、带白边黑白二维码、描述与“复制链接 / 更多”双圆形操作；链接操作使用 `bg_pm_sheet_primary_button` 和 `bg_pm_sheet_secondary_button`，远程图失败回退 `ic_pm_icon`。独立 AppShareRepository 提供按设备/账号隔离的专属缓存与刷新，不复用音乐分享 Sheet；二维码区复用 Material CircularProgressIndicator，首次加载禁用复制/更多，失败显示重试按钮，只有网络不可达才保留同身份离线码。

- 本地歌曲扫描页：`pm/app/src/main/res/layout/activity_local_music_scan.xml`，用于扫描歌曲初始页、扫描中、结果列表和底部导入栏；`LocalMusicScanActivity` 复用 edge-to-edge、安全区、Material 主按钮、`PmSwitch` 过滤设置和歌曲结果行。
- 导入与导出页面：`pm/app/src/main/res/layout/activity_data_management.xml`，保留本地数据指标磁贴；歌单与收藏、播放日志采用图标加标题左侧、操作按钮右侧的左右布局，歌单与收藏的“导入 / 导出”按钮保持同款；页面不展示额外说明文案，仍保留播放日志档位选择及清空确认；故障上报以同款卡片承载统计指标、上报按钮和必要时间信息；四张卡片使用统一的圆角、描边和内边距，前三张标题左侧使用 `data_icon_local.webp`、`data_icon_playlist.webp`、`data_icon_diagnostics.webp` 渐变图标；`DataManagementFragment` 复用 edge-to-edge、安全区、`showSettingsOptionPicker` 及 `PmMinimalDialog` 统一确认弹窗。
- 收藏与同步页面：`pm/app/src/main/res/layout/activity_favorites_sync_settings.xml`，采用账号卡片（圆形头像、昵称、VIP标识、未登录引导）、4 栏同步数据概览磁贴与同步状态控制卡片；`FavoritesSyncSettingsFragment` 复用 edge-to-edge、安全区及 Material 3 圆角卡片规范。
- 信息操作头部：`pm/app/src/main/res/layout/include_song_info_header.xml` 用于左侧图片、右侧标题/副标题；`SongInfoHeaderBinder` 绑定歌曲，通用操作菜单也可绑定圆形成员头像和在线状态。

## 在线歌单批量操作

| UI 类型 | 用途 | 参考位置 | 规则 |
| --- | --- | --- | --- |
| 在线歌单多选页 | KG/WY 歌曲搜索、多选、下载、收藏与添加到 | `activity/OnlinePlaylistBatchActivity.kt`、`layout_pm_batch_selection.xml`、`item_pm_batch_song.xml` | 复用 `PmBatchSelectionController` + `PmBatchSongAdapter`；启用槽位 3 轻量状态条展示增量加载/完成/失败重试；底部全选、反选、操作三项，「操作」向上弹出 `PmAnchoredMenu`；未完整加载时禁用全量全选，搜索外勾选保留。 |
| 三方歌单可选导入页 | KG/WY 候选歌单缓存、筛选、多选与增量导入 | `activity/ThirdPartyPlaylistImportActivity.kt`、`ui/mine/ThirdPartyPlaylistImportRules.kt`、`layout_pm_batch_selection.xml`、`item_pm_batch_playlist.xml` | 复用 `PmBatchSelectionController` + `PmBatchPlaylistAdapter`；启用顶栏刷新钮、音源筛选胶囊（`PlaylistSourceFilterPopup` + `PmAnchoredSelect`）与轻量状态条；底部固定全选、反选、蓝色 `导入(N)`；已导入项置标禁用且禁止重复勾选。 |
| 添加到目标选择器 | 单曲或批量添加到队列、已有或新建自建歌单 | `ui/dialog/AddToPlaylistBottomSheet.kt`、`res/layout/item_pick_local_playlist_row.xml` | 共用目标行、封面与队列计数；超过 100 首确认；返回实际新增、已存在与失败结果。 |
| 在线转本地确认与进度 | 完整抓取 KG/WY 歌单并事务创建本地副本 | `ui/playlistdetail/OnlinePlaylistToLocalCoordinator.kt`、`OnlinePlaylistToLocalViewModel.kt` | 复用 `PmMinimalDialog` 与 Material 加载指示器；加载可取消、保存不可取消；ViewModel 保留旋转会话，成功只跳转一次。 |
| 高清 Hero 封面 | 在线歌单详情大封面 | `ui/playlistdetail/PlaylistHeroCoverUrl.kt`、`PlaylistDetailHeaderController.kt` | 歌曲更多/分享详情与歌单详情统一优先 1024，失败按 720/480/240/原 URL 降级，再用既有占位；KG 解析模板及已知固定尺寸目录，WY 解析真实 query 尺寸并保留编码参数/fragment；列表缩略图独立取用。 |

- 歌词样式实时预览：`include_lyric_settings_preview.xml`、`bg_lyric_settings_preview.xml`、`ui/player/LyricPreviewController.kt` 与 `LyricPreviewSamples.kt`；8 秒原创三行无声样本，按当前样式复用原生渲染器或 AccompanistLyricsHost，透明覆盖阻断歌词触摸，样式变化保留时间轴；隐藏暂停、关闭释放、系统禁动画静态展示。预览基准 96dp、圆角 12dp，大字号按换行高度扩展。

## 下载管理双页（2026-12-05 重构）

- `DownloadManagementActivity` + `DownloadTaskPageFragment` + `DownloadManagementViewModel`：接入范式二（`PmTopAmbientBackdropView` 淡蓝白顶底 + 透明固定顶栏/工具条无底线 + `DownloadTaskRecyclerView` 继承 `PmTopFadingRecyclerView`，在 `onResume()` 热同步外观设置边缘羽化与 10–40dp 羽化程度，并保留 ViewPager2 边缘手势防拦截仲裁）。
- 顶栏与工具栏：复用 `PmAnimatedTextTabs` 实现靠左紧跟返回的 `下载中 N / 已完成 M` 双 Tab 与跟手渐变短下划线；「下载中」有任务时展示轻量队列摘要与 `全部暂停 / 全部继续` 胶囊 + 多选入口；「已完成」对齐本地音乐提供左侧 `Widget.Pm.GradientPlayAction`「播放全部」（带一起听拦截与懒加载队列）+ 右侧 `PmSearchExpandController` 折叠动画搜索与多选；右上角 `⋮` 菜单补入「下载设置」直达项。
- `DownloadTaskAdapter`、`item_download_task.xml`、`DownloadProgressBackgroundDrawable`：升级为 60dp 行高、14dp 圆角前景波纹、46dp 圆角封面、2B 第二行布局（`SongSourceTagBinder` 单字母音源标 + 4 档分色音质标前置 + 歌手 + 右侧等宽实时阶段/百分比）；整行进度填充增加 14dp 圆角 `clipPath` 裁切及 `PAUSED`/`SAVE_FAILED` 态，离屏/暂停自动停帧；终态默认仅异常态外显状态微标（`待修复 / 文件丢失 / 权限不足 / 存储不可用 / 文件不可访问 / 失败 / 已取消`），正常已完成曲目隐藏状态标减噪，并通过按 `rowRevision` 隔离的 `availabilityCache` 防止局部刷新闪烁。
- 行尾与弹层：终态行尾 `⋮` 及不可播终态行点击统一改用 `DownloadTaskActionMenu.showAnchored`（复用 `PmAnchoredMenu` + `AUTO` 上下自动翻转，并校验 `tag_download_task_id` 防止异步探活期间滚动复用错位），列表拖拽自动收起；`SAVE_FAILED` 升级为带提示横幅的统一 `ActionMenuBottomSheet`；详情继续沿用 `DownloadTaskDetailDialog` 的 `PmSlotDialog` 整行点击复制。
- 多选与悬浮 MiniPlayer：长按或工具栏进入原位编辑态，锁定 ViewPager2、隐藏底部悬浮 `HomeMiniPlayerBinder` 并升起圆角 20dp 统一多选 3 键底栏——「下载中」直出红色 `删除(N)`，「已完成」第 3 键为带角标的 `操作↑`（向上弹出 `PmAnchoredMenu(ABOVE)`：修复信息 / 删除）；入口 `DownloadManagementActivity.start()` 切为 `AppActivityTransitions.startMiniPlayerPage`。
- `DeleteDownloadTasksUseCase` 统一单条/多选/全终态清除的去重大小预览与结果汇总；确认瞬间抓取 ID，默认仅删记录，unfinished 任务等待停止并同步清专属临时文件。文件删除在仓库 canonical 路径锁内按实体分组，保护当前 LOCAL（含暂停）和未选共享引用，校验 sidecar 边界，失败保留记录。PROCESSING 删除先等待完成及 metadata 回调，避免跳过后状态失真。


## 下载管理双页 UI 增量索引（2026-12-05）

| 组件 | 场景 | Kotlin 入口 | 布局 / 资源 | 使用约束 |
| --- | --- | --- | --- | --- |
| 下载管理双页 | 下载中/已完成横滑、范式二顶栏、折叠搜索、队列子栏、原位多选与 MiniPlayer | `activity/DownloadManagementActivity.kt`、`ui/download/DownloadTaskPageFragment.kt`、`DownloadManagementViewModel.kt`、`DownloadTaskRecyclerView.kt` | `activity_download_management.xml`、`fragment_download_task_page.xml`、`bg_download_queue_pill.xml`、`colors_download_redesign.xml` | 入口走 `startMiniPlayerPage`；下载中不展示搜索；编辑锁定 ViewPager2 并隐藏 MiniPlayer；Fragment `onResume` 须调用 `applyAppearanceFromPrefs()` 热同步外观设置。 |
| 下载任务歌曲行 | 46dp 封面、2B 标签、整行圆角进度与终态异常减噪 | `ui/download/DownloadTaskAdapter.kt`、`DownloadProgressBackgroundDrawable.kt`、`DownloadStatusTagBinder.kt`、`DownloadQualityLabelFormatter.kt` | `item_download_task.xml` | 音源复用 `SongSourceTagBinder`；音质复用 `PmLocalBadgeBinder` 色阶分色；复选框复用 `PmBatchSelectionController.bindCheckboxVisual`；正常已完成隐藏状态微标，仅异常态外显；动画离屏/暂停停帧。 |
| 下载任务操作与详情 | 行尾锚点菜单、保存失败恢复、详情查看 | `ui/download/DownloadTaskActionMenu.kt`、`DownloadTaskDetailDialog.kt`、`DownloadTaskFileReader.kt` | `PmAnchoredMenu`、`ActionMenuBottomSheet`、`PmSlotDialog`、`bg_download_save_tip_banner.xml` | 终态行尾 `⋮` 走 `PmAnchoredMenu(AUTO)` 且异步探活返回前须校验 `tag_download_task_id`；`SAVE_FAILED` 走统一提示条 Sheet；单曲播放保留原队列，「播放全部」先拦截一起听并走懒加载队列。 |
| 下载任务批量删除 | 全选、反选、操作↑、清除全部与删除磁盘文件 | `download/task/DeleteDownloadTasksUseCase.kt`、`DownloadTaskRepository.kt` | `dialog_local_music_delete_confirm.xml`、`PmSlotDialog`、`bg_pm_batch_bottom_bar.xml` | 下载中第 3 键直出红色 `删除(N)`，已完成第 3 键 `操作↑` 向上弹出 `PmAnchoredMenu(ABOVE)`；默认只删除记录；物理文件删除须检查占用、共享引用、路径与文件删除错误；清除全部不受搜索限制。 |

- LOCAL绝对文件的单曲异步准备使用 `DownloadFileLocks.reserveForPlayback` / `DownloadPlaybackReservations.Handle`：创建MediaItem前在共同canonical锁内验证文件并持有预留，直到currentSong发布或失败/取消finally释放；删除在同锁内同时检查短期预留与currentSong，content://导入路径维持原流程。预留句柄跨挂起但不跨挂起持有监视器。仅清记录也清理FAILED/CANCELLED遗留专属part/stage（共享/非法路径保留，失败保留记录），不触碰正式音频/歌词索引。

## 歌单批量操作统一与长按预选（2026-11-10）

| 组件/能力 | 职责 | 主要位置 | 复用约束 |
|---|---|---|---|
| 歌单歌曲行长按 | 四种歌单详情长按进入批量页并选中 | `ui/widget/SongListItemBinder.kt`、`ui/playlistdetail/PlaylistDetailContentAdapter.kt`、`BatchLongPressGuard.kt` | 回调可选；只作用于歌曲行主体， RecyclerView 复用时重设监听 |
| 统一批量操作菜单 | 收藏/本地删除、下载、添加到；在线下载、收藏、添加到 | `ui/mine/PlaylistBatchActionCoordinator.kt`、`ui/widget/anchoredmenu/PmAnchoredMenus.kt` | 底部「操作」键向上弹出 `PmAnchoredMenu(ABOVE)`，下载项统一由 `createAnchoredBatchDownloadMenuItem` 构建（未登录置灰可点并引导登录）；危险操作单独确认，按实际结果解除勾选 |
| 混合音源批量下载 | LOCAL/不可播放过滤、分源选音质、汇总入队结果 | `ui/mine/PlaylistBatchDownloadPlanner.kt`、`activity/base/BaseDownloadActivity.kt` | 按源匹配音质；整体超过 100 首有效项先确认；退出取消后续弹窗，不取消已入队任务 |
| 添加到目标选择 | 当前队列、已有歌单、新建歌单，排除当前本地歌单 | `ui/dialog/AddToPlaylistBottomSheet.kt` | `excludeLocalPlaylistId` 可选且默认不排除；必须保留其他入口 |

## 本地歌曲编辑与长按（2026-11-12）

| 组件/能力 | 主要位置 | 使用约束 |
|---|---|---|
| 本地歌曲长按编辑 | `LocalMusicFragment`、`LocalMusicAdapter`、`LocalMusicActivity` | 复用 `SongListItemBinder.onLongClick` 和 `BatchLongPressGuard`，只在本地歌曲 Tab 开启；进入现有编辑页并选中、定位该歌曲，不触发播放。已下载 Tab 的更多菜单转到下载管理。 |
| 本地歌曲多选 | `LocalMusicEditActivity`、`PmBatchSelectionController`、`PmBatchSongAdapter`、`layout_pm_batch_selection.xml` | 底栏为全选 / 反选 / 操作（带角标，向上弹出「加入歌单 / 删除」）；首屏直显本地封面与持久化 `[L][音频等级][词]` 标签；选择使用索引 `recordId`，长按播放 ID 在权威列表加载后映射；全选/反选作用于完整搜索结果，保留筛选外选择；搜索、选择、滚动位置支持重建恢复；删除确认默认仅移除索引。 |


## 账号未关联数据导入（2026-11-14）

- `ui/dialog/UnassociatedLibraryImportPrompt` 复用 `PmMinimalDialog`，登录/注册完成与 `FavoritesSyncSettingsFragment` 的“导入本机未关联数据”共用确认；明确说明新建账号歌单副本、保留本机原件，取消不合并。确认受账号与 generation 守卫，页面销毁关闭等待，不使用通用加载框。LOCAL 异机占位复用 `SongListItemBinder` 灰态与“当前设备无文件”，更多/移除入口仍可用。

## 主歌词特效与参数设置（2026-11-19）

- 歌词特效专属参数 Sheet：`ui/player/lyricstyle/LyricStyleParamsBottomSheet.kt`、`res/layout/bottom_sheet_lyric_style_params.xml`；复用 `bg_lyric_settings_sheet`、顶部 `include_lyric_settings_preview` 实时预览、右上 `ic_restart_24` 恢复当前样式默认按钮、`bg_listen_together_create_card` 分组卡片、歌词设置同款 `PmSwitch`、分段按钮、细滑轨及圆形预设色板行（分段器由 `PmSegmentedControl` 渲染）；由 `LyricSettingsSheet` 显示设置区「样式参数」入口弹出（Accompanist-Lyric 和支持专属参数的内置样式显示），「歌词样式」与内置渲染器的「渲染帧率」复用 `showSettingsOptionPicker`（音质同款 Sheet）。
- 主歌词特效引擎：`ui/player/lyricstyle/` 下的 `KaraokeLyricLayoutEngine`、`KaraokeBrowseController`、`LyricFrameRateLimiter` 与 7 款独立 `LyricEffectRenderer`，由 `KaraokeLyricsView` 组合驱动；配置通过 `utils/localdata/AppConfigStore` 写入 SQLite `app_config` 表。
- 原生歌词颜色管理与通用取色器：`activity/LyricColorPresetsFragment.kt`（`activity_lyric_color_presets.xml`、`item_lyric_color_group.xml`、`item_lyric_color_pill.xml`、`bg_lyric_color_pill.xml`），全屏 Edge-to-Edge 复用 `@drawable/bg_account_login_gradient`，按分组展示 3 列圆角胶囊色板（左圆形色块、中间 Hex 文本、编辑态显示右侧删除按钮；默认隐藏删除图标，支持右上角三点菜单选择「编辑 / 重置」或长按任意色板进入编辑态），分组右侧「+ 添加」；颜色编辑/新增统一弹出通用原生 `ui/dialog/ColorPickerBottomSheet.kt`（`bottom_sheet_color_picker.xml` + `ui/widget/colorpicker/SatValPaletteView.kt` + `CheckerboardDrawable.kt`，色块下方居中展示 `RGBA(r, g, b, a)`）。

## 收藏歌单批量管理（2026-11-24；2026-12-05 已迁移至统一多选组件）

- `PlaylistManagementActivity` / `PlaylistManagementViewModel`：歌单 Tab 顶部固定搜索行的管理入口及长按初选定位；已迁移至 `layout_pm_batch_selection.xml` + `PmBatchSelectionController` + `PmBatchPlaylistAdapter`（旧 `activity_playlist_management.xml`、`PlaylistManagementAdapter`、`item_third_party_playlist_import.xml` 已清理）。
- `PlaylistSourceFilterPopup`：三方导入和收藏管理共用来源弹层（全部/KG/WY 与数量），锚定统一组件的 `sourceFilterPill`；管理底栏为全选、反选、红色直出 `删除(N)`，确认复用 `PlaylistDeleteConfirmation.showBatch`。
- 本地歌单管理已同步迁移至同一组件骨架与红色直出 `删除(N)`。

## 全局键盘动画与 Insets V2（2026-12-14）

- 核心内核：`ui/insets/PmImeInsetsPolicy.kt`（5 种窗口所有权、双策略状态机与安全高度计算）、`PmImeAnimationController.kt`（单根唯一 `OnApplyWindowInsetsListener` + `WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE)`，按差值增量施加 `translationY` 不覆盖业务动画）、`PmImeActions.kt`（统一 `WindowInsetsControllerCompat` 软键盘显隐）、`SystemBarsExt.kt`（保留 `applySystemBarsInsets(protectIme)` 源兼容并新增 `bindImeInsets`）。
- 窗口归口：`ROOT_IME_PADDING`（重列表/磨砂/固定底栏页用 `TRANSLATE_DEFERRED`，纯表单页用 `ANIMATED_PADDING`）、`SHEET_WHOLE_TRANSLATE`（矮输入 Sheet 整卡上移）、`SHEET_INTERNAL_COMPRESS`（高输入 Sheet 由 `PmBottomSheet.bindIme` 在 `design_bottom_sheet` 接管回调并用 `PmSheetLayout` 压缩 `pm_sheet_body`）、`DIALOG_SYSTEM_RESIZE`（`PmSlotDialog` 自动检测 `EditText` 启用 `adjustResize`）、`OBSERVE_ONLY`（特殊预览窗口与独立 `PmMessageHost` 只读观测）。
- `SongCommentsActivity` 评论互动 V1 接入契约：Manifest 声明 `adjustResize`，根容器走 `bindImeInsets(ROOT_IME_PADDING, EXTRA_OVER_NAV, TRANSLATE_DEFERRED, targets = listOf(PmImeTarget(commentComposer, FOLLOW_IME)))`，输入栏处理导航栏安全区、列表维持 `navBarBottomPx + composerHeight()`。

## 我的歌单固定工具行（2026-11-24；2026-12-06 对齐页内小搜索框）

- `fragment_mine_playlists_tab.xml` 在列表外提供固定工具行：复用 `bg_pm_search_inline` 页内小搜索框（`38dp`、`12dp` 圆角、左侧 `ic_search_24` 次要色与无底 `×`）、`ic_list_check_24` 批量管理、`ic_add_24` 导入；`MinePlaylistsTabFragment` 防抖筛选名称/简介、区分空列表与无结果，恢复搜索并按 View 生命周期取消旧查询。
- `fragment_mine.xml` 的 Tab 行恢复为居中双文字，不再承载管理/导入图标；列表内容与空态约束在工具行下方。

## 歌单收藏三点菜单（2026-11-24）

- `FavoritePlaylistsActivity` 只在本页将共享顶栏搜索按钮替换成 `ic_more_24`（48dp 热区、12dp 内边距）；`FavoritePlaylistMenu` 复用下载管理的 `layout_search_source_dropdown` 与 `item_compact_action_menu_row`。
- 依次为搜索（搜索图标）、多选（列表勾选图标）、导入（加号）；分别打开原搜索页、歌单管理页、三方导入页。先关闭菜单再跳转，销毁页面时释放菜单。

## 三方账号管理（2026-11-24）

- `ThirdPartyAccountsActivity`、`ui/thirdparty/`：共用 `item_third_party_account.xml`。未登录行的 48dp 头像区复用 `FireflySourceSegments` 彩标，显示 KG、WY、KL、QQ 或其他平台的 M、5、千。平台中文名与登录状态继续在行内显示。已登录行使用圆形头像，有昵称、VIP、音源标签和有效/过期状态。KG、WY、QQ 支持单账号/批量刷新，账号清除复用危险色二次确认，底部固定药丸进入三方歌单导入。三平台登录成功后按动态配置使用 `PmMinimalDialog` 显示 VIP 投稿邀请。
- 顶栏下方、滚动列表外固定两行自动刷新设置与上次尝试信息；开关复用 `PmSwitch`，说明和时间/结果使用次要文字色及小字号，时间按本地时区显示 `MM-dd HH:mm`。开启后进入页面按 24 小时间隔触发，刷新期间显示“刷新中”并禁用冲突操作；失败使用 `PmMessage.error` 按实际失败音源提示“KG刷新失败，请手动重新登录”/“WY刷新失败，请手动重新登录”，同时失败显示“KG、WY刷新失败，请手动重新登录”。
- 已登录的 KG、KL、WY、QQ 列表行和账号 Sheet 共用头像加载。加载中、缺失或失败时使用 Pisa Music 品牌图标 `ic_pm_icon`。
- `ThirdPartyAccountsRepository` 共享校验状态；失败保留原状态并经 `PmMessage.error` 提示固定文案。`MusicCookieManager` 的快照守卫保护校验、清除与候选缓存，结果按会话指纹持久化至 `AppConfigStore`。

## 侧栏常用入口（2026-11-24）

- `MainDrawerRevealLayout` / `activity_main.xml`：首页和「我的」共用右侧揭露侧栏，顶栏菜单位于搜索右侧。主页面固定圆角并左移缩小，底层侧栏居中缩放，按约 500ms 的贝塞尔曲线开合；焕新「我的」的 `profileHeroStage` / `mineSheetBody` 额外支持跟手左滑，`DrawerSwipeHitTest` 按 AppBar 可见范围和浮层遮挡判定起点，复用原进度状态机。侧栏内容为 `main_drawer_content.xml`，固定头像区含扫一扫胶囊，点击侧栏功能入口时立即收起，再执行功能动作。
- `DrawerQuickActions` / `item_drawer_quick_action.xml`：在同一功能卡中依次提供主题外观、意见反馈、系统公告和检查更新，复用提供的侧栏图标、主题选项 Sheet、既有页面；右侧显示模式图标或当前版本，再显示设置页同款箭头。
- 功能卡可垂直滚动，账号头固定；链接导入与定时关闭也保留同款箭头。MainActivity 创建/刷新/销毁快捷入口控制器，控制器先立即收起侧栏，再打开主题选择器。
- `DrawerDynamicMenusController` / `item_drawer_dynamic_row.xml` / `item_drawer_grid_entry.xml` / `bg_sidebar_red_dot.xml`：在 `drawerFixedActionsContainer` 下方拼接动态横栏分段，并在功能列表上方或下方渲染随列表滚动的四列宫格，入口使用圆形图标底色和下方名称；`SidebarIconBinder` 支持远程图片、内联 SVG 与 `SidebarPresetIconRegistry` 预置图标；`FullscreenWebContentActivity` / `activity_fullscreen_web_content.xml` 提供无顶栏全屏 WebView 及安全区 CSS 注入。

## 反馈记录列表与详情 Sheet（2026-11-24）

- 意见反馈表单的经典和焕新布局共用 `include_feedback_type_picker.xml` 及 `PmAnchoredSelect`。下拉框放在标题行右侧，选中类型的说明显示在下一行。

- `FeedbackHistoryFragment` / `FeedbackHistoryAdapter`（`activity_feedback_history.xml`、`item_feedback_history.xml`）：入口位于 `FeedbackFragment` 顶栏右上角；复用类歌曲列表排布与 `item_playlist_detail_status.xml` 分页底栏，左图/反馈类型图标圆角底占位（`bg_feedback_history_placeholder`）、中上类型下描述、右上时间下线条药丸状态（`bg_feedback_status_pill_pending` / `bg_feedback_status_pill_processed`）。
- `FeedbackDetailBottomSheet`（`bottom_sheet_feedback_detail.xml`）：复用 `ThemeOverlay_Pm_BottomSheetDialog` 与 `bg_bottom_radius_sheet` 展示类型、状态、反馈时间、处理时间、联系方式、描述与附件缩略图，点击附件复用 `dialog_image_preview.xml` 全屏预览。

## 网页加载失败覆盖页（2026-11-26）

- `ui/web/WebPageErrorOverlayController.kt` 在网页主框架加载失败时显示原生 `PmPageErrorView`。重试时保留错误层，原网页成功后移除覆盖层；全屏模式使用原生安全区。

- 游客播放配额提示：`GuestPlaybackQuotaDialog`（复用 `PmMinimalDialog`，去登录/取消，前后台事件统一去重）。

## 本地歌曲歌词匹配 Sheet（2026-12-03 更新）

- `bottom_sheet_lyric_match.xml` / `LocalLyricMatchBottomSheet.kt`：播放页直接弹出的底部 Sheet，顶部标题「匹配歌词」+ 右侧音源选择胶囊（`bg_lyric_match_source_select.xml` + `item_lyric_match_source_option.xml` + `SongSourceTagBinder`，默认 KG），下方直接铺搜索框与搜索按钮。
- `LyricMatchCardDeckView.kt` / `item_lyric_match_deck_card.xml` / `item_lyric_match_full_line.xml` / `item_lyric_match_status_card.xml`：iOS 后台风格纯阴影不透明卡片堆叠与弹性左右滑动舞台（`bg_lyric_match_card.xml` 日夜实心主蓝淡渐变、封面+歌名+`ic_scale_max_24`/`ic_scale_min_24` 线性展开按钮+歌手+5 行歌词预览+`bg_lyric_match_frosted_button.xml` 无边框磨砂「使用此歌词」按钮，展开后禁用横滑并滚动查看带 `mm:ss` 时间戳的全部歌词）与底部指示点；加载、无结果和请求失败时展示居中状态卡。无结果和失败复用 `PmStateIllustrationView` 及对应文案。

- 音质选择 `OptionPickerRows.kt` 的「仅下载」标签使用纯次级色文字，去锁图标；原禁用反馈不变。

## 范式一清透羽化磨砂顶栏与淡蓝白氛围背景（2026-12-04）

- `ui/widget/PmFeatheredGlassView.kt`：对齐 `UI_DESIGN_SPEC.md` §3.1 / §5.2 的通用清透磨砂 + 边缘羽化渐隐组件，支持 `FeatherEdge.BOTTOM`（顶栏向下羽化，`applyAppearanceFromPrefs()`）、`FeatherEdge.TOP`（底栏向上羽化，`applyBottomNavAppearanceFromPrefs()`）与 `FeatherEdge.NONE`（悬浮播放器无羽化实时模糊胶囊，支持 `bindBackdropSource(source, excludeBranch)` 排除自身分支采样并过滤旋转脏检）。磨砂开时 API 31+ `RenderNode` + `RenderEffect` 12dp 实时模糊采样 Backdrop 容器 + 清透盖色（API 29–30 降级渐变）；磨砂关时释放 `RenderNode` 并改用纯色画布底；边缘羽化开时延伸 10–40dp（默认 16dp）平滑羽化至透明，关闭或 `NONE` 模式时边缘平整收口。通过 `glassProgress`、`activeSolidHeightPx`、`samplingTranslationYOffset` 与防平移偏移补偿支持跟手渐变、吸顶融合与转场动画，全区域透传触摸事件，销毁时自动解绑监听并释放 `RenderNode`。
- `ui/widget/PmBackdropObservingLayout.kt`：监听后代重绘通知（`onDescendantInvalidated`）的 Backdrop 容器，内置 `isDescendantIntersectingBottomRegion` 零分配区域相交判断，用于主界面焕新底部导航栏实时磨砂刷新并过滤顶部高频动画干扰。
- `ui/widget/PmTopAmbientBackdropView.kt`：对齐 `UI_DESIGN_SPEC.md` §2.2 的顶部淡蓝白氛围弥散渐变（270–300dp 高度，底层线性渐变 + 双椭圆径向柔光，自动适配日夜画布 `#FBFBFD` / `#111318`，尺寸变化时预构建 Shader 零帧分配）。
- `activity/AppearanceSettingsFragment.kt`、`res/layout/item_sub_settings_stepper.xml`、`ui/settings/SubSettingsModels.kt`（新增 `SubSettingsItem.Stepper` 复用 `LyricSettingsStepper`）：设置首页「外观主题」下方新增「外观设置」（复用 `settings_ic_theme`），提供「磨砂玻璃」开关、「边缘羽化」开关与 10–40dp「羽化程度」数字步进输入器（边缘羽化关闭时禁用）。
- 首个落地标杆：`activity_song_comments.xml`、`SongCommentsActivity.kt`、`SongCommentHeaderAdapter.kt`、`CommentHeaderScrollPolicy.kt`（底层 `backdropContainer` 叠 `PmTopAmbientBackdropView` + `RecyclerView`，中层 `PmFeatheredGlassView`，顶层透明 `commentTopChrome` + 无底线 `stickySortBar`，4dp–20dp 跟手磨砂淡入、吸顶无缝融合并将边缘羽化延续至排序栏底缘，返回页面 `onResume` 即时热生效外观设置）。

## 范式二顶部羽化独立滚动容器（2026-12-04）

- `ui/widget/PmTopFadingRecyclerView.kt`：对齐 `UI_DESIGN_SPEC.md` §3.2 / §5.1 / §5.3 的范式二独立滚动 `RecyclerView`（适用于顶部含常驻 Tab / 筛选 / 音源 / 分类条且顶栏保持透明不磨砂的页面）。通过 `applyAppearanceFromPrefs()` 联动 `SettingsPrefs` 的「边缘羽化」开关与 `10–40dp`「羽化程度」（**不读取「磨砂玻璃」开关**）；列表位于顶端（`<= 4dp`）时零羽化、零分割线，滚离顶端后按 `SearchHeaderScrollPolicy.resolveParadigmTwoTopFeatherStrength` 在 `4dp–16dp` 平滑开启顶部羽化渐隐，底缘始终不淡出。页面须在 `onResume()` 调用 `applyAppearanceFromPrefs()` 热同步外观设置。
- `ui/widget/PmTopFadingNestedScrollView.kt`：同源的范式二独立滚动 `NestedScrollView`，行为与外观设置联动规则与 `PmTopFadingRecyclerView` 一致（顶栏透明不变色不磨砂、仅响应边缘羽化开关与羽化程度、`4dp–16dp` 顶部羽化、底缘不淡出），适合分组网格等非 `RecyclerView` 滚动页面；同样须在 `onResume()` 调用 `applyAppearanceFromPrefs()` 热刷新。
- 落地标杆：
  - 搜索结果态：`activity_search.xml`、`SearchActivity.kt`（发现/联想态走范式一 `PmFeatheredGlassView`，结果态单曲/歌单列表切为范式二 `PmTopFadingRecyclerView`）。
  - 所有分类页：`activity_home_playlist_explore.xml`、`HomePlaylistExploreActivity.kt`、`ui/home/PlaylistCategoryExplorePolicy.kt`（底层 `PmTopAmbientBackdropView` + 透明固定顶栏/动画下拉搜索/分组锚点条 + 下方 `PmTopFadingNestedScrollView` 独立滚动，五色 `999dp` 全圆角左右渐变胶囊）。

## 本地音乐列表与扫描（2026-12-05）

- `activity_local_music.xml`、`LocalMusicActivity.kt`、`item_local_music_group.xml`：使用范式二固定顶栏、左右渐变主操作、共享歌曲行、顶部羽化列表；同 Activity 双层 `mainLayer` + `detailLayer` 实现歌手/专辑/文件夹二级子页右推入/右滑出过渡（底部 `HomeMiniPlayerBinder` 全程固定不闪烁）；全页去系统水波纹并接入 `AnchoredPressHelper` 轻量弹簧按压反馈；歌曲行尾 `⋮` 调用 `SongMoreMenu.showAnchored` 弹出同款 `PmAnchoredMenu` 锚点卡片。
- 本地音频标签持久化与秒显：数据库升级至 SQLite V21，旧表 `local_music_audio_profiles` 数据迁移至 `local_songs.audio_grade` 并删除旧表；`local_songs` 持久化 `audio_grade` 与 `has_lyrics`（历史 `-1` 记录在后台一次性补算），日常进入零文件 I/O 首帧秒显；公共渲染器抽离为 `ui/widget/PmLocalBadgeBinder.kt`（供 `SongListItemBinder` 与 `PmBatchSongAdapter` 复用）。
- `activity_local_music_scan.xml`、`LocalMusicScanActivity.kt`、`LocalMusicRadarView`：对应扫描入口、可取消雷达进度与结果多选态；结果态复用 `PmBatchSongAdapter`（封面、`[L][音频等级][词]`、子目录/时长后缀、「已导入」置灰禁用态）、轻量状态条与统一 3 键底部栏（全选 / 反选 / 蓝色 `导入(N)`）。


## 固定多页 Tab 与搜索展开动效（2026-12-05）

- `ui/widget/PmRetainedViewPagerAdapter.kt`：用于页数较少且固定的 ViewPager2 页面，页面 View、独立 RecyclerView、Adapter 与 LayoutManager 在 Activity 存活期间保留；允许 ViewPager2 回收外层容器，不重新创建业务列表。
- `ui/widget/PmAnimatedTextTabs.kt`：每组 Tab 使用单一渐变指示条，依据 ViewPager2 的 `onPageScrolled(position, positionOffset)` 实时插值文字缩放、颜色和指示条位置；最大字号预留布局空间，一级无 Pager 的切换使用 260ms FastOutSlowIn 动画。
- `ui/widget/PmSearchExpandController.kt`：通过实际占位高度和透明度控制搜索栏展开（260ms）与收起（220ms），下方列表同步移动；连续点击从当前高度反向，尊重系统动画开关。
- 本地音乐：`LocalMusicActivity.kt`、`item_local_music_page.xml`；本地/云盘一级使用两个互相独立的 Pager 容器，避免同向嵌套手势冲突，二级 Tab 支持左右滑动，四个本地列表独立保留滚动位置；全部歌曲的搜索与排序沿用现有 ViewModel，分组详情走同 Activity 双层右推入子页。酷狗/网易云云盘沿用既有占位逻辑。
- 搜索结果：`SearchActivity.kt`、`SearchViewModel.kt`；单曲/歌单结果页通过固定双页 Pager 切换，复用独立分页 Adapter 和顶部羽化列表。歌单首次滑入时按当前关键词、音源加载，往返切换不重新请求；新搜索或音源变更仍通过原搜索代际失效逻辑清空旧数据。

## 统一多选复用组件与全量页面迁移（2026-12-05）

所有独立批量管理/导入多选页面统一收口至范式二多选组件体系（淡蓝白顶底 + 固定透明无底线顶栏/搜索区 + `PmTopFadingRecyclerView` + 统一等宽 3 键底栏），单行勾选均通过 `ListAdapter` + `DiffUtil` + `PAYLOAD_SELECTION` 局部刷新，不重刷封面。

| 组件 | 职责 | Kotlin 入口 | 布局 / 资源 | 槽位与使用约束 |
| --- | --- | --- | --- | --- |
| 统一多选页面骨架 | 顶栏、选数胶囊、搜索栏、可选槽位、羽化列表、空态与底部 3 键栏 | `ui/widget/batchselection/PmBatchSelectionController.kt`、`PmBatchSelectionModels.kt` | `layout_pm_batch_selection.xml`、`colors_batch_selection.xml`（含 night）、`bg_pm_batch_*.xml`、`ic_batch_operations_24.xml`、`ic_check_24.xml` | 4 个可选槽位：顶栏刷新钮（`showHeaderRefresh`）、音源筛选胶囊（`showSourceFilter`）、轻量状态条（`renderStatusStrip`）、底部第 3 键双形态（`OperationsMenu` 向上弹出 `PmAnchoredMenu(ABOVE)` 或 `DirectAction` 直出单动作）；`onResume()` 须调用 `batchController.onResume()` 热同步外观设置边缘羽化，销毁时调用 `dispose()`。 |
| 标准歌曲多选行 | 圆角复选框、46dp 封面、歌名、音源/音频等级/词标、歌手与可选行尾徽标 | `ui/widget/batchselection/PmBatchSongAdapter.kt`、`ui/widget/PmLocalBadgeBinder.kt` | `item_pm_batch_song.xml` | 支持远程封面与 `LocalCoverLoader` 本地封面异步加载；`PAYLOAD_SELECTION` 局部更新勾选与浅品牌底色；禁用/已导入态保持勾选视觉不闪烁。 |
| 标准歌单多选行 | 圆角复选框、48dp 封面、歌单名、音源标、曲数/简介与可选「已导入」标 | `ui/widget/batchselection/PmBatchPlaylistAdapter.kt` | `item_pm_batch_playlist.xml` | 支持内置模板图、本地文件封面与远程 URL 封面；`PAYLOAD_SELECTION` 局部刷新勾选态。 |

### 已完成迁移的 8 个多选 / 导入页面（清理旧 Adapter 与旧 XML 共 19 个）

| 类别 | 页面 Activity | 行模板 | 启用槽位 | 底部第 3 键形态 |
| --- | --- | --- | --- | --- |
| 本地音乐 | `LocalMusicEditActivity` | `PmBatchSongAdapter` | 基础 | `OperationsMenu`（向上弹出：加入歌单 / 删除，保留删除原始文件勾选与下载占用保护） |
| 本地音乐 | `LocalMusicScanActivity`（结果态） | `PmBatchSongAdapter` | 状态条 | `DirectAction`（蓝色 `导入(N)`，已导入项置灰禁用） |
| 歌单管理 | `LocalPlaylistManagementActivity` | `PmBatchPlaylistAdapter` | 基础 | `DirectAction`（红色 `删除(N)`） |
| 歌单管理 | `PlaylistManagementActivity` | `PmBatchPlaylistAdapter` | 音源筛选胶囊 | `DirectAction`（红色 `删除(N)`） |
| 歌单导入 | `ThirdPartyPlaylistImportActivity` | `PmBatchPlaylistAdapter` | 顶栏刷新 + 音源筛选 + 状态条 | `DirectAction`（蓝色 `导入(N)`，已导入项置灰禁用） |
| 歌曲管理 | `LovedSongsManagementActivity` | `PmBatchSongAdapter` | 基础 | `OperationsMenu`（向上弹出：下载 / 添加到 / 删除） |
| 歌曲管理 | `LocalPlaylistSongManagementActivity` | `PmBatchSongAdapter` | 基础 | `OperationsMenu`（向上弹出：下载 / 添加到 / 删除） |
| 歌曲管理 | `OnlinePlaylistBatchActivity` | `PmBatchSongAdapter` | 状态条（加载/完成/失败重试） | `OperationsMenu`（按 `MusicSourceRuntime` 动态构建：下载 / 收藏 / 添加到） |

## 焕新首页组件（2026-12-06）

- 焕新首页宿主：`fragment_home_refreshed.xml`、`HomeRefreshedFragment`、`HomeRefreshedTabHost`；复用 `PmTopAmbientBackdropView`、`PmFeatheredGlassView`、`PmAnimatedTextTabs`，按 Tab 自动切换范式一（推荐/云盘）与范式二（歌单 `PmTopFadingRecyclerView`）。歌单页顶部使用 `PmCapsuleStripView` 渲染可横滑的彩色点音源胶囊（右缘硬件羽化）+ 最右侧无框分类下拉选择器（`PmAnchoredSelect`）。
- 每日推荐 7 日联动 Lottie 卡片：`fragment_recommended_songs_refreshed.xml`、`RecommendedSongsRefreshedFragment`、`HomeDailyRecommendTheme`、`res/raw/pisa_daily_*.json`（含 `res/raw-night` 对应 7 套深色版）；日期方块复用 `PmFeatheredGlassView`（关闭羽化、无边框圆角实时模糊底层 Lottie），底部药丸播放按钮与副标题按星期一～星期日及日夜主题动态切换。
- 焕新入口卡片：`bg_home_card_violet.xml`、`bg_home_icon_violet.xml`、`bg_home_icon_sky_11.xml`、`bg_home_refreshed_play_all_pill.xml`、`ic_home_cloud_space_24.xml`、`ic_scan_radio_24.xml`。

## 搜索框双规范收口与我的音乐-云盘页固定化（2026-12-06）

- **全站搜索框收口为两套**（已清理 `bg_mine_refreshed_search_*`、`bg_playlist_cat_search_*`、`bg_search_field`、`bg_search_clear_btn`、`bg_search` 共 8 个旧 Drawable）：
  - **页内小框（`12dp` 圆角，`38dp` 高）**：公共背景 `bg_pm_search_inline.xml`（吸顶融合态 `bg_pm_search_inline_stuck.xml`），左侧必带 `16dp` `ic_search_24`（`@color/search_text_secondary`），输入框 `13.5sp`（`imeOptions="actionSearch"`，按软键盘搜索键收起键盘），右侧 `28dp` 无底透明波纹清除 `×`（`@color/search_text_secondary`）；可折叠场景统一内嵌 `12sp` bold `@color/search_brand`「收起」并由 `PmSearchExpandController` 驱动展开/收回动画（动画期高度下限 `coerceAtLeast(1)`，兼容 `ConstraintLayout` 与 `LinearLayout`）；歌词匹配 Sheet（`bottom_sheet_lyric_match.xml`）将内嵌文字设为「搜索」；常驻页内框（本地扫描、批量管理、云盘上传队列、经典我的歌单 Tab）隐藏内嵌文字动作。批量管理页右侧音源筛选胶囊（`sourceFilterPill` / `bg_pm_batch_source_pill_active.xml`）同步对齐 `12dp` 圆角与 `bg_pm_search_inline`。
  - **顶部大框（`999dp` 药丸，`40dp` 高）**：公共背景 `bg_search_pill.xml`（滚动融合态 `bg_search_pill_scrolled.xml`），左侧必带 `17dp` `ic_search_24`（`@color/search_text_secondary`），`14sp` 输入文本，右侧 `28dp` 无底透明波纹清除 `×`（`@color/search_text_secondary`），框外右侧放置「搜索」/「取消」；覆盖 `activity_search.xml`、`activity_favorite_playlists_search.xml`、`activity_loved_songs_search.xml`（含复用布局的云音乐搜索页）。
- **工具栏搜索图标高亮规则**：全站触发页内搜索的工具栏搜索按钮（我的焕新歌单栏、全部歌单分类、本地主列表/分组详情、云盘页、下载管理-已下载、歌单详情、播放队列弹窗）统一**不带圆形或胶囊背景底板**，仅通过图标着色切换高亮（`@color/search_text_secondary` → `@color/search_brand`，歌单详情页未展开时沿用顶栏动态图标色）。
- **我的音乐-云盘页固定状态头与去磨砂**：`item_local_cloud_page.xml`、`LocalCloudPageController.kt`、`LocalCloudSongAdapter.kt` 将已登录态改为垂直 `LinearLayout`，顶部固定 `cloudCapacityHeader`（`item_local_cloud_capacity_header.xml`）与 `cloudToolbarHost`（工具条 + 页内小框折叠搜索），下方 `cloudSwipeRefresh` 仅包裹 `cloudRecyclerView` 独立滚动与下拉刷新；移除 `cloudStickyGlass`、适配器 `CapacityHeader`/`ToolbarSpacer` 项及全部吸顶位移与磨砂驱动逻辑。

### 播放队列 V2
全屏与迷你播放器共用 ui/player/queue/QueuePanelController，队列/历史使用 ViewPager2 + PmRetainedViewPagerAdapter 与 PmSegmentedControl 双向联动，各页独立滚动；队列歌曲复用 ItemSongListBinding / SongListItemBinder，收藏同步 LoveManager，末尾操作替换为删除 X（排序模式为拖拽手柄）；QueueDragController 负责拖拽预览和版本校验，QueueHistoryAdapter（16dp 封面圆角）与 QueueHistoryDetailSheet 提供历史列表和分页详情。

- CredentialContributionLoginActivity / CredentialContributionViewModel：原生授权登录、PmLoadingAnimationView、PmMinimalDialog、MediaStore QR 保存；独立历史页复用本人投稿与撤回接口。

## 设置中心焕新布局（2026-12-07）

- activity_settings_refreshed.xml + item_settings_flat_row.xml：全宽平铺分组、真实账号信息行、复用从「我的歌单」提取的 include_pm_inline_search.xml（38dp 常驻搜索框，搜索图标、输入和清空共用），条目透明并使用与「我的资料」一致的页面画布，搜索空态用 PmStateMessageView。
- activity_sub_settings_refreshed.xml + SubSettingsAdapter：复用 Option / Navigation / Info / Switch / Stepper 原生绑定及回调，16dp 圆角分组，较长下载路径下置显示。SettingsSectionGrouping 不丢弃未知设置项。
- activity_cache_management_refreshed.xml + include_cache_category_flat.xml、activity_favorites_sync_settings_refreshed.xml、activity_data_management_refreshed.xml：通栏控件及灰底说明，复用原按钮、数据统计和确认弹窗。
- ui/settings/SettingsHeaderController.kt、SettingsBandController.kt、SettingsTargetPulse.kt：统一磨砂顶栏、通栏页面磨砂与搜索定位高亮。

- 手动检查更新统一使用 ManualUpdateChecker（设置、pm:// check_update），复用全屏 PmLoadingDialog、SplashActionBottomSheet.showUpdate 与 AppUpdateInstaller；进程内单飞、120s 冷却使用单调时钟，冷却期不请求直接 Message「已是最新版本」。删除独立检查更新 Activity 与 HTML，启动自动检查不受影响。

## 音效 V2 基础参数面板

- AudioEffectsFragment / DspAdvancedControls：复用既有音效卡片、歌词设置滑轨/滑块、PmSwitch、MaterialButton；高级参数按独立子页面展示，显示 DSP 运行状态及临时 A/B 原声，PEQ 支持频段、类型、频率、Q、增益、高低通和 A/B/C 槽位；环境混响支持六种房型和干湿比、预延迟、阻尼，预设栏增加四套 PM 自有调校。所有变更走 AudioEffectsManager，离页取消 A/B 并刷新持久化。此处为功能初版，视觉精调不在本次范围。


## PM 设置中心 V2（2026-12-08）

- 一级入口顺序：个人账号、播放设置、音效设置、状态栏歌词、下载设置、外观设置、播放器设置、数据管理、存储与缓存、日志与诊断、实验室（NFC 音乐贴纸）、问题反馈、公告、检查更新、分享应用、关于我们；开发者调试仅 Debug，设备 ID 固定底部。经典与焕新首页共同消费 SettingsRegistry，搜索由 SettingsSearchIndex 与 SettingsNavigator 负责，保留稳定 item ID 及 View ID。
- 个人资料与账号安全同页分组；播放失败处理保留原业务逻辑；主题归入外观设置，动态背景、封面联动及迷你播放器归入 PlayerSettingsFragment。非气泡水模式不展示色调和高级参数，不清空保存值。
- 音效首页保留总开关、预设、运行状态、A/B；基础调音和 PEQ、音色增强、空间音效、环境混响、输出与保护分别由 AudioEffectModuleFragment 展示，共享 AudioEffectsManager，不重建音频链。普通歌词设置仅保留播放器快捷 Sheet 与 LyricSettingsContentBinder。
- 数据管理保留收藏同步入口、备份与概览；CacheManagementFragment 提升一级；DiagnosticsSettingsFragment 独立承载日志中心、故障上报与诊断导出。关于我们不再重复提供检查更新。
- 原配置 Key、数据库、服务端协议不变。设置搜索支持模块导航、原生控件及背景/气泡水 Sheet 定位；设备及 DSP 播放连续性仍需真机验收。

## NFC 音乐贴纸
- NFC 中心：`nfc/ui/NfcCenterFragment.kt`，复用 `SubSettingsFragment` 的焕新布局和设置磨砂顶栏。搜索结果的更多菜单直接打开 `NfcWriteActivity`，读写页关闭后返回调用页。
- 单曲/歌单选择与读写：现有 SearchActivity、activity_nfc_write.xml、ic_nfc_24.xml；复用 PmLoadingDialog、PmMinimalDialog、PmMessage 及 SheetButton 样式。MVP 原生简易界面，后续可统一精调。

## 本地音乐批量词图

| 组件 | 文件 | 复用与交互 |
| --- | --- | --- |
| 批量词图配置/候选/历史 Sheet | `ui/localmedia/LocalMediaMatchOptionsSheet.kt`、`LocalMediaMatchConfirmSheet.kt`、`bottom_sheet_local_media_match_{options,confirm,history}.xml`、`include_pm_checkbox_row.xml` | 彻底移除 `LocalMediaSheet` 动态拼装壳、`layout_local_media_match_sheet.xml` 与裸 `MaterialCheckBox`/`MaterialRadioButton`；统一复用 `PmSheetLayout`、`bg_listen_together_create_card`、`OptionPickerRows`、`PmBatchSelectionController.bindCheckboxVisual`（`PmCheckboxRowState`）、页内 38dp 搜索框与 `ImagePreviewDialog`（移除嵌套封面预览子 Sheet）。 |
| 词图任务中心 | `activity/LocalMediaMatchActivity.kt`、`ui/localmedia/LocalMediaMatchTaskAdapter.kt`、`activity_local_media_match.xml`、`item_local_media_match_task.xml` | 顶部收紧为 52dp `CloudCapacityRingView` 环形进度 + 两行摘要 + 右侧 32dp 无涟漪操作胶囊；统计与筛选合行为横向无涟漪胶囊条；列表升级 `PmTopFadingRecyclerView`（`onResume` 热同步羽化）；全页去系统涟漪并统一接入 `AnchoredPressHelper` 轻量弹簧缩放反馈。 |
| 批量词图入口 | `LocalMusicActivity`、`LocalMusicEditActivity` | 复用 `PmAnchoredMenu` 及多选控制器；本地页/分组详情/已选歌曲可发起，搜索结果基于完整 DB 范围，云盘不显示。已有活动任务直接打开任务中心。 |

- 本地封面：`LocalMediaCoverRepository` 为统一只读入口，`LocalCoverLoader` 供本地列表/分组/批量页，`LocalCoverViewBinding` 供通用 `SongListItemBinder` 的 LOCAL 歌曲行，绑定以对应引用版本为准，复用取消与生命周期；默认图及现有尺寸规则保持，禁止使用远程图代替本地匹配结果。播放器沿既有 `SongCoverRequestBinder` / 背景控制器更新展示副本，同曲刷新不播切歌动画。

- 存储与缓存新增“本地词图”分类，经典布局复用 `include_cache_category_card`，新版复用 `include_cache_category_flat`，范围选择复用 `showSettingsOptionPicker`，二次确认使用 `PmMinimalDialog`，结果使用 `PmMessage`。独立显示自动/手动词图、孤儿文件与任务记录，任务按钮直达 `LocalMediaMatchActivity`。

### 播放器变速变调 Sheet
- `PlaybackTuningSheet` / `bottom_sheet_playback_tuning.xml`：复用 PmBottomSheet、通用手柄、PmSwitch；首行 `PmSpeedScaleView` 自绘 11 档刻度，支持触摸、键盘、无障碍；第二行原生 SeekBar 使用全宽主题色轨道及端点和圆形滑块。两行拖动仅预览、松手提交，正常档独立重置；一起听显示正常值并禁用，房间离开恢复原配置。页面生命周期释放 Sheet 和状态订阅。
- 全屏播放器播放键下方 `playbackTuningLabel` 使用 10sp 次要文字，按实际生效档位显示倍率/升降调，非默认双参数以 ` | ` 分隔；正常、关闭、房间旁路时隐藏，复用底部留白并适配导航栏 Insets。


## 设置中心二级页方案 A 复用组件（2026-12-08）

| 组件 | 职责 | Kotlin 入口 | 布局 / 资源 | 使用约束 |
| --- | --- | --- | --- | --- |
| 设置语义色枚举 | 统一五大秩序语义色的分组竖标、32dp 柔雾图标底块与前景色 | `ui/settings/SettingsTone.kt` | `colors_settings.xml`（含 night）、`bg_settings_icon_pill_{sky,rose,violet,emerald,amber,neutral}.xml`、复用 `bg_search_section_bar_*` / `bg_section_bar_emerald` / `bg_playlist_cat_bar_amber` | 经典模式不使用柔雾图标；焕新二级页直接复用本枚举，不散落硬编码色值。 |
| 方案 A 无框直铺二级页骨架 | 极净画布无外框直铺分组、可选顶部预览插槽（`ConcatAdapter`）、柔雾语义图标、缩进细分隔线、胶囊步进器、等宽路径徽标与色点预览 | `activity/SubSettingsFragment.kt`、`ui/settings/SubSettingsModels.kt`、`SubSettingsAdapter.kt`、`SettingsSectionGrouping.kt` | `activity_sub_settings_refreshed.xml`、`item_sub_settings_{section,option,switch,stepper}_refreshed.xml`、`bg_settings_stepper_*.xml`、`bg_settings_path_chip.xml`、`bg_settings_badge_pill.xml` | 经典布局（`refreshed = false`）与焕新布局（`refreshed = true`）严格隔离；子页通过 `createRefreshedHeaderView` / `bindRefreshedHeaderView` 挂载单层预览 Header，深链搜索自动计入 `headerOffset`。 |
| 常规二级页单层预览 Header | 外观视觉引擎实时状态卡、52dp 悬浮迷你播放器材质实时预览 | `AppearanceSettingsFragment`、`PlayerSettingsFragment`、`ui/settings/MiniPlayerSettingsPreviewController.kt` | `include_settings_appearance_preview_header.xml`、`include_settings_player_mini_preview_header.xml` | 严格单层无套娃；`MiniPlayerSettingsPreviewController` 复用 `home_mini_player.xml` 与 `MiniPlayerSparklingWaterView`，须在宿主 `onStart` / `onStop` / `onRefreshedHeaderDetached` 正确启停与释放。 |
| 状态栏歌词原生设置 | 开关、位置与宽度、五档字号、七款样式、参数、换行动画、独立帧率、默认双色、重置及权限提示 | StatusBarLyricSettingsFragment、ui/settings/StatusBarLyricControls.kt | activity_status_bar_lyric_settings.xml、activity_status_bar_lyric_settings_refreshed.xml、layout_status_bar_lyric_controls.xml | 复用 PmSwitch、歌词滑块样式、ColorPickerBottomSheet、CheckerboardDrawable 和 SettingsHeaderController；经典卡片与焕新无框布局共享业务；复用 LyricStyleParamsBottomSheet 状态栏模式与公共特效色板；StatusBarLyricPrefs 保留原配置，特效配置独立持久化，真实/样本悬浮预览随页面生命周期启停。 |
| 多色分段存储环形容量图 | 98dp 无框直铺多色圆帽分段环形图 + 中心总容量/手机占比 + 最小弧长归一化 | `ui/settings/StorageRingChartView.kt`、`ui/settings/StorageRingMath.kt` | `colors_settings.xml`（`settings_storage_*`）、`activity_cache_management_refreshed.xml`、`include_cache_category_flat.xml`、`bg_settings_pill_btn_*.xml` | 对齐 `CloudCapacityRingView` 动画与昼夜规范；支持 5 类存储占比（歌曲/下载/请求/歌词/本地词图），点击右侧图例复用 `SettingsBandController.locate()` 平滑定位并 1.6s 脉冲高亮。 |
| 数据 / 诊断 / 收藏同步焕新页 | 3 列/2×2 单层语义统计卡（无水印）、晴空蓝焦点操作卡与无框直铺行 | `DataManagementFragment`、`DiagnosticsSettingsFragment`、`FavoritesSyncSettingsFragment` | `activity_data_management_refreshed.xml`、`activity_diagnostics_settings_refreshed.xml`、`activity_favorites_sync_settings_refreshed.xml` | 彻底淘汰旧 0dp 白条带与诊断页复用数据管理布局 hack；保留全部搜索深链 View ID 与经典布局零回归。 |
| DSP V2 频响曲线与数学引擎 | 20Hz–20kHz 对数频响曲线渲染（紧凑预览 / 基础展示 / PEQ 10 节点拖拽）、选中频段紫虚线独立响应与峰值回报 | `ui/audioeffect/PeqCurveMath.kt`、`ui/audioeffect/PeqResponseCurveView.kt` | `colors_settings.xml`（`settings_dsp_*`，含 night） | 复用 `DspCoefficientFactory` 与 `FrequencyResponse` 保持听感同源；拖动节点自动调用 `requestDisallowInterceptTouchEvent(true)` 防滚动冲突，绘制零对象分配。 |
| 10 段垂直均衡器推子阵列 | 一屏 10 段垂直推子（31Hz–16kHz，±12dB，0.5dB 步进、0dB 参考线、双向渐变轨、双击归零） | `ui/audioeffect/TenBandVerticalEqView.kt` | `colors_settings.xml`（`settings_dsp_fader_*`，含 night） | 拖动期间向父滚动容器请求拦截触摸并通过 `onActiveBandChanged` 联动顶部 `PeqResponseCurveView` 高亮对应节点；松手触发 `onDragFinished` 供持久化刷盘。 |
| 空间声场拓扑舞台 | 134dp 声场舞台 Canvas（3 重景深虚弧、宽度+纵深扇形渐变、耳机交叉馈送弧、L/R 声源与中心人声锚点） | `ui/audioeffect/SpatialStageView.kt`（含纯数学对象 `SpatialStageMath`） | `colors_settings.xml`（`settings_dsp_spatial_*`，含 night） | 零空闲刷新，仅在 `SpatialConfig` 变化时重绘；浅/深双主题自适应。 |
| DSP 滑块参数行与格式化器 | 标题、副说明、右侧等宽品牌色读数 + 细滑轨复合 View；统一房型元数据、A/B 胶囊与滤波胶囊构造 | `ui/audioeffect/DspSliderRowView.kt`、`DspUiFormatters.kt` | `view_dsp_slider_row.xml`、`bg_dsp_chip_{active,inactive}.xml`、`bg_dsp_card_muted.xml`、`bg_dsp_headroom_fill.xml` | 复用 `bg_lyric_settings_seekbar_progress` / `thumb`；编程赋值不触发回调，松手触发 `onTrackingStopped` 刷盘。 |
| DSP V2 音效全家桶焕新页 | 音效首页（主开关+频响预览+预设条+6 模块直铺）、基础调音、PEQ 与范式二 4-Tab 高级调音宿主 | `AudioEffectsFragment`、`AudioEffectModuleFragment`、`AudioEffectAdvancedFragment`、`ui/audioeffect/DspBasicTuningBinder.kt`、`DspPeqTuningBinder.kt`、`DspAdvancedTabsHost.kt` | `activity_audio_effects_refreshed.xml`、`activity_audio_effect_module_refreshed.xml`、`layout_dsp_module_basic_refreshed.xml`、`layout_dsp_module_peq_refreshed.xml`、`activity_audio_effect_advanced_tabs_refreshed.xml` | 经典模式保留原 `activity_audio_effects.xml` 与 `DspAdvancedControls` 零回归；高级调音 4-Tab 走范式二（固定透明顶栏 + `PmTopFadingNestedScrollView`，`onResume` 同步外观羽化）；全链路共享 `AudioEffectsManager` 不重建音频链。 |
| 关于我们与公告（纯原生去 WebView） | 移除 `BaseSettingWebActivity` + `WebView` 链路，改为原生方案 A 无框直铺（关于品牌头+版本号复制+4 项官方协议；公告置顶焦点卡+直铺列表+原生 `AnnouncementDetailBottomSheet`+全部已读） | `activity/setting/SettingAboutFragment.kt`、`SettingAnnouncementsFragment.kt`、`ui/settings/AnnouncementsNativeAdapter.kt` | `activity_setting_about_native.xml`、`activity_setting_announcements_native.xml`、`item_announcement_{pinned,section_header,flat_row}.xml` | 统一走 `SettingsHeaderController`；公告等待态复用 `PmLoadingAnimationView`，空态/错误态复用 `PmStateMessageView` / `PmPageErrorView`；关于页离线保留本地版本与协议入口。 |
| 问题反馈页焕新 | 接入淡蓝白顶底、`SettingsHeaderController(protectIme = true)`、方案 A 语义分组与柔雾多行输入面 | `activity/FeedbackFragment.kt` | `activity_feedback_refreshed.xml` | 统一使用焕新布局；保留全部图片上传、脱敏日志附带与反馈历史逻辑。 |
| 关于我们 / 公告纯原生页（去 WebView） | 移除 `BaseSettingWebActivity` WebView 链路，秒开无白屏，全量对齐淡蓝白顶底与线性磨砂羽化顶栏 | `activity/setting/SettingAboutFragment.kt`、`SettingAnnouncementsFragment.kt`、`ui/settings/AnnouncementsNativeAdapter.kt` | `activity_setting_about_native.xml`、`activity_setting_announcements_native.xml`、`item_announcement_{pinned,section_header,flat_row}.xml` | 关于页先渲染本地图标与版本号再异步刷新 `ConfigManager.getAboutInfo()`；公告页顶部首条置顶焦点卡 + 其余直铺列表，点击复用原生 `AnnouncementDetailBottomSheet` 与 `PmLoadingAnimationView` / `PmStateMessageView` / `PmPageErrorView`。 |
| 问题反馈焕新页 | 接入淡蓝白顶底、线性磨砂羽化顶栏（`protectIme=true`）、语义图标行与单层柔雾多行输入面 | `activity/FeedbackFragment.kt` | `activity_feedback_refreshed.xml`（经典保留 `activity_feedback.xml`） | 双布局共用类型 BottomSheet、附件多图编辑与脱敏诊断日志；图片默认最多 3 张，以服务端配置为准。 |

| 实验室 NFC / 开发者调试焕新 | NFC 状态和操作复用方案 A 分组与语义图标；调试页复用 SettingsHeaderController 与原有输入、按钮 | `NfcCenterFragment`、`DevDebugFragment` | `activity_dev_debug_refreshed.xml` | 保留经典调试布局、所有调试动作和 Debug 专属入口；焕新支持键盘避让及布局热切换。 |

### 播放器皮肤快捷面板与缩略图

- PlayerThemeQuickSheet / sheet_player_theme_quick.xml：复用 PmBottomSheet、PmSheetLayout、通用拖手、日夜语义色和导航栏 Insets；横向 QuickThemeAdapter / item_player_theme_quick.xml，强调色选中描边，点击即保存，更多关闭后跳转，离开时清理订阅及列表。
- ThemeThumbnailResolver / ThemeThumbnailBinder：真实截图优先，缺失或失败回退 ThemePosterDrawable / ClassicThumbDrawable；保持图片比例、回收取消请求、不运行粒子动画。主题馆、经典、自定义、底部使用条、快捷面板共用。

### 播放器主题中心与工坊 V1.2

- ThemeCenterTabController：一级主题页保留 PmAnimatedTextTabs + ViewPager2。CustomThemeEditorView：V2 七个上图下字入口随实测可用宽高切换；紧凑窗口位于 9:16 预览两侧，宽高充足时预览顶对齐、同一批入口移至底部按 5+2 两行排列，底部固定 44dp 应用按钮。ThemeEditorOptionsSheet 复用 PmBottomSheet、PmSheetLayout、ColorPickerBottomSheet、PmSwitch、DspSliderRowView 和歌词设置分段选择组件，分类样式及参数实时更新草稿；关闭不应用。ThemePreviewButtonLayer 复用 ThemePlayerButton 及 PlayerButtonStylePolicy 绘制 13 个语义按钮。
- ThemePreviewSheet：焕新和自定义列表共用，复用 PmBottomSheet + PmSheetLayout、标准手柄、固定 44dp 主次按钮、日夜颜色、安全区；可滚动预览正文；下载/更新/应用状态保持原业务，关闭与后台停止模拟帧，销毁释放 Canvas。
- 黑胶封面盘心：VinylRecordStageView / VinylCenterHoleRenderer，共用 CompactDiscRenderer 的孔径与透明黑色内圈参数；ThemeLivePreviewCanvasView 和 ThemePosterDrawable 同步使用，不影响经典方封与迷你播放器。

### 萤火成长值复用组件

- ui/credentialcontribution/FireflyGrowthCard.kt：贡献榜顶部与经典/焕新收藏同步账号详情共用的成长值卡、等级徽标、满级及未激活状态；按 Server 返回等级与进度渲染，旧版缺字段时不伪造数据。
- FireflyCenterViewModel 与 MusicCredentialContributionRepository：真实排行榜、投稿摘要和按音源奖励分页；用账号代际及分页请求序号丢弃过期响应。

### 歌手主页、专辑详情与收藏歌手
- **歌手主页**：`ArtistProfileActivity`（`activity_artist_profile.xml`、`layout_artist_pager_page.xml`、`item_artist_songs_header.xml`），采用范式一清透磨砂吸顶融合（`PmTopAmbientBackdropView` + `CollapsingToolbarLayout` + 单一 `PmFeatheredGlassView` + 透明 `stickyTabsShell`），三栏（歌曲 / 专辑 / 百科）使用 `ViewPager2` + `PmRetainedViewPagerAdapter` + `PmAnimatedTextTabs` 跟手动画；顶栏极简音源切换胶囊复用 `SongSourceTagBinder` + `PmAnchoredSelect`（仅单字母 `K`/`Y`/`Q` 标签，无中文平台名）；歌曲页内提供播放全部、热门/最新双段切换与 QQ 创作角色条，批量管理复用全站多选骨架 `ArtistSongBatchActivity`（`layout_pm_batch_selection.xml` + `PmBatchSelectionController` + `PmBatchSongAdapter` + `PlaylistBatchActionCoordinator`）。
- **专辑详情 / 收藏歌手 / 弹窗**：`ArtistAlbumDetailActivity`（`activity_artist_album_detail.xml`，范式一独立布局）与 `FavoriteArtistsActivity`（`activity_favorite_artists.xml`，范式二 + `PmTopFadingRecyclerView`）；`ui/artist/ArtistAdapters.kt` 提供通用歌曲行封装 `ArtistSongAdapter`（复用 `SongListItemBinder`）、`ArtistSongsHeaderAdapter`、1:1 双列专辑卡 `ArtistAlbumAdapter`（`item_artist_album.xml`）、结构化百科 `ArtistBiographyAdapter` 与 `ArtistRowAdapter`（`item_search_artist.xml`）；`ArtistPickerBottomSheet` 复用 `PmBottomSheet` + `bg_bottom_sheet` + `item_artist_picker_row.xml`（支持多歌手选择与同名消歧统计/当前标记）。

## 原生签到记录与永久额外配额（2026-12-10）

- `CheckinHistorySheet` / `ExtraQuotaHistorySheet`：共享 `bottom_sheet_checkin_history.xml` 与 `item_checkin_history_row.xml`、日期徽章、品牌加载、分页及重试；签到记录不再筛选奖励类型，额外配额独立查询当前账号余额并用单列剩余次数汇总和带符号变动/余额胶囊，切换账号关闭并取消请求。`DiscoverCheckinSubFragment` 日历日期居中、奖励后跟小号绿色签到勾，七列等宽。

## 原生兑换码中心 V1（2026-12-10）

- `bottom_sheet_redemption_code.xml` / `RedemptionCodeBottomSheet`：复用 PmBottomSheet、PmSheetLayout、原生描边输入框、胶囊按钮和品牌加载动画；输入框内粘贴/清空图标；说明独立 `RedemptionRulesBottomSheet` 复用公告长文本布局，`RedemptionHistorySheet` / `bottom_sheet_redemption_history.xml` 使用同款容器、分页 RecyclerView 与加载状态，奖励与北京时间右对齐；不展示个人信息。
- `SongDownloadQuotaDialog` 增加兑换码入口，保留登录引导和关闭操作。

## 顶部通知卡片与权限中心（2026-12-10）
- Debug 包设置底部「开发者调试」使用 `include_dev_banner_preview.xml` + `ui/banner/BannerPreviewController.kt`，支持常驻、5 秒、模拟权限、队列、角标及关闭；事件独立展示，不申请权限或改变真实通知。
| 组件 | 主要文件 | 约定 |
| --- | --- | --- |
| App 内顶部通知卡片 | `ui/banner/PmNotificationBanner.kt`、`PmNotificationBannerHost.kt`、`PmNotificationBannerView.kt`、`view_pm_notification_banner.xml` | 16dp 圆角、无边框、9dp elevation 四周阴影，复用 PmFeatheredGlassView.NONE，独立于顶栏磨砂开关；状态栏安全区 + 8dp、左右 12dp；title/content/99+ 红点、常驻或定时、点击及上滑关闭、单卡队列/优先级/ID 去重；按 Activity 生命周期释放。 |
| 权限查看 | `activity/PermissionSettingsFragment.kt`、`permission/`、`SettingsRegistry.kt` | 支持与关于内入口及设置搜索，复用 SubSettingsFragment 经典/焕新；8 项权限与说明行补齐 `32dp` 柔雾语义图标，右侧状态按已授权翡翠绿、未授权/前往设置品牌蓝、部分授权琥珀橙、无需授权次要灰着色，点击申请返回刷新。 |

## 本批 UI 焕新与图标对齐（2026-12-10）

- **二级设置补图标与 `SubSettingsItem.Info` 语义着色**：`SubSettingsModels.kt` / `SubSettingsAdapter.kt` 为 `Info` 行扩展 `valueTextColorRes`；`LyricSettingsFragment` 拆分为「歌词样式与配色 / 外部歌词显示」两组并补齐 4 项图标、副标题、实时摘要与前 3 预设色点；`BluetoothLyricSettingsFragment` / `BluetoothLyricDevicesFragment` / `PermissionSettingsFragment` 全量补齐 `32dp` 柔雾语义图标（新增 `ic_bluetooth_24`、`ic_notifications_24`、`ic_car_24`、`ic_pip_overlay_24`、`ic_send_24`）。
- **反馈记录与详情重构**：`FeedbackHistoryFragment` 统一使用焕新版 `activity_feedback_history_refreshed.xml` + `item_feedback_history_refreshed.xml` 走范式二（淡蓝白顶底 + `PmSegmentedControl` 32dp 4 项状态筛选 + `PmTopFadingRecyclerView` + 42dp 柔雾语义图标/缩略图 + 未读红点 + 回复预览条）；`FeedbackDetailBottomSheet` / `bottom_sheet_feedback_detail.xml` 去重状态行并升级单层晴空蓝官方回复卡片。
- **歌单收藏重构**：`FavoritePlaylistsActivity` 统一使用焕新版 `activity_favorite_playlists_refreshed.xml` + `item_favorite_playlist_card_refreshed.xml` + `FavoritePlaylistGridAdapter` 对齐收藏歌手走范式二，接入动态音源 `PmSegmentedControl`（≤4 项等宽、>4 项 `PmHorizontalFadingScrollView` 自然宽可滚动）、`PmSearchExpandController` 页内 38dp 折叠搜索、`⋮` 锚点菜单（管理/导入）、3 列 14dp 圆角封面含右下角音源微标与底部悬浮 52dp MiniPlayer。
- **分享 App Sheet 重构**：`AppShareBottomSheet` / `bottom_sheet_app_share.xml` 升级为单层淡蓝白渐变邀请卡 + 固定纯白圆角二维码 + 四态（就绪/加载/离线缓存/失败重试）提示条 + 底部 `44dp` 双胶囊操作栏（`更多分享` + 渐变主按钮 `复制分享链接`），保留身份隔离与离线缓存策略。

- 播放缓存查询：`PlaybackCacheSongsFragment` / `activity_playback_cache_songs.xml` / `item_playback_cache_song.xml`，从存储与缓存进入，复用 PmSegmentedControl、SongSourceTagBinder、DownloadStatusTagBinder、PmLoadingAnimationView、PmMinimalDialog 及通用系统栏 Insets。经典/焕新共享列表业务，焕新启用通透渐变背景；不加载远端封面。
