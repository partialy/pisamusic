# PM 通用分段器统一实施计划

基线：dev 8c4b7164；仅 Pisa Music手机端 原生 UI，不改变接口及页面级 Tab。

1. 公共组件：Compact 28dp、Standard 32dp、Large 44dp 等宽样式；完善动态标签更新与窄屏适配，稳定 ID、业务单向状态、禁用及日夜主题。
2. 播放器：歌词对齐、动态背景颜色、气泡水色调/帧率/波纹、Accompanist 对齐/位置、状态栏预设/自定义、主题工坊 choices 五处。
3. 登录与列表：KG/WY 手机号/扫码，评论推荐/热门/最新（仅 WY），扫描结果、播放队列/历史、本地词图任务筛选。
4. DSP：经典及焕新高级调音四段、低频保护/低音中心频率、A/B 原声/音效、PEQ 滤波器类型。
5. 保留所有业务状态、请求取消、刷新、持久化、禁用条件、设置搜索定位 ID、页面级 ViewPager2 Tab。宽内容允许横向滚动，禁止五段文字挤压；保留无障碍语义。
6. 更新 pm/components.md 和 pm/AGENTS.md；静态搜索旧控件、Gradle assembleDebug/testDebugUnitTest；记录不可验证事项。未经确认不合并主树。
## 文件级改造矩阵

| 范围 | 主入口 | 验证重点 |
| --- | --- | --- |
| 通用组件 | PmSegmentedControl.kt / bg_pm_segment_* | 稳定 ID、动态数量不重建、整体及单项禁用、滚动自然宽度 |
| 歌词及动态背景 | LyricSettingsContentBinder / DynamicBackgroundSettingsSheet | 草稿、保存、恢复默认、对齐状态 |
| 气泡水 | MiniPlayerWaterSettingsBottomSheet | 色调、FPS、波纹计时器、预览及设置定位 |
| 歌词特效及配色 | LyricStyleParamsBottomSheet / StatusBarLyricControls | Accompanist 两组参数、预设与自定义面板 |
| 主题工坊 | CustomThemeEditorView.choices | 5 个草稿选项与即时预览 |
| 登录 | PlaylistImportActivity / WyPlaylistLoginActivity | 共享登录布局、扫码轮询取消、二维码独立刷新 |
| 评论 | SongCommentsActivity | 仅网易显示；请求取消、语音停止、回复及列表重置 |
| 本地歌曲 | LocalMusicScanActivity / LocalMediaMatchActivity | 已选数量、导入中禁用、任务状态计数与分页 |
| 队列 | QueuePanelController | 数量、一起听、搜索/排序退出及历史加载 |
| DSP | DspAdvancedTabsHost / Binder / DspAdvancedControls / DspBasicTuningBinder / DspPeqTuningBinder / AudioEffectsActivity | 焕新四段、经典独立页保留，频率/滤波器/临时旁路保持业务配置 |

窄屏：固定表单采用 44dp 带 fillViewport 的横向容器；较多动态筛选和 DSP 频率沿用原横向滚动；状态由业务接受后回写，不由组件写持久化配置。页面级 Tab 不迁移，播放队列 Sheet 内的二段按本次明确范围迁移。

验证：新增 PmSegmentLayoutTest（标签/启用状态更新、顺序/ID、数量、标签样式），检查 git diff、资源绑定、编译与单元测试。真机视觉、无障碍、大字体与扫码/评论联调需单独执行。
