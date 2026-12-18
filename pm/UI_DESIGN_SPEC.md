# PisaMusic (PM) 手机端 UI 设计规范与实现指南

> **文档定位**：本规范为 Pisa Music手机端（`pm/`）新页面设计的唯一视觉与交互基准，同时服务于 **HTML 交互原型开发** 与 **Android 原生（XML + Kotlin / ViewBinding）落地**。
> **Agent 使用方式**：新增或重构任何 PM 页面前，先完整通读本规范，再对照文末「标杆原型索引」与「开发自检清单」执行，无需重复向用户确认基础配色、圆角、吸顶磨砂与防嵌套规则。

---

## 一、核心设计理念（5 条铁律）

1. **60 / 25 / 15 秩序多彩法则**
   - **60% 极净中性画布**：浅色 `#FBFBFD` / 深色 `#111318`，确保高频浏览耐看不刺眼。
   - **25% 单层柔和语义渐变面**：功能入口与重点分区使用低饱和渐变色面（圆角 `16dp`），**每个色系绑定固定业务语义**，绝不随意混色。
   - **15% 高饱和图标与文字点缀**：用高饱和实色渐变小图标、数字角标、短下划线提亮视觉焦点。
2. **严禁多层卡片嵌套（Zero Nested Cards）**
   - 手机端彻底杜绝「大灰卡片里再套白卡片」或「列表外再包一层白底圆角框」的套娃结构。
   - 任何模块**至多存在 1 层着色面**；歌单、歌曲、评论、热搜、历史记录等列表均**无边框直接铺在画布上**，通过封面圆角、字重与留白区分层次。
3. **顶部淡蓝白通透氛围渐变**
   - 常规浅/深色页面的顶部不放生硬矩形头图或纯白块，而是铺设高度 `270–300dp` 的**淡蓝白弥散渐变**，平滑过渡并融进底层画布。
4. **双范式顶栏策略（按头部复杂度分流，全站无硬底边）**
   - **范式一 · 单行轻顶栏 / 中途吸顶页**（首页推荐与云盘、搜索发现与联想态、我的界面、设置主/常规二级页、评论区）：顶部静止透明；滚动超过 `4dp` 时触发与官网（`server/frontend-html/index.html`）同源的**清透磨砂 + 底部 `16dp` 羽化渐隐**（浅色 `rgba(255,255,255,0.75)` / 深色 `rgba(17,19,24,0.75)` + `blur(12px)`，磨砂层本身向下延伸 `16dp` 平滑羽化至透明，无硬底边），内容柔和渐隐并透色滚过玻璃背后。
   - **范式二 · 顶栏含常驻筛选 / 分类 / 锚点 / 预览条页**（搜索结果页、首页·歌单广场、首页「歌单」Tab、所有分类、状态栏歌词页）：顶栏与下方筛选/分类/预览区合为一个**固定不触发磨砂的顶部整体**，下方 List 作为**独立滚动区**直接在其下边缘裁切；列表滚离顶部（`> 4dp`）时**不加分割线**，仅在滚动区顶部开启 **`16dp` 羽化渐隐**。
5. **吸顶与分区零割裂**
   - 范式一中途吸顶融合时（如「我的」歌单栏、评论区排序栏），顶栏底缘自动收回为平整直角与下方吸顶块无缝拼合（**严禁中间出现分割线、缝隙或投影**），并由下方吸顶块承接最底缘的 **`16dp` 磨砂羽化渐隐**。
   - 范式二顶部分区本身保持透明融于淡蓝白氛围渐变，**严禁给顶部筛选区加纯白底块、底部分割线或厚重投影**，仅依靠下方列表滚动时的 **`16dp` 顶部羽化渐隐** 自然收口。

---

## 二、色彩与材质 Design Tokens（Light / Dark 双主题）

### 2.1 画布、文字与品牌交互色

| Token 名称 | 浅色模式（Light） | 深色模式（Dark） | 用途说明 |
| --- | --- | --- | --- |
| `--canvas-bg` | `#FBFBFD` | `#111318` | 页面根画布底色 |
| `--canvas-elevated` | `#FFFFFF` | `#1A1D24` | 浮层、未选中白色胶囊、弹窗底色 |
| `--surface-muted` | `#F2F4F8` | `#1E222B` | 搜索框、历史胶囊、行 Hover / 按压底 |
| `--surface-pressed` | `#E8ECF3` | `#262B36` | 按压反馈态 |
| `--hairline` | `rgba(15, 23, 42, 0.06)` | `rgba(255, 255, 255, 0.07)` | 极细描边与弱分隔线 |
| `--text-primary` | `#14171F` | `#F4F6FB` | 页面大标题、歌曲名、加粗主文案 |
| `--text-secondary` | `#646C7A` | `#9AA3B2` | 歌手、副标题、卡片次要计数、时间 |
| `--text-tertiary` | `#959DAA` | `#6A7282` | 占位符、未选 Tab、弱提示 |
| `--brand` | `#0077FF` | `#38BDF8` | 品牌主交互色、高亮关键词、提交按钮 |
| `--brand-soft` | `rgba(0, 119, 255, 0.10)` | `rgba(56, 189, 248, 0.16)` | 选中胶囊柔和底色 |

### 2.2 顶部淡蓝白氛围渐变（`ambient-layer`）

顶部绝对定位 `height: 270px ~ 300px; pointer-events: none; z-index: 0`：

- **浅色模式**：
  ```css
  background:
    radial-gradient(ellipse 86% 62% at 18% 0%, rgba(125, 200, 255, 0.30) 0%, transparent 72%),
    radial-gradient(ellipse 78% 58% at 86% 4%, rgba(165, 216, 255, 0.28) 0%, transparent 72%),
    linear-gradient(180deg, #E8F3FF 0%, #F3F8FF 46%, #FBFBFD 100%);
  ```
- **深色模式**：
  ```css
  background:
    radial-gradient(ellipse 84% 58% at 18% 0%, rgba(56, 189, 248, 0.22) 0%, transparent 72%),
    radial-gradient(ellipse 76% 54% at 86% 4%, rgba(96, 165, 250, 0.18) 0%, transparent 72%),
    linear-gradient(180deg, #162238 0%, #131926 44%, #111318 100%);
  ```

### 2.3 五大秩序语义色（固定业务绑定）

每个功能入口按语义择一使用，不混搭：

| 语义色系 | 固定业务绑定 | 浅色渐变底（`135deg`） | 深色渐变底（`135deg`） | 图标实色渐变 | 强调色 / 竖标 |
| --- | --- | --- | --- | --- | --- |
| **Rose 珊瑚红** | 我的收藏、今日推荐、热搜飙升、心情 | `#FFF5F7 → #FFE8EE → #FFDCE6` | `rgba(244,63,94,.22) → rgba(225,29,72,.10)` | `#FF6584 → #F43F5E` | `#E11D48` / `#FDA4AF` |
| **Sky 晴空蓝** | 我的音乐、音乐空间/云盘、听歌识曲、语种、最佳匹配 | `#F2F9FF → #E1F1FF → #CFE8FF` | `rgba(14,165,233,.22) → rgba(2,132,199,.08)` | `#38BDF8 → #0284C7` | `#0369A1` / `#BAE6FD` |
| **Violet 丁香紫** | 雷达歌单、分类歌单、风格、听歌等级、星球主题 | `#F7F4FF → #EDE6FF → #E2D8FF` | `rgba(139,92,246,.22) → rgba(109,40,217,.09)` | `#A78BFA → #7C3AED` | `#6D28D9` / `#DDD6FE` |
| **Emerald 翡翠绿** | 下载管理、我要投稿、离线/运动场景 | `#F0FDF7 → #DCFCE9 → #C7F6DC` | `rgba(16,185,129,.20) → rgba(5,150,105,.08)` | `#34D399 → #059669` | `#047857` / `#A7F3D0` |
| **Amber 琥珀橙** | 歌单收藏、投稿记录、VIP、主题 | `#FFFBF0 → #FFF2D6 → #FFE8BA` | `rgba(245,158,11,.20) → rgba(217,119,6,.08)` | `#FBBF24 → #F59E0B` | `#B45309` / `#FDE68A` |

> **描边规范**：浅色卡片边框为同色 `14%–16%` 透明度 `1px` 细边；深色卡片边框为同色亮阶 `22%–24%` 透明度 `1px` 细边。

### 2.4 多音源与音质标签色

| 标识 | 浅色底 / 字 / 描边 | 深色底 / 字 / 描边 |
| --- | --- | --- |
| **KG 酷狗** | `#EDF5FF` / `#1C7ED6` / `rgba(64,158,255,.30)` | `rgba(64,158,255,.18)` / `#85C5FF` / `rgba(121,187,255,.34)` |
| **WY 网易云** | `#FFF0F1` / `#E03131` / `rgba(245,108,108,.30)` | `rgba(245,108,108,.18)` / `#FFA6A6` / `rgba(250,182,182,.34)` |
| **QQ 音乐** | `#EBFAF1` / `#188C4B` / `rgba(34,197,94,.30)` | `rgba(34,197,94,.18)` / `#86EFAC` / `rgba(134,239,172,.32)` |
| **KW 酷我** | `#FEF6E8` / `#C27803` / `rgba(230,162,60,.30)` | `rgba(230,162,60,.18)` / `#FCD38A` / `rgba(240,199,138,.32)` |
| **SODA 汽水** | `#EBF9F5` / `#0F766E` / `rgba(20,184,166,.30)` | `rgba(20,184,166,.18)` / `#7EEAD8` / `rgba(94,234,212,.32)` |
| **MIGU 咪咕** | `#FDF0F4` / `#B83260` / `rgba(225,29,72,.26)` | `rgba(225,29,72,.18)` / `#FDA4AF` / `rgba(253,164,175,.30)` |
| **BILIBILI** | `#FDEEF6` / `#B83280` / `rgba(221,133,174,.30)` | `rgba(221,133,174,.18)` / `#FFBBD8` / `rgba(240,148,190,.32)` |
| **SQ / Hi-Res** | SQ `#EDF5FF/#0077FF` · HR `#FFF4E0/#C27803` | SQ `rgba(56,189,248,.18)/#7DD3FC` · HR `rgba(251,191,36,.18)/#FDE68A` |

---

## 三、顶栏双范式与清透羽化磨砂规范（核心技术机制）

### 3.1 官网同款清透磨砂 + `16dp` 羽化标准参数

范式一页面采用 PisaMusic 官网顶栏（`bg-white/75 backdrop-blur-md`）同源的**清透磨砂**参数，并在底部以 **`16dp` 羽化渐隐** 替代硬底边，取消重投影与颗粒噪点，使顶栏与下方滚动内容过渡如雾般自然：

| 档位 | 模糊半径 `blur` | 底色浓度 `alpha` | 透色饱和 `saturate` | 磨砂颗粒 `grain` | 底部收口 |
| --- | --- | --- | --- | --- | --- |
| **官网清透 + 羽化（默认）** | **`12px`** | **`75%`** | **`100%`** | **`0%`** | **底部向下延伸 `16px` 羽化至透明（无硬底边）** |
| 轻透柔雾（可选） | `16px` | `64%` | `125%` | `0%` | 偏彩图封面页按需微调 |
| 旧重磨砂（仅对比） | `32px` | `54%` | `210%` | `38%` | 仅保留在设计稿调参器中作历史对照 |

**范式一标准 CSS 定义（清透磨砂 + 底部 `16px` 羽化渐隐）**：

```css
/* 宿主容器不直接加硬底模糊，避免在底缘一刀切平；且不设 isolation: isolate 以保证 ::after 正常采样下层列表 */
.pm-glass-feathered-host {
  background: transparent !important;
  backdrop-filter: none !important;
  -webkit-backdrop-filter: none !important;
  box-shadow: none !important;
  border-bottom: none !important;
}

/* 磨砂玻璃层：向下多延伸 16px，并以 mask-image 将底部 16px 平滑羽化至透明 */
.pm-glass-feathered-host::after {
  content: "";
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  bottom: -16px;
  z-index: 0;
  pointer-events: none;
  opacity: 0;
  background: rgba(255, 255, 255, 0.75); /* 深色模式：rgba(17, 19, 24, 0.75) */
  backdrop-filter: blur(12px) saturate(100%);
  -webkit-backdrop-filter: blur(12px) saturate(100%);
  -webkit-mask-image: linear-gradient(to bottom, #000 0%, #000 calc(100% - 16px), transparent 100%);
  mask-image: linear-gradient(to bottom, #000 0%, #000 calc(100% - 16px), transparent 100%);
  transition: opacity 0.22s ease;
}
.pm-glass-feathered-host.pm-glass-feathered::after { opacity: 1; }
.pm-glass-feathered-host > * { position: relative; z-index: 1; }

/* 中途吸顶融合时：顶栏底缘收回为直角与下方吸顶块无缝衔接，底部 16px 羽化交给下方吸顶块 */
.pm-glass-feathered-host.pm-glass-merged-top::after {
  bottom: 0;
  -webkit-mask-image: none;
  mask-image: none;
}
```

> **内部控件跟随通透**：当顶栏进入 `.scrolled` 磨砂态时，顶栏内的输入框、未选中筛选胶囊同步改为半透明底（浅色 `rgba(255,255,255,0.72)` + `rgba(15,23,42,0.07)` 细边；深色 `rgba(255,255,255,0.09)` + `rgba(255,255,255,0.14)` 细边），与官网清透顶栏自然融合。

### 3.2 两种顶栏与滚动布局范式（按页面结构选型）

#### 范式一：单行轻顶栏 / 中途吸顶页（悬浮清透磨砂 + `16dp` 羽化渐隐）

适用于：**首页（推荐 / 云盘 Tab）、搜索一级界面（发现 & 联想态）、我的界面、评论区、设置首页与常规二级页**。

1. `.top-chrome` 设为 **悬浮覆盖定位**（Web：`position: absolute; top: 0; left: 0; right: 0; z-index: 20`；Android：与滚动列表同级叠放在 `ConstraintLayout` / `FrameLayout` 顶层），常挂 `.pm-glass-feathered-host`。
2. 滚动容器铺满整个视口高度（`top: 0` 起算），动态设置 `paddingTop = topChrome.offsetHeight`（Android 配合 `clipToPadding="false"`），并同步写入 CSS 变量 `--pm-chrome-h`。
3. 列表滚离顶部（`scrollTop > 4px`）时：
   - 顶栏开启 `.pm-glass-feathered`，磨砂层向下延伸 `16px` 平滑羽化至透明，无硬底边。
   - **纯单行顶栏页**（首页推荐/云盘、搜索一级、设置常规页）：滚动容器开启 `.pm-list-fade-under`，内容在 `--pm-chrome-h` 至 `--pm-chrome-h + 16px` 柔和过渡，进入顶栏背后保留 `58%–86%` 透色供磨砂玻璃真实模糊，到状态栏区域自然淡出。
   - **含中途 `sticky` 子栏页**（我的界面、评论区）：**严禁在含 `position: sticky` 子元素的滚动容器本体上设置 `mask-image`**（会触发 Chromium `sticky` 偏移错位 Bug），直接由顶栏及吸顶块自身的 `.pm-glass-feathered` 完成无硬边 `16dp` 羽化；当 `stickyBar.top <= topChrome.bottom + 2` 贴合时，顶栏加 `.pm-glass-merged-top` 收回直角底，吸顶块加 `.pm-glass-feathered-host` + `.pm-glass-feathered` 承接最底缘 `16dp` 羽化，实现中间零接缝、底缘柔羽化。

#### 范式二：顶栏下含常驻筛选 / 分类 / 锚点 / 预览条页（上固定不磨砂 + 下独立滚动）

适用于：**搜索结果页、首页·歌单广场、首页「歌单」Tab、所有分类、状态栏歌词页**。

- **为什么不磨砂**：此类页面顶部总高通常在 `140–185dp` 且布满彩色微点胶囊/Tab，彩色封面从大面积筛选控件背后穿过会干扰识别且增加原生模糊开销；改用上下独立分区更干净、流畅。
- **结构（强制）**：
  1. 底层 `.ambient-layer` 依然铺满页面顶部 `270–300dp`，保证淡蓝白通透氛围不中断。
  2. 顶部整块（顶栏 + Tab / 音源 / 分类 / 锚点 / 预览条）设为**普通文档流顶部固定容器**（Web：`.pm-chrome-fixed`，即 `position: relative; flex-shrink: 0; background: transparent;`；Android：`LinearLayout` / `ConstraintLayout` 垂直上下排布），**永不触发磨砂与模糊、不加底部分割线**。
  3. 下方 List 为**独立滚动区**（Web：`flex: 1; min-height: 0; overflow-y: auto; padding-top: 0~6px;`；Android：`RecyclerView` 约束在顶部容器下方 `topToBottom`），列表向上滚动至筛选区下缘直接裁切消失，不进入头部背后。
- **滚动边界质感（纯 `16dp` 顶部羽化，零分割线）**：
  - 列表位于顶部（`scrollTop <= 4`）时，顶部与列表之间**零边线、零羽化**，完全融进淡蓝白画布。
  - 列表向下滚动（`scrollTop > 4`）时，仅给滚动区追加 `.pm-list-fade-top`：顶部开启 **`16px` 羽化渐隐**（`mask-image: linear-gradient(to bottom, transparent 0px, #000 16px, #000 100%)`），让内容消失边缘柔和自然且不挑底色。

---

## 四、尺寸、字号与组件规范

### 4.1 间距与圆角阶梯

| 元素类型 | 规范数值 | 说明 |
| --- | --- | --- |
| 页面水平安全边距 | `16dp` | 顶栏大标题左侧 `18dp`，右侧图标区 `10dp` |
| 状态栏 + 导航栏基准高度 | `32dp + 48dp = 80dp` | 搜索页导航栏 `52dp`（总 `84dp`） |
| 16px 单层渐变功能卡 | 圆角 `16dp` | 卡片间距 `8–9dp`，严禁再套外框 |
| 分类标签胶囊 | 圆角 `16dp`，高 `44dp` | 3 列网格，间距 `9dp` |
| 歌单封面（方形网格 / 列表行） | 圆角 `14dp` | 列表行封面 `54dp`，网格 3 列 `aspect-ratio: 1/1` |
| 单曲封面 | 圆角 `11–12dp` | 常规列表 `46–48dp` |
| 功能卡内小图标底块 | 圆角 `9–11dp` | 3 列横排 `28–30dp`，2 列 `34dp`，Hero 卡 `44–46dp` |
| 筛选胶囊 / 顶部药丸搜索框 / MiniPlayer | 圆角 `999dp`（全圆角） | 顶部大搜索框高 `40dp`（`bg_search_pill`）；悬浮 MiniPlayer 高 `48dp`，左右边距 `16dp` |
| 页内小搜索框 / 批量页筛选胶囊 | 圆角 `12dp`，高 `38dp` | `1dp` 描边（`bg_pm_search_inline`，吸顶融合态 `bg_pm_search_inline_stuck`） |

### 4.2 排版字号层级

| 层级 | 字号 / 字重 | 颜色 Token | 场景 |
| --- | --- | --- | --- |
| 页面大标题 / 选中主 Tab | `20sp` · ExtraBold (`800`) | `--text-primary` | 首页 Tab、「我的」标题 |
| 二级页标题 | `17–18sp` · Bold/ExtraBold | `--text-primary` | 所有分类、查看评论、参数设置 |
| 区块标题 / 选中次级 Tab | `16–17sp` · ExtraBold (`800`) | `--text-primary` | 今日推荐歌单、本地歌单、单曲/歌单 |
| 宽幅 Hero 卡标题 | `16sp` · ExtraBold (`800`) | `--text-primary` | 我的收藏、今日推荐、共享音乐空间 |
| 列表主标题（歌名/歌单名） | `14.5–15sp` · SemiBold (`600`) | `--text-primary` | 歌曲行、歌单行 |
| 2 列卡片标题 | `13.5sp` · Bold (`700`) | `--text-primary` | 音乐空间、雷达歌单、精选热门 |
| 3 列横排卡片标题 | `12.5sp` · Bold (`700`) | `--text-primary` | 歌单收藏、我的音乐、下载管理 |
| 列表副标题 / 次要信息 | `11.5–12sp` · Regular/Medium | `--text-secondary` | 歌手、歌单简介、时间 |
| 3 列横排卡片次要计数 | `10.5sp` · Medium (`500`) | `--text-secondary` | `14 个`、`86 首`、`42 首` |
| 音源/音质/热门微标 | `9–10.5sp` · Bold/ExtraBold | 对应语义色 | `KG`、`SQ`、`Hi-Res`、`热`、`VIP` |

### 4.3 标配组件范式

1. **顶栏对称规则**
   - **一级主 Tab 页（首页 / 我的）**：左侧放页面标题或大号 Tab（选中态下方配 `20×3dp` `#38BDF8 → #0077FF` 渐变短条），右侧统一放置 `🔍 搜索` + `≡ 三条杠菜单（带未读红点）`。
   - **「我的」页滚动联动**：列表滚过名片区（`> 48dp`）时，左上角「我的」上移淡出，原地平滑浮出 `26dp 圆形头像 + 昵称`（点击可平滑回顶）。
   - **二级页**：左放返回箭头 + 标题，右放单个高频操作（如动画搜索钮或重置钮）。
2. **16px 单层多彩入口卡**
   - **宽幅 Hero 卡**（高 `88–92dp`）：左 `44–46dp` 渐变圆角图标 + 标题（带计数/日期胶囊）与副标题，右侧 `38dp` 同色渐变圆形一键播放按钮，右下角可保留极淡同色大水印（如「我的收藏」）。
   - **3 列 / 2 列横排卡**（高 `60–66dp`）：内部**必须为左右布局**——左 `28–34dp` 渐变图标，右侧**上下文字（上标题加粗主色，下计数/短描述为次要灰且小一号）**，单行省略不换行；**禁止放置右下角虚化水印图标**，保持紧凑卡面干净通透。
   - **排布优先级**：优先使用「1+3」或「1+2」焦点阵列突出最高频入口（我的收藏 / 今日推荐），其次使用 2×2 或 3 列均排。
3. **区块标题头**
   - 左侧 `3.5×14–15dp` 圆角语义色竖标 + `15–16.5sp` 加粗标题；右侧为极简文字+右箭头（「查看更多 ›」）或浅蓝胶囊按钮（「▶ 播放全部」）。
4. **搜索框双规范与动画下拉/收回搜索区**
   - 全站搜索输入框仅收口为两套，**均必带左侧放大镜图标**（`ic_search_24`，着色次要色 `@color/search_text_secondary`）与无底清除 `×`（`28dp` 无底波纹 + `@color/search_text_secondary`）：
     - **页内小框（`12dp` 圆角，`38dp` 高，`bg_pm_search_inline` / 吸顶融合态 `bg_pm_search_inline_stuck`）**：歌单栏、所有分类、本地/云盘、下载管理、歌单详情、播放队列、歌词匹配、本地扫描、批量管理、上传队列等页内检索统一使用；可折叠场景默认折叠，点击放大镜由 `PmSearchExpandController` 驱动平滑展开并聚焦（支持 `LinearLayout` 与 `ConstraintLayout`），框内右侧嵌 `12sp` bold `@color/search_brand`「收起」（歌词匹配内嵌「搜索」，常驻页内框隐藏右侧动作文字），点击放大镜或「收起」平滑收回并清空筛选。
     - **顶部大框（`999dp` 药丸，`40dp` 高，`bg_search_pill` / 滚动融合态 `bg_search_pill_scrolled`）**：仅用于独立搜索页顶栏（全局搜索、收藏歌单搜索、喜欢歌曲/云盘搜索），框外右侧放「搜索」或「取消」动作。
   - **工具栏搜索图标高亮规则**：所有点击展开页内搜索框的工具栏搜索按钮，高亮态**不加圆形或胶囊背景底板**，仅通过图标着色区分（常态 `@color/search_text_secondary` → 展开高亮 `@color/search_brand`），对齐「我的音乐 - 本地」。
5. **右侧揭露式侧拉栏动效**
   - 点击右上角 `≡` 或手势左滑时，主页面左移并等比缩小（`1.0 → 0.855`），始终保持 `20dp` 可见圆角，最终在左边露出 `42dp`。右侧栏以自身中心等比缩放（`0.84 → 1.0`），四边均匀外扩；自动开合约 `500ms`，使用前快后慢的贝塞尔曲线，系统状态栏保持固定。点击功能入口时直接切回收起状态，然后执行对应动作。
   - 侧栏使用浅色 `#F6F7FB` 和深色 `#212227`，头像区域固定，右侧提供扫一扫胶囊。动态宫格固定每行四列，圆形底色上居中显示图标，下方显示名称，宫格随列表滚动。
6. **底部框架**
   - **一级主页面**（首页 / 歌单 / 我的）：底部悬浮 `48dp` 全圆角 MiniPlayer（向下微压 `10dp` 与导航栏形成层叠呼吸感）+ 4 Tab 磨砂导航栏（`首页 / 搜索 / 发现 / 我的`）。
   - **二级浏览页**（搜索页等）：仅保留底部悬浮 MiniPlayer（距底安全区 `18dp`），不放 4 Tab 导航栏。

---

## 五、Android 原生（XML + Kotlin）落地映射指南

在 `pm/` 安卓项目中按本规范实现新页面时，遵循以下直接映射：

1. **双范式顶栏结构落地**：
   - **范式一（单行轻顶栏 / 中途吸顶页）**：根容器用 `ConstraintLayout` / `FrameLayout`，先放 `RecyclerView` / `NestedScrollView`（约束 `topToTop="parent"`，设置 `android:clipToPadding="false"`），再将 `topChrome` 叠在上方；用 `OnLayoutChangeListener` 动态同步 `paddingTop = topChrome.height`，滚动 `> 4dp` 开启清透羽化磨砂。
   - **范式二（含常驻筛选 / 分类 / 锚点 / 预览条页）**：底层铺淡蓝白渐变 `View`，上层采用标准上下分栏（顶部固定容器 `topToTop="parent"`，下方 `RecyclerView` 约束 `topToBottom="@id/topChrome"`），**顶部不挂载任何模糊组件、不加底部分割线**；给 `RecyclerView` 配置 `android:requiresFadingEdge="vertical"` + `android:fadingEdgeLength="16dp"`，顶部列表滚离顶端时自然呈现 `16dp` 羽化渐隐。
2. **范式一清透磨砂 + 底部羽化实现**：
   - **优先复用原生组件**：顶部淡蓝白氛围背景复用 `cn.partialy.pm.ui.widget.PmTopAmbientBackdropView`；范式一悬浮磨砂羽化层统一复用 `cn.partialy.pm.ui.widget.PmFeatheredGlassView`（绑定底层兄弟 Backdrop 容器，滚动期间仅更新 `glassProgress` 与 `activeSolidHeightPx`，零 `requestLayout` 且触摸透传）。
   - **API 31+（Android 12+）**：后向实时采样层（`RenderNode` + `RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)`，`blurRadius ≈ 12dp`）叠加中性 `75%` 半透明底色（浅色 `#BFFFFFFF` / 深色 `#BF111318`），**向下多延伸当前配置的羽化高度（默认 `16dp`，支持 `10–40dp`）并通过 `LinearGradient` Alpha 遮罩（`#FF → #00`）羽化收尾**，不画硬底边与颗粒噪点；中途吸顶融合时由顶栏与吸顶块共享同一模糊区域，羽化仅落在最底缘。
   - **API 26–30 降级**：使用垂直渐变遮罩（顶部 `90%` 画布同色 → 顶栏下缘 `86%` → 向下延伸羽化高度渐隐至 `0%`），同样实现无硬边柔和过渡。
   - **禁止使用 `elevation` 强生硬黑线**分隔顶栏与二级栏。
3. **外观设置四项强制联动（所有后续适配页面必接）**：
   - 后续按本规范新建或改造的所有 Android 原生页面，均**必须**响应「设置 → 外观设置」（`AppearanceSettingsActivity` / `SettingsPrefs`）中的以下 4 个配置项，并在页面 `onResume()` 时热同步刷新（返回页面即时生效，无需重启 App）：
     1. **布局模式**（`SettingsPrefs.getLayoutMode` / `SettingsPrefs.LayoutMode`，枚举：`Classic` 经典、`Refreshed` 焕新，默认 `Refreshed` 焕新）：所有既有页面的焕新改造均**必须保留原经典实现**、**新建独立焕新实现**（禁止在单一布局或类内用大量条件分支混写两套 UI），由宿主入口按当前 `LayoutMode` 动态路由并在 `onResume()` 检测变更后即时热切换（免重启）。经典版保持原有视觉与交互零回归，焕新版严格按本规范落地。
     2. **顶栏磨砂**（`SettingsPrefs.isHeaderFrostedGlassEnabled`，默认开启）：仅作用于范式一顶栏；开启时呈现清透实时磨砂玻璃，**关闭时自动释放模糊资源并改为 `100%` 纯色画布底**（浅色 `#FBFBFD` / 深色 `#111318`）。
     3. **底栏磨砂**（`SettingsPrefs.isBottomNavFrostedGlassEnabled`，默认开启）：仅作用于焕新布局模式下的主界面原生页面（首页 / 我的）底部 4-Tab 导航栏（`PmFeatheredGlassView(FeatherEdge.TOP)`）；开启时呈现官网同款清透实时磨砂玻璃，关闭时释放模糊资源并回退纯色画布底（仍响应「边缘羽化」向上渐隐）；「发现」WebView 与经典模式保留底栏纯色不穿透。
     4. **悬浮播放器磨砂**（`SettingsPrefs.isMiniPlayerFrostedGlassEnabled`，默认开启）：作用于全站底部悬浮迷你播放器（`PmFeatheredGlassView(FeatherEdge.NONE)`）；开启时呈现无羽化实时清透磨砂胶囊（`1dp` 玻璃细描边、去底影），关闭时恢复原实底卡片与阴影。
     5. **边缘羽化**（`SettingsPrefs.isHeaderEdgeFeatherEnabled`，默认开启）：同时作用于范式一顶栏下缘、范式二滚动列表顶部衔接处以及焕新底栏上缘；开启时呈现平滑羽化渐隐，**关闭时取消羽化延展、边缘平整收口**（磨砂关闭 + 羽化开启时仍保留纯色到透明的边缘羽化）。
     6. **羽化程度**（`SettingsPrefs.getHeaderFeatherHeightDp`，范围 `10–40dp`，默认 `16dp`）：控制范式一顶栏底部与焕新底栏顶部羽化延展高度（`PmFeatheredGlassView.applyAppearanceFromPrefs()` / `applyBottomNavAppearanceFromPrefs()` 自动同步并据此重算高度）以及范式二列表顶部 `fadingEdgeLength`（`isHeaderEdgeFeatherEnabled` 为 `false` 时关闭 `verticalFadingEdge`）。
4. **单层 16dp 渐变入口**：
   - 直接使用 `LinearLayout` / `ConstraintLayout` + XML `<shape>`（`gradient angle="315"` + `corners radius="16dp"` + `stroke width="1dp"`），**禁止外包 `CardView` 叠白底**，减少 GPU Overdraw。
5. **高刷 Canvas 动画限帧**（播放页星球进度条、歌词动效等）：
   - 必须使用**相位累加器**（`budgetMs += frameDt; if (budgetMs >= interval) { budgetMs -= interval; draw(); }`），禁止简单用 `now - lastDraw < interval` 丢弃余量，否则 90Hz/144Hz 屏幕会被分频锁死在 48/72 FPS。

---

## 六、HTML 原型开发接入规范与标杆索引

### 6.1 新建 HTML 设计稿必接项

1. 文件统一放在 `pm/design-html/<模块名>/<page-name>.html`，手机画布固定 `393×844px`，支持 `html[data-theme="light"|"dark"]`。
2. 在 `</body>` 前引入共享套件：
   ```html
   <script src="../_shared/pm-design-kit.js"></script>
   ```
   引入后自动获得：**官网同款清透磨砂调参面板**（全稿统一同步）、**底部全局设计稿快跳条**、`data-nav="<pageId>"` 点击跨稿跳转能力。
3. **滚动范式接入**：
   - **范式一（清透磨砂 + `16dp` 羽化页）**：
     - 顶栏常挂 `.pm-glass-feathered-host`，滚动容器写入 `--pm-chrome-h`；滚动 `> 4px` 时给顶栏切换 `.pm-glass-feathered`。
     - 纯单行顶栏页给滚动容器切换 `.pm-list-fade-under`；含中途 `sticky` 子栏页**禁止给滚动容器加 `mask-image`**，仅在贴合时给顶栏加 `.pm-glass-merged-top`、给吸顶块加 `.pm-glass-feathered-host` + `.pm-glass-feathered`。
   - **范式二（筛选 / 分类 / 锚点 / 预览条页）**：给顶部固定整体加 `.pm-chrome-fixed`（不触发磨砂、无底线），下方独立列表滚动 `> 4px` 时仅给滚动区加 `.pm-list-fade-top`（`16px` 羽化渐隐）。

### 6.2 现有标杆参考设计稿索引

Agent 开发同类型页面时，可直接打开对应原型对照代码细节：

| 页面类型 | 标杆设计稿路径（位于 `pm/design-html/` 下） | 重点参考机制 |
| --- | --- | --- |
| 共享磨砂与双范式引擎 | `_shared/pm-design-kit.js` | 官网款磨砂变量、`.pm-glass-feathered(16px)`、`.pm-chrome-fixed`、`.pm-list-fade-top/under`、跨页同步 |
| 首页（推荐/云盘/歌单） | `首页/home-redesign.html` | 淡蓝白顶底、1+2 焦点渐变卡；推荐/云盘走范式一（磨砂+`16dp`羽化），歌单 Tab 走范式二独立滚动 |
| 首页 · 歌单广场 | `首页/home-playlist-square.html` | 范式二标杆：顶栏+多音源+分类整体固定不磨砂，下方歌单独立滚动 + `16dp` 羽化 |
| 所有分类 | `首页/playlist-all-categories.html` | 范式二标杆：动画下拉搜索+分组锚点固定不磨砂，下方分类独立滚动 + `16dp` 羽化 |
| 我的界面 | `我的界面/mine-redesign.html` | 范式一中途吸顶标杆：磨砂+`16dp`羽化、滚动左上角头像浮出、歌单栏贴合无缝融合并延续羽化 |
| 搜索 & 搜索结果 | `搜索页面/search-redesign.html` | 一级发现/联想态走范式一（磨砂+`16dp`羽化）；结果态走范式二（固定不磨砂 + `16dp`羽化） |
| 侧拉栏交互 | `侧拉栏/drawer-scale-reveal.html` | 原型用于参考主页面左滑缩放与双向跟手手势，原生参数以本规范为准 |
| 设置中心（全套一/二/三级页） | `设置页面/settings-redesign.html` | 2×2 语义入口卡、无框直铺清单、常规页范式一（磨砂+`16dp`羽化）、状态栏歌词范式二、公告/更新/关于统一 |
| 评论区 | `评论区/comment-refactor.html` | 范式一中途吸顶标杆：磨砂+`16dp`羽化、滚动迷你歌曲栏、排序栏无缝融合并延续羽化、`//@` 过滤 |
| 播放页 & 调参页 | `播放页/planet-progress-canvas.html`、`planet-progress-settings.html` | Canvas 星球粒子进度条、向右淡 U 型冲击波、相位累加器帧率控制 |
| 定时关闭 BottomSheet | `播放页/sleep-timer-sheet.html` | 4 档触感胶囊 + 原位切换 4 档快捷配置、双步进器、三态实时倒计时卡 |
| 我的资料 & 三列日期滚轮 Sheet | `我的资料/account-profile-redesign.html` | 3 列 64dp 语义渐变统计卡（无水印）、`3.5×14dp` 多彩分组竖线、以及复用 `PmBottomSheet` 24dp 顶圆角容器的 `PmDatePickerBottomSheet`（年/月/日三列 `NumberPicker` 联动，默认定位 `2000-01-01`，越界平滑夹紧、支持清除） |
| 歌手主页 & App 配套入口 | `歌手主页/artist-profile-redesign.html` | 范式一中途吸顶标杆：仅限 KG / WY / QQ 三大平台、极简去噪、3 栏 `歌曲 / 专辑 / 百科` 按真实能力显隐、顶栏 `PmAnchoredSelect` 切源、本地收藏歌手、多歌手与同名消歧 `PmBottomSheet` 及 `SongMoreMenu` 配套串联 |
| 萤火计划（领奖台与弹出认证） | `萤火计划/firefly-plan-redesign.html` | 范式二标杆：淡蓝白基调配 Amber 暖金萤火微光、3 栏 `贡献榜 / 我的投稿 / 奖励明细`、单层成长值进度卡 + TOP3 领奖台 + 4–10 脱敏名单（`isSelf` 金色「我」标签）、底部常驻暖金 CTA 弹出 `PmBottomSheet` 扫码/短信认证 |
| 联系作者 · 通用 IM V1 | `联系作者/contact-author-im.html` | 范式一标杆：淡蓝白顶底 + 16dp 磨砂羽化、侧栏左下尖角红色带尾气泡、柔蓝浅底官方置顶、无底部 MiniPlayer、Telegram 风格单/双勾与红叉失败左侧重发图标、无语音键输入栏平滑挤压过渡、加号旋 45° 等高功能/表情占位面板、5.5 行封顶 + `PmBottomSheet` 长文编辑及 `PmIme` 键盘无缝覆盖 |

---

## 七、Agent 新页面开发自检清单（Checklist）

生成任何新页面（HTML 原型或 Android 页面）前，逐条核对以下 10 项：

- [ ] **双主题完整**：同时定义并检查 Light 与 Dark 两套色值，夜间无亮白刺眼底块。
- [ ] **零多层嵌套**：页面中不存在「大卡片里套小卡片」或列表外包白底框的情况。
- [ ] **淡蓝白顶底**：顶部铺设通透淡蓝白氛围渐变，与画布自然融合无硬边。
- [ ] **顶栏范式选型正确**：纯单行顶栏/中途吸顶页走范式一（悬浮清透磨砂 + 底部羽化渐隐）；含常驻筛选/分类/锚点/预览条页走范式二（顶部整体固定不磨砂 + 下方列表独立滚动）。
- [ ] **滚动边界无硬线**：范式一顶部磨砂向下延伸羽化（默认 `16dp`，中途吸顶融合时中间零缝隙，羽化延续至最底缘）；范式二顶部不加底部分割线，列表滚离顶部（`> 4dp`）仅呈现顶部羽化渐隐。
- [ ] **外观设置四项联动（Android 原生必接）**：既有页面改造已保留经典版并独立新建焕新版、按 `SettingsPrefs.getLayoutMode` 路由支持热切换；且已通过 `SettingsPrefs` / `PmFeatheredGlassView.applyAppearanceFromPrefs()` 完整支持「磨砂玻璃」开关、「边缘羽化」开关与 `10–40dp`「羽化程度」设置，并在 `onResume()` 热刷新生效。
- [ ] **16px 单层入口**：功能入口统一 `16dp` 圆角与对应语义渐变，2/3 列横排卡内部采用「左图标 + 右上下文字（上粗下细次要色）」且**不加右下角虚化水印图标**（仅宽幅 Hero 卡按需保留）。
- [ ] **顶栏布局对称**：主 Tab 页左标题/Tab + 右搜索与三条杠；二级页左返回与标题 + 右单操作。
- [ ] **搜索双规范与图标高亮**：搜索框仅使用页内小框（`12dp` 圆角 `bg_pm_search_inline`）或顶部大框（`999dp` 药丸 `bg_search_pill`），必带左侧次要色图标与无底 `×`；页内可折叠搜索由 `PmSearchExpandController` 动画展开/收回，工具栏搜索图标仅高亮着色、不带背景底板。
- [ ] **通用歌曲行去外部下载**：所有常规歌曲列表统一复用 `item_song_list.xml` + `SongListItemBinder`，行尾**不放置外部下载按钮**，下载动作统一收口至 `SongMoreMenu`「更多」菜单；红心收藏按各页既有策略保留。
- [ ] **HTML 原型接入**：已引入 `../_shared/pm-design-kit.js` 并为返回、搜索、菜单、MiniPlayer 与底部导航配置 `data-nav` 跨页跳转。

## 八、设置中心双范式（2026-12-07）

参考 design-html/设置页面/settings-redesign.html 的布局，不照搬模拟设置项目。焕新 L1 使用透明全宽平铺列表、8dp 分组间距、48dp 用户头像、共享 38dp 页内搜索框，画布与「我的资料」一致；顶栏复用「我的」4–38dp 滚动磨砂策略；普通 L2 使用 12dp 页面横边距、16dp 分组圆角、15sp 主标题、12sp 次要说明。复杂数据管理页采用通栏控件与灰底说明交替；所有焕新二级和深层设置页统一复用首页固定磨砂顶栏及「我的」滚动策略。经典布局不变，业务与配置共用；搜索跳转以稳定设置 ID 定位并用 1.6s 淡色高亮提示，不执行实际设置操作。

焕新 L1 的 14 个常规功能入口保留 22dp 原图标，不增加底板；按功能分别着色，浅深主题使用同名 colors_settings.xml 资源自动切换。仅首页 bindRefreshed() 施加着色，经典布局、二级页、搜索结果和箭头保持原样。


## PM 设置中心 V2（2026-12-08）

- 一级入口顺序：个人账号、播放设置、音效设置、状态栏歌词、下载设置、外观设置、播放器设置、数据管理、存储与缓存、日志与诊断、问题反馈、公告、检查更新、分享应用、关于我们；开发者调试仅 Debug，设备 ID 固定底部。经典与焕新首页共同消费 SettingsRegistry，搜索由 SettingsSearchIndex 与 SettingsNavigator 负责，保留稳定 item ID 及 View ID。
- 个人资料与账号安全同页分组；播放失败处理保留原业务逻辑；主题归入外观设置，动态背景、封面联动及迷你播放器归入 PlayerSettingsActivity。非气泡水模式不展示色调和高级参数，不清空保存值。
- 音效首页保留总开关、预设、运行状态、A/B；基础调音和 PEQ、音色增强、空间音效、环境混响、输出与保护分别由 AudioEffectModuleActivity 展示，共享 AudioEffectsManager，不重建音频链。普通歌词设置仅保留播放器快捷 Sheet 与 LyricSettingsContentBinder。状态栏歌词原生设置保留总开关、三条滑块、五档字号、重置和使用提示，增加样式、样式参数、换行动画与渲染帧率；默认样式显示原预设/自调双色区，其余样式隐藏双色区并使用共享参数 Sheet；焕新复用无框分组与三层磨砂顶栏，经典保留卡片。
- 数据管理保留收藏同步入口、备份与概览；CacheManagementActivity 提升一级；DiagnosticsSettingsActivity 独立承载日志中心、故障上报与诊断导出。关于我们不再重复提供检查更新。
- 原配置 Key、数据库、服务端协议不变。设置搜索支持模块导航、原生控件及背景/气泡水 Sheet 定位；设备及 DSP 播放连续性仍需真机验收。


## 播放器皮肤快捷面板 V1.1（2026-12-08）

封面舞台单击弹出统一 24dp 圆角 BottomSheet，标题“播放器样式”18sp 加粗，右侧“更多 ›”14sp、最小触控高度 44dp，左右 16dp 留白。横向卡片预览约 96×192dp（实机截图 1:2），圆角 8dp，选中 2dp 品牌描边与同色名称。矮屏缩小整张预览以保留名称和入口。点击实时生效且不关闭，不设置确认/取消。实机图不拉伸；缺图使用静态 Canvas。

## 通用歌曲行操作收口规范（2026-12-09）

全站常规歌曲列表（搜索结果、各类歌单详情、收藏歌曲、首页每日推荐、发现页新歌、云盘歌曲、歌手主页、专辑详情、本地/个人云盘）统一复用 `item_song_list.xml` 与 `SongListItemBinder`，**行尾不再外露独立下载按钮**，单曲下载操作统一收口至 `SongMoreMenu`（「更多」菜单）内；行尾红心按钮（`showLove`）保持各页面既有展示策略。批量下载入口保持由各页多选模式承担。

## 联系作者 / 通用 IM 交互与输入栏规范（2026-12-16）

标杆原型见 `pm/design-html/联系作者/contact-author-im.html`；消息列表、聊天详情与历史归档页均采用**范式一**（顶部淡蓝白氛围渐变 + 滚动清透磨砂与底部 `16dp` 羽化、零多层卡片嵌套），且**不展示底部悬浮 MiniPlayer**。

- **侧栏入口与气泡**：侧栏内置项「联系作者」未读数采用左下角带小尖角的红色带尾数字气泡（`bg_im_unread_bubble.xml`，上限 `99+`）；右上角 `≡` 红点合并动态菜单与 IM 未读状态，不覆盖「意见反馈」独立红点。展开侧栏不消气泡，成功打开消息列表消除本次入口气泡而保留列表内真实未读。
- **消息列表与归档**：采用无外框直铺会话行（高 `72–76dp`、`48dp` 圆形头像、右侧时间与 `18–20dp` 红胶囊未读）；普通用户端官方渠道固定置顶，使用极轻柔蓝浅底 + 低调蓝「官方」标签 + 小图钉，昵称过长先省略不挤掉官方标或右侧元数据。历史归档入口无外框直铺于列表底部（存在归档时显示，含归档未读数）。作者端支持页内 `12dp` 折叠搜索框（工具栏放大镜仅高亮着色、无底板）。
- **单向在线状态与头像绿点去重**：真实在线/离线状态仅对普通用户生效，**仅作者端（PM 作者账号与 Admin 收件箱）查看普通用户时展示用户真实在线/离线态**；**普通用户查看官方作者永远显示为「在线」**（仅归档历史会话显示「历史只读会话」）。消息列表行内 `48dp` 圆形头像右下角可展示在线绿点（作者端按用户真实在线态显隐）；**聊天详情页顶栏 `38dp` 圆形头像不再叠加右下角绿点**，仅由昵称下方状态行展示 `● 在线` / `离线` / `连接中…`，避免与状态行绿点重复。
- **聊天详情视觉与 Telegram 风格消息状态**：沿用规范同源画布（浅 `#FBFBFD` / 深 `#111318`），顶栏左侧 `38dp` 圆形头像（无右下角绿点）+ 昵称/官方标 + 状态行，**顶栏右侧极简不放 `⋯`**；己方气泡采用晴空淡蓝渐变底配深色字（夜间深晴空蓝底配亮字），对方气泡采用 `--surface-muted`。己方消息状态采用 Telegram 风格：
  - **发送中**：气泡左侧加载转圈 + 下方「发送中…」。
  - **发送成功**（服务端持久化完成）：气泡下方右侧灰色单勾 `✓`。
  - **对方已读**：气泡下方右侧品牌蓝双勾 `✓✓`。
  - **发送失败**：气泡下方右侧红叉 `✕ 发送失败`，同时气泡**左侧**展示圆形重发图标 `↻`，点击按原 `clientMessageId` 幂等重发。
- **底部输入栏、占位面板与 `PmIme` 联动**：
  - **去语音键与挤压过渡**：不设左侧语音按钮，输入框左贴撑满；右侧放置「表情」图标与「加号」图标。输入非空文字时，右侧加号平滑弹性扩张为蓝底「发送」按键，顺滑将表情与输入框向左推挤（严禁闪现跳变）。
  - **加号面板与键盘等高覆盖**：点击 `+` 旋转 `45°` 变为 `×` 并展开等高底部面板（高度复用实测 `imeBottomPx`，无记录兜底 `280dp`）；面板采用 **4 列左对齐**（无分页圆点），首行放置「图片 / 拍摄 / 文件」3 个占位入口，点击统一弹 `PmMessage` 轻提示。点击表情图标展开等高空白面板提示「表情即将开放」。任意面板展开时点击输入框弹出系统键盘，键盘直接等高覆盖面板区且 `×` 自动旋回 `+`，避免聊天区高度跳动。
  - **5.5 行自适应与 `PmBottomSheet` 放大编辑**：输入框高度随内容自适应，**最大封顶 5.5 行**（5~6 行之间，超出内部滚动）；输入**超过 2 行**时右上角淡入圆形 `^` 放大按钮。点击 `^` 统一通过 `PmBottomSheet`（`24dp` 顶圆角 + 顶部拖拽柄 + 右上 `v` 收起按钮）弹出全屏式编辑，不直接原地拉伸输入栏；底栏同步为「图片 / 拍摄 / 文件 / 表情 + 发送」，与聊天栏草稿双向同步。
  - **原生 `PmIme` 复用**：聊天页统一接入 `PmImeAnimationController`（`PmImeWindowMode.ROOT_IME_PADDING` + `PmImeAnimationStrategy.TRANSLATE_DEFERRED`）；放大编辑 Sheet 接入 `PmImeWindowMode.SHEET_INTERNAL_COMPRESS` 压缩中间文本编辑区。
- **顶部专用 IM 横幅**：复用 `PmNotificationBanner` 队列与 Host，通过 `ImMessageBannerSpec` / `ImMessageBannerView` 渲染（圆角 `18–20dp`、默认清透磨砂并与外观磨砂开关联动、`44dp` 圆形头像 + 昵称/官方标 + 单行摘要 + 右上时间 + 右下计数），点击直达聊天、关闭/上滑不标已读。
