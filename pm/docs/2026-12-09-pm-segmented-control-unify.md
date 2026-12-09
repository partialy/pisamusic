# PM 通用分段器统一实施计划

基线：dev 8c4b7164；仅 PM Android 原生 UI，不改变接口及页面级 Tab。

1. 公共组件：Compact 28dp、Standard 32dp、Large 44dp 等宽样式；完善动态标签更新与窄屏适配，稳定 ID、业务单向状态、禁用及日夜主题。
2. 播放器：歌词对齐、动态背景颜色、气泡水色调/帧率/波纹、Accompanist 对齐/位置、状态栏预设/自定义、主题工坊 choices 五处。
3. 登录与列表：KG/WY 手机号/扫码，评论推荐/热门/最新（仅 WY），扫描结果、播放队列/历史、本地词图任务筛选。
4. DSP：经典及焕新高级调音四段、低频保护/低音中心频率、A/B 原声/音效、PEQ 滤波器类型。
5. 保留所有业务状态、请求取消、刷新、持久化、禁用条件、设置搜索定位 ID、页面级 ViewPager2 Tab。宽内容允许横向滚动，禁止五段文字挤压；保留无障碍语义。
6. 更新 pm/components.md 和 pm/AGENTS.md；静态搜索旧控件、Gradle assembleDebug/testDebugUnitTest；记录不可验证事项。未经确认不合并主树。