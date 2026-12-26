# Pisa Music桌面端公共组件索引

新增设置页面优先查阅本索引、[主题规范](THEME.md)和现有组件。以桌面端交互为主，不直接复制 Android 页面样式。源码路径相对 `yixi/`。

| 类型 | 组件 | 使用约束 |
| --- | --- | --- |
| 分段选择 | src/components/common/AppSegmentedControl.vue | v-model + options，选项值唯一，键盘可达；禁止再为同类场景重复实现选中态。 |
| 设置分组 | src/components/setting/SettingSection.vue | 统一标题、说明、卡片容器，分类由设置注册表决定。 |
| 设置行 | src/components/setting/SettingRow.vue | title、description、wide、默认控制槽；LyricSettingRow 为兼容包装。 |
| 歌词配色 | src/components/setting/lyric/LyricColorPresetManager.vue | 主播放器/桌面歌词共享；只发送颜色 patch，持久化由专用 store 负责。 |
| 颜色选择 | src/components/common/AppColorPicker.vue、AppColorGroupModal.vue | 优先复用项目现有颜色交互与主题样式。 |
| 弹窗 | src/components/common/AppModal.vue、AppDialog.vue、AppConfirmDialog.vue | 通用弹窗和危险确认优先复用；危险确认统一使用 AppConfirmDialog，禁止使用 n-popconfirm 等页内浮层；主进程敏感操作仍需独立校验。 |
| 搜索 | src/components/common/ExpandableSearchInput.vue | 通用可展开搜索；设置中心固定搜索框保留持续检索状态。 |
| 歌曲排序 | src/components/list/LibrarySortMenu.vue、SongList.vue | 账户歌单、收藏歌曲、设备曲库通过 useLibrarySort 接入，普通及多选工具栏共用一个菜单。SongList 仅在多选且未过滤时启用拖动。AnimatedSortableList.vue 统一封装 150ms 虚拟拖拽动画，播放队列及插播列表通过工具栏「排序 / 完成」进入和退出。 |
| 列表状态 | src/components/common/ListEndState.vue | 列表末尾加载、无更多统一复用；不得将末尾状态当作请求失败。 |
| WebView 错误 | src/components/common/WebViewErrorOverlay.vue | 仅 WebView 错误覆盖层，普通页面不强行套用。 |
| 媒体操作 | src/components/common/MediaDetailDialog.vue、ContextMenu.vue、AppShareDialog.vue | 同类详情、菜单、分享优先复用。 |
| 横向图片画廊 | src/components/common/AppImageGalleryStrip.vue | 独立横向滚动图片画廊（支持滚轮横滑、悬浮左右翻页箭头与 Naive UI `n-image-group` 点击放大预览），空列表自动隐藏。 |
| 版本更新弹窗 | src/components/common/AppUpdateModal.vue、src/composables/useAppUpdateDialog.ts | 居中弹窗复用 `AppModal` 与 `AppImageGalleryStrip`，强制更新锁死跳过、遮罩与 ESC；启动自动检测与设置页手动检测统一复用。 |

## 设置中心接入规则

- 注册表：src/settings/registry.ts。新增可搜索设置项时填写唯一 id、group、title、keywords、anchor，以及需要的 scene/visible 条件。
- 真实目标节点增加 data-setting-id，值与 anchor 一致。禁止按标题文本查找 DOM。
- 通用行、分组、分段控件负责展示，不直接读写业务 store；业务组件承担状态与 IPC。
- 颜色优先使用 THEME.md 定义的语义变量；动态配色仅限用户实际选择的颜色。
- 空态/加载/失败应分别表达，失败提供重试入口。现有业务专属空态保留，避免跨领域组件滥用；后续新增通用空态前先检查上述覆盖范围。
- 本地存储清理不得绕开主进程的范围校验、下载保护与专用缓存清理接口。
