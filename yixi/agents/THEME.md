# Pisa Music桌面端主题架构规范 (THEME.md)

本文档规范 `yixi` 桌面端的主题体系、分类模型、语义化 Token 及运行时管线。源码路径相对 `yixi/`。

---

## 1. 主题分类模型

主题体系严格遵循 **三个大类（背景模式）** 与各自亮暗/通透子类的架构划分：

```
主题 (Theme)
 ├── 背景模式：颜色 (backgroundCategory: "color")
 │    ├── 浅色子类 (subClass: "color-light")
 │    └── 深色子类 (subClass: "color-dark")
 ├── 背景模式：图片 (backgroundCategory: "image")
 │    ├── 亮色图片子类 (subClass: "image-light")
 │    └── 暗色图片子类 (subClass: "image-dark")
 └── 背景模式：焕新 (backgroundCategory: "refreshed")
      └── 焕新通透暗色子类 (subClass: "refreshed-dark"，全窗动态氛围 + 玻璃窗迷你播放器物理特效)
```

### 1.1 纯色模式 (`data-bg-mode="color"`)
- **浅色子类 (`data-theme="light"` / `color-light`)**：纯净高明度背景、深灰高对比度排版文字、浅色边框与浅色控件交互。
- **深色子类 (`data-theme="dark"` / `color-dark`)**：沉浸低明度背景、高明度清晰排版文字、微透暗灰边框与深色卡片交互。

### 1.2 图片模式 (`data-bg-mode="image"`)
图片模式根据壁纸明暗度采样（`analyzeImageBrightness`）自动匹配亮暗两套通透中性毛玻璃配色规则（Neutral Translucent Frosted Glass）：
- **暗色图片子类 (`[data-bg-mode="image"][data-image-tone="dark"]` / `image-dark`)**：
  - 针对暗色、夜景、深色插画壁纸；
  - 采用通透深色中性毛玻璃表面（`rgba(18, 24, 38, ...)`）与软白高对比度文字（`rgba(255, 255, 255, 0.92)`）。
- **亮色图片子类 (`[data-bg-mode="image"][data-image-tone="light"]` / `image-light`)**：
  - 针对高明度、白天、浅白天青壁纸；
  - 采用通透浅白中性毛玻璃表面（`rgba(255, 255, 255, ...)`）与深灰高清晰文字（`#1e293b`）。
- **状态轴分离原则**：
  - `data-theme` 纯粹表示用户设定的亮暗偏好（`light` 或 `dark`）；
  - `data-image-tone` 表示图片壁纸分析后的亮暗分类（`light` 或 `dark`）；
  - 图片适配器样式（`theme.image.css`）仅由 `[data-image-tone]` 决定，不覆盖或耦合用户的 `data-theme` 偏好。
- **共用中性质感约束**：
  - **不脏染底色**：表面面板、卡片、列表行底色一律采用纯净中性半透明遮罩，**严禁使用壁纸提取的主色（accent）混洗（color-mix）面板底色**，保持高保真通透质感。
  - **主色仅作点睛**：壁纸分析提取的强调色（Accent Color）仅用于重要文字高亮（`--text-accent`）、选中指示条与当前播放动画等点睛交互。

### 1.3 焕新模式 (`data-bg-mode="refreshed"`)
焕新模式在底层挂载全窗动态氛围画布与业务区前景天气层，并将底部迷你播放器（`PlayerBar`）渲染为玻璃窗面板：
- 样式由 `src/styles/theme.refreshed.css` 集中供给全部 32 个语义 Token，采用纯净中性深色毛玻璃表面（同样禁止 `color-mix` 或主色脏染底色）。
- 根元素通过 `data-refreshed-surface`、`data-refreshed-btn-mat` 与 `--refreshed-tint` 驱动真磨砂、高透真液态玻璃（常态纯 GPU 原生高透 + 纯白对角双瓣亮线，仅主播放键与悬停启用 1-pass SDF 引力透镜折射）、冰冻结霜材质与点睛色，统一覆盖顶栏右上角按钮、已登录用户胶囊与底栏按钮；所有图标按钮统一正圆形（`border-radius: 50%`），文字/用户胶囊保持全圆弧胶囊（`border-radius: 999px`），业务组件保持零 `[data-bg-mode]` 分支。
- 内置 4 套套装（**冬日落雪**［默认］、听雨观窗、深海气泡、深空星轨）并支持 6 槽位自由混搭与个人自定义搭配；默认目标帧率 120 FPS（支持 120/90/60/30/20 五档），在低功耗、进入全屏主播放器或窗口不可见时自动停绘。
- 背景槽位支持切换为「图片背景（`image`）」，复用现有壁纸图片库、22 张预制壁纸与本地导入管线（`backgroundImage` / `backgroundBlur` / `backgroundBrightness`），并附带可调深色遮罩 `refreshed.imageMask`（0–80，默认 32）；仅替换底层背景并停绘背景 Canvas，完整保留落雪/落雨/气泡/星尘粒子、主题进度条、底栏玻璃窗与点睛色。
- **新版本一次性默认迁移策略**：`refreshedDefaultMigrationVersion < 1` 时（新装及老版本首次升级），一次性切入焕新模式（默认套装为「冬日落雪」）；迁移完成后，用户自行切换回颜色/图片或自定义套装将被永久保留，不再覆盖。

### 1.4 全屏主播放器独立焕新主题 (`MainPlayer`)
全屏主播放器拥有完全独立于业务界面的外观配置（持久化于 `app-theme.mainPlayerTheme`）：
- 支持 `classic`（复用现有封面流光/动态/图片背景）与 `refreshed`（默认「冬日落雪」）双模式独立切换；
- 独立提供 4 套内置套装、6 个混搭槽位（背景氛围、三层精细粒子、主题进度条含雨天浪花与 6 种星轨天体滑块、真磨砂/真液态/真冰冻按钮材质与点睛配色）、点击/拖曳波纹、鼠标风场与独立 120 FPS 调度器（`mainPlayerFrameScheduler`）；
- 光学玻璃按钮样式由 `src/styles/theme.main-player.css` 通过主播放器容器自身的 `[data-mp-btn-mat]` 驱动，不依赖且不侵入业务界面 `[data-bg-mode]` 语义 Token；液态玻璃态下全部图标按钮统一正圆形（`border-radius: 50%`），常态采用纯 GPU 原生高透底盘与纯白对角双瓣亮线，仅主播放键与悬停态启用 1-pass SDF 引力透镜折射并随鼠标更新单按钮光源角度，兼顾水晶质感与满帧性能。大封面相框独立提供 `coverFrameStyle`（「封面框样式」：`frosted` 默认磨砂 / `liquid` 纯 GPU 高透液态玻璃相框，零 SVG pass）。
- 主播放器主题外观配置统一收纳在设置中心「歌词与播放器设置 → 主播放器 → 主题外观」及播放页右侧「播放页设置」弹窗中，共享同一左右布局配置组件 `MainPlayerThemeSettingsPanel.vue`。
- 主播放器背景槽位支持切换为「图片背景（`image`）」，复用 `lyricStore.setting.background.image`（为空时回退展示外界面 `themeStore.backgroundImage`）并支持独立选用图片库/预制壁纸/本地图片与调节模糊、亮度、深色遮罩；仅替换底图并完整保留三层粒子、波纹、鼠标风场、主题进度条与光学玻璃按钮。**暗夜雨海（`rainy-sea`）保持独立，不支持换图。**

---

## 2. 语义化 Token 契约

组件绝对不允许硬编码颜色或通过选择器分支（如 `.is-image-mode` 或 `[data-bg-mode]`）处理样式，一律使用语义化 CSS 变量：

### 2.1 排版文字 Token
- `--text-primary`: 主要标题与正文文本
- `--text-secondary`: 副标题、歌手名、辅助提示文本
- `--text-tertiary`: 弱化标签、极淡提示
- `--text-muted`: 失效、占位提示文字
- `--text-accent`: 品牌/当前主题强调文字（在图片模式下由壁纸主色驱动）
- `--text-on-accent`: 位于强调色色块上的反白文字

### 2.2 表面与容器 Token
- `--surface-app`: 视口根容器表面（纯色模式为实色底色，图片模式为透明）
- `--surface-shell`: 导航栏等容器遮罩
- `--surface-panel`: 播放控制条、侧边栏等通栏面板底色
- `--surface-solid`: 不透明的历史卡片、播放队列侧栏底色，按亮暗主题适配，确保文字不受底层壁纸干扰
- `--surface-card`: 独立卡片、列表块等次级容器底色
- `--surface-card-hover`: 卡片悬浮底色
- `--surface-modal`: 弹窗、模态对话框底色
- `--surface-input`: 输入框、推子轨道槽底色
- `--surface-input-hover`: 输入框、次级控制悬浮底色
- `--surface-skeleton`: 骨架屏底色
- `--surface-hover`: 通用控件悬浮底色
- `--surface-control-hover`: 次级图标按钮悬浮底色
- `--surface-control-active`: 图标按钮激活底色

### 2.3 列表行与播放态 Token
- `--surface-row-hover`: 列表行鼠标悬浮底色
- `--surface-row-selected`: 列表行选中底色
- `--surface-row-playing`: 正在播放歌曲行底色
- `--border-row-selected`: 选中行边框色
- `--border-row-playing`: 正在播放行边框色

### 2.4 边框与阴影 Token
- `--border-subtle`: 细微描边分割线
- `--border-default`: 默认交互边框
- `--border-strong`: 强调边框
- `--border-modal`: 弹窗边框
- `--border-player`: 播放栏上边框
- `--shadow-card`: 卡片浮层阴影
- `--shadow-modal`: 弹窗模态阴影
- `--shadow-player`: 播放栏阴影

### 2.5 壁纸背景渲染 Token
- `--app-bg-image`: 背景图片 `url(...)`
- `--app-bg-blur-px`: 壁纸模糊度数值
- `--app-bg-brightness-factor`: 壁纸亮度缩放系数
- `--app-image-overlay`: 图片模式全局中性遮罩色（如 `rgba(0, 0, 0, 0.42)`）

---

## 3. 架构约束与守卫测试

1. **零分支原则**：
   - 业务组件（`src/components/*` 与 `src/views/*`）样式中**严禁包含 `.is-image-mode` 类名**。
   - 业务组件样式中**严禁出现 `[data-bg-mode` 属性选择器**。所有背景分类色值由 `src/styles/theme.color.css` 与 `src/styles/theme.image.css` 统一集中供给。
2. **架构守护测试**：
   - `src/theme/themeCssContract.test.ts` 会自动化静态扫描全部 Vue 组件与主题适配器样式，若有违规选择器或缺失 Token，测试将直接失败。
   - 运行测试命令：`pnpm --dir yixi test:theme`。

---

## 4. 运行时管线

```
ThemeStore (Pinia)
  │
  ├── 1. resolveThemeProfile(backgroundMode, themeMode, wall)
  │       └── 返回 ThemeProfile { backgroundCategory, subClass, contrastProfile, ... }
  │
  ├── 2. applyThemeRuntime(profile, state)
  │       ├── 根元素设置: [data-bg-mode="color|image"], [data-theme="light|dark"]
  │       └── 注入 CSS 变量: --app-bg-image, --app-bg-blur-px, --app-image-overlay 等
  │
  └── 3. naiveThemeAdapter(profile, accentColor)
          └── 计算 Naive UI GlobalTheme 及深浅色覆盖变量
```


## 5. 形态 Token 与弹窗

- `--radius-control: 12px`：普通卡片、容器、输入、菜单、列表行和普通歌曲封面。多段拼接封面可只保留外侧两个圆角；无背景的文本/结构节点无需人为加圆角。
- `--radius-pill: 999px`：文字操作按钮。以组件语义修改原生按钮与显式覆盖，不通过 `button` 通配选择器改变列表卡片、导航或图标按钮。
- 专用形态例外：圆形头像/图标按钮、唱片与唱片内层、开关/滑块/轨道、滚动条、波形/声谱与状态点、微型来源/VIP/格式/数量徽标、Tab/分段导航。例外不能扩大为一般封面、表单输入或弹窗外壳。
- Naive UI common 的普通圆角和 Menu 为 12px；Button tiny/small/medium/large 为药丸。普通 `n-input` 不传 `round`，保留 Avatar 的 `round` 与 Button 的 `circle`。
- 五种业务弹窗统一 `AppModal` 与 `appModalProps`/`renderModalTitle`，样式集中 `appModal.css`；动态登录保持 Naive 自有生命周期、焦点陷阱与离场回调。壳层只读语义颜色，不添加背景模式分支。关闭限制必须同时覆盖标题关闭、遮罩和 Esc。

- `createDiscreteApi` 创建独立注入树，必须接 `discreteThemeConfig`；App 的 `watchEffect` 同步当前 naiveTheme/overrides，保证已打开的登录、提示和确认随主题/主色更新。共享模块不引入 Store，避免模块加载阶段的 Pinia/循环依赖问题。
- Tabs 的 tab/close 圆角保留 3px，Checkbox 统一圆形（borderRadius 为 50%），自定义复选框同样使用圆形；组件私有分段样式保留专用导航形态，普通容器 common 12px 不得覆盖导航和复选框形态。
