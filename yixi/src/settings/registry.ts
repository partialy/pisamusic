export const SETTING_GROUPS = [
  {
    "id": "account",
    "title": "个人账号",
    "subtitle": "云同步与三方音源凭据",
    "section": "账号"
  },
  {
    "id": "appearance",
    "title": "外观设置",
    "subtitle": "主题模式、背景与动效",
    "section": "听歌与体验"
  },
  {
    "id": "playback",
    "title": "播放与音效",
    "subtitle": "变速变调、换源策略与 DSP V2",
    "section": "听歌与体验"
  },
  {
    "id": "lyric",
    "title": "歌词与播放器",
    "subtitle": "主播放器、桌面与底栏歌词",
    "section": "听歌与体验"
  },
  {
    "id": "download",
    "title": "下载设置",
    "subtitle": "目录、并发与元信息写入",
    "section": "听歌与体验"
  },
  {
    "id": "shortcut",
    "title": "快捷键",
    "subtitle": "应用内与全局热键绑定",
    "section": "听歌与体验"
  },
  {
    "id": "storage",
    "title": "存储与数据",
    "subtitle": "缓存统计、本地目录与备份恢复",
    "section": "系统与数据"
  },
  {
    "id": "lab",
    "title": "实验室",
    "subtitle": "诊断日志与音频分析",
    "section": "系统与数据"
  },
  {
    "id": "about",
    "title": "关于与公告",
    "subtitle": "版本更新、反馈与系统公告",
    "section": "系统与数据"
  }
] as const;
export type SettingGroup = typeof SETTING_GROUPS[number]["id"];
export type SettingGroupMeta = typeof SETTING_GROUPS[number];
export const SETTING_NAV_SECTIONS: readonly { label: string; items: readonly SettingGroupMeta[] }[] = [
  {
    label: "账号",
    items: SETTING_GROUPS.filter((g) => g.section === "账号"),
  },
  {
    label: "听歌与体验",
    items: SETTING_GROUPS.filter((g) => g.section === "听歌与体验"),
  },
  {
    label: "系统与数据",
    items: SETTING_GROUPS.filter((g) => g.section === "系统与数据"),
  },
];
export type LyricScene = "player" | "desktop" | "playerbar";
export type SettingEntry = { id: string; group: SettingGroup; title: string; keywords: readonly string[]; anchor: string; scene?: LyricScene; visible?: "color" | "image" | "refreshed" };
export const SETTING_REGISTRY: readonly SettingEntry[] = [
  {id:"desktop-font-size",group:"lyric",title:"字体大小",keywords:["字号"],anchor:"desktop-font-size",scene:"desktop"},
  {id:"desktop-font-family",group:"lyric",title:"字体系列",keywords:["字体"],anchor:"desktop-font-family",scene:"desktop"},
  {id:"desktop-font-weight",group:"lyric",title:"字体粗细",keywords:["字重"],anchor:"desktop-font-weight",scene:"desktop"},
  {id:"desktop-outline",group:"lyric",title:"自动描边",keywords:["边缘"],anchor:"desktop-outline",scene:"desktop"},
  {id:"desktop-fps",group:"lyric",title:"渲染帧率",keywords:["fps","刷新率"],anchor:"desktop-fps",scene:"desktop"},
  {
    "id": "theme-mode",
    "group": "appearance",
    "title": "主题模式",
    "keywords": [
      "深色",
      "浅色",
      "夜间",
      "系统"
    ],
    "anchor": "theme-mode"
  },
  {
    "id": "theme-accent",
    "group": "appearance",
    "title": "主题色",
    "keywords": [
      "强调色",
      "配色"
    ],
    "anchor": "theme-accent"
  },
  {
    "id": "song-accent",
    "group": "appearance",
    "title": "跟随歌曲自动换色",
    "keywords": [
      "封面"
    ],
    "anchor": "song-accent"
  },
  {
    "id": "color-progress",
    "group": "appearance",
    "title": "彩色进度条",
    "keywords": [
      "流光"
    ],
    "anchor": "color-progress"
  },
  {
    "id": "logo-animation",
    "group": "appearance",
    "title": "logo动画",
    "keywords": [
      "标志"
    ],
    "anchor": "logo-animation"
  },
  {
    "id": "page-animation",
    "group": "appearance",
    "title": "页面切换动画",
    "keywords": [],
    "anchor": "page-animation"
  },
  {
    "id": "startup-animation",
    "group": "appearance",
    "title": "启动动画",
    "keywords": [],
    "anchor": "startup-animation"
  },
  {
    "id": "app-background",
    "group": "appearance",
    "title": "背景模式",
    "keywords": [
      "壁纸"
    ],
    "anchor": "app-background"
  },
  {
    "id": "auto-background",
    "group": "appearance",
    "title": "自动设置背景",
    "keywords": [],
    "anchor": "auto-background",
    "visible": "color"
  },
  {
    "id": "gradient-direction",
    "group": "appearance",
    "title": "渐变方向",
    "keywords": [],
    "anchor": "gradient-direction",
    "visible": "color"
  },
  {
    "id": "gradient-color",
    "group": "appearance",
    "title": "渐变颜色",
    "keywords": [],
    "anchor": "gradient-color",
    "visible": "color"
  },
  {
    "id": "wallpaper-current",
    "group": "appearance",
    "title": "当前图片",
    "keywords": [
      "壁纸"
    ],
    "anchor": "wallpaper-current",
    "visible": "image"
  },
  {
    "id": "wallpaper-library",
    "group": "appearance",
    "title": "图片库",
    "keywords": [
      "壁纸"
    ],
    "anchor": "wallpaper-library",
    "visible": "image"
  },
  {
    "id": "wallpaper-blur",
    "group": "appearance",
    "title": "背景模糊度",
    "keywords": [],
    "anchor": "wallpaper-blur",
    "visible": "image"
  },
  {
    "id": "wallpaper-brightness",
    "group": "appearance",
    "title": "背景亮度",
    "keywords": [],
    "anchor": "wallpaper-brightness",
    "visible": "image"
  },
  {
    "id": "refreshed-presets",
    "group": "appearance",
    "title": "焕新主题套装",
    "keywords": ["焕新", "换新", "下雪", "下雨", "气泡", "星轨"],
    "anchor": "refreshed-presets",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-backdrop",
    "group": "appearance",
    "title": "整窗动态背景",
    "keywords": ["焕新", "背景", "极光", "夜景"],
    "anchor": "refreshed-backdrop",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-weather",
    "group": "appearance",
    "title": "玻璃窗天气特效",
    "keywords": ["渗水", "积雪", "冰冻", "窗花", "雨", "雪"],
    "anchor": "refreshed-weather",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-progress",
    "group": "appearance",
    "title": "迷你播放器进度条样式",
    "keywords": ["浪花", "雪花", "进度条", "底栏"],
    "anchor": "refreshed-progress",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-surface",
    "group": "appearance",
    "title": "底栏玻璃窗材质",
    "keywords": ["磨砂", "液态玻璃", "冰冻", "玻璃窗"],
    "anchor": "refreshed-surface",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-button-mat",
    "group": "appearance",
    "title": "底栏按钮玻璃材质",
    "keywords": ["磨砂", "液态玻璃", "按钮"],
    "anchor": "refreshed-button-mat",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-tint",
    "group": "appearance",
    "title": "点睛配色",
    "keywords": ["焕新", "主题色", "高亮"],
    "anchor": "refreshed-tint",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-fps",
    "group": "appearance",
    "title": "天气粒子帧率上限",
    "keywords": ["120", "帧率", "fps", "性能", "天气"],
    "anchor": "refreshed-fps",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-backdrop-fps",
    "group": "appearance",
    "title": "全窗动态背景帧率",
    "keywords": ["背景", "帧率", "fps", "30", "性能"],
    "anchor": "refreshed-backdrop-fps",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-bar-fx-fps",
    "group": "appearance",
    "title": "冰冻特效与底栏进度条帧率",
    "keywords": ["冰冻", "结霜", "进度条", "底栏", "帧率", "fps", "60"],
    "anchor": "refreshed-bar-fx-fps",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-density",
    "group": "appearance",
    "title": "雨雪粒子密度",
    "keywords": ["粒子", "密度", "下雪", "下雨"],
    "anchor": "refreshed-density",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-upper-weather",
    "group": "appearance",
    "title": "业务区前景落雨/飘雪",
    "keywords": ["前景", "下雨", "下雪"],
    "anchor": "refreshed-upper-weather",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-click-ripple",
    "group": "appearance",
    "title": "点击底栏玻璃互动",
    "keywords": ["波纹", "水珠", "互动"],
    "anchor": "refreshed-click-ripple",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-pause-freeze",
    "group": "appearance",
    "title": "暂停播放时冻结动效",
    "keywords": ["冻结", "暂停", "省电"],
    "anchor": "refreshed-pause-freeze",
    "visible": "refreshed"
  },
  {
    "id": "refreshed-custom-presets",
    "group": "appearance",
    "title": "个人自定义搭配",
    "keywords": ["自定义", "套装", "焕新"],
    "anchor": "refreshed-custom-presets",
    "visible": "refreshed"
  },
  {
    "id": "low-power",
    "group": "appearance",
    "title": "自动低能耗",
    "keywords": [
      "性能",
      "省电"
    ],
    "anchor": "low-power"
  },
  {
    "id": "perf-panel",
    "group": "appearance",
    "title": "渲染性能监控面板",
    "keywords": [
      "性能",
      "性能面板",
      "CPU",
      "GPU",
      "FPS",
      "渲染",
      "卡顿"
    ],
    "anchor": "perf-panel"
  },
  {
    "id": "close-action",
    "group": "appearance",
    "title": "退出App时执行操作",
    "keywords": [
      "托盘",
      "关闭",
      "窗口"
    ],
    "anchor": "close-action"
  },
  {
    "id": "skip-no-source",
    "group": "playback",
    "title": "无源自动下一曲",
    "keywords": [
      "换源",
      "失败",
      "跳过"
    ],
    "anchor": "skip-no-source"
  },
  {
    "id": "scan-path",
    "group": "storage",
    "title": "本地扫描目录",
    "keywords": [
      "本地曲库",
      "文件夹"
    ],
    "anchor": "scan-path"
  },
  {
    "id": "cache-path",
    "group": "storage",
    "title": "缓存目录",
    "keywords": [],
    "anchor": "cache-path"
  },
  {
    "id": "cache-limit",
    "group": "storage",
    "title": "缓存大小限制",
    "keywords": [
      "容量"
    ],
    "anchor": "cache-limit"
  },
  {
    "id": "request-enabled",
    "group": "storage",
    "title": "启用请求缓存",
    "keywords": [],
    "anchor": "request-enabled"
  },
  {
    "id": "request-space",
    "group": "storage",
    "title": "请求缓存空间",
    "keywords": [],
    "anchor": "request-space"
  },
  {
    "id": "download-path",
    "group": "download",
    "title": "下载目录",
    "keywords": [],
    "anchor": "download-path"
  },
  {
    "id": "download-concurrency",
    "group": "download",
    "title": "同时下载数量",
    "keywords": [
      "并发"
    ],
    "anchor": "download-concurrency"
  },
  {
    "id": "download-naming",
    "group": "download",
    "title": "歌曲命名方式",
    "keywords": [],
    "anchor": "download-naming"
  },
  {
    "id": "download-tags",
    "group": "download",
    "title": "写入歌曲标签",
    "keywords": [],
    "anchor": "download-tags"
  },
  {
    "id": "download-cover",
    "group": "download",
    "title": "写入封面标签",
    "keywords": [],
    "anchor": "download-cover"
  },
  {
    "id": "download-lyric",
    "group": "download",
    "title": "写入歌词标签",
    "keywords": [],
    "anchor": "download-lyric"
  },
  {
    "id": "download-sidecar",
    "group": "download",
    "title": "下载歌词到同目录",
    "keywords": [],
    "anchor": "download-sidecar"
  },
  {
    "id": "player-style",
    "group": "lyric",
    "title": "歌词样式",
    "keywords": [
      "逐字",
      "AMLyric",
      "配色"
    ],
    "anchor": "player-style",
    "scene": "player"
  },
  {
    "id": "player-font-size",
    "group": "lyric",
    "title": "字体大小",
    "keywords": [],
    "anchor": "player-font-size",
    "scene": "player"
  },
  {
    "id": "player-font",
    "group": "lyric",
    "title": "字体系列",
    "keywords": [],
    "anchor": "player-font",
    "scene": "player"
  },
  {
    "id": "player-bold",
    "group": "lyric",
    "title": "字体加粗",
    "keywords": [],
    "anchor": "player-bold",
    "scene": "player"
  },
  {
    "id": "player-shadow",
    "group": "lyric",
    "title": "文字阴影",
    "keywords": [],
    "anchor": "player-shadow",
    "scene": "player"
  },
  {
    "id": "player-opacity",
    "group": "lyric",
    "title": "文字不透明度",
    "keywords": [],
    "anchor": "player-opacity",
    "scene": "player"
  },
  {
    "id": "player-fps",
    "group": "lyric",
    "title": "渲染帧率",
    "keywords": [],
    "anchor": "player-fps",
    "scene": "player"
  },
  {
    "id": "word-lyric",
    "group": "lyric",
    "title": "逐字歌词",
    "keywords": [],
    "anchor": "word-lyric",
    "scene": "player"
  },
  {
    "id": "secondary-lyric",
    "group": "lyric",
    "title": "副歌词显示",
    "keywords": [
      "翻译",
      "音译"
    ],
    "anchor": "secondary-lyric",
    "scene": "player"
  },
  {
    "id": "immersive",
    "group": "lyric",
    "title": "沉浸式播放",
    "keywords": [],
    "anchor": "immersive",
    "scene": "player"
  },
  {
    "id": "lyric-center",
    "group": "lyric",
    "title": "水平居中",
    "keywords": [],
    "anchor": "lyric-center",
    "scene": "player"
  },
  {
    "id": "lyric-position",
    "group": "lyric",
    "title": "当前行垂直位置",
    "keywords": [],
    "anchor": "lyric-position",
    "scene": "player"
  },
  {
    "id": "queue-collapse",
    "group": "lyric",
    "title": "播放队列自动收起",
    "keywords": [],
    "anchor": "queue-collapse",
    "scene": "player"
  },
  {
    "id": "player-background",
    "group": "lyric",
    "title": "背景模式",
    "keywords": [
      "播放界面背景",
      "流光",
      "壁纸"
    ],
    "anchor": "player-background",
    "scene": "player"
  },
  {
    "id": "player-theme-mode",
    "group": "lyric",
    "title": "主播放器外观模式",
    "keywords": ["主播放器", "焕新", "换新", "经典", "主题外观"],
    "anchor": "player-theme-mode",
    "scene": "player"
  },
  {
    "id": "player-theme-presets",
    "group": "lyric",
    "title": "主播放器内置套装",
    "keywords": ["主播放器", "冬日落雪", "听雨观窗", "深海气泡", "深空星轨", "套装"],
    "anchor": "player-theme-presets",
    "scene": "player"
  },
  {
    "id": "player-theme-backdrop",
    "group": "lyric",
    "title": "主播放器背景氛围",
    "keywords": ["主播放器", "极光", "夜景", "深海", "星云", "流光"],
    "anchor": "player-theme-backdrop",
    "scene": "player"
  },
  {
    "id": "player-theme-particles",
    "group": "lyric",
    "title": "主播放器精细粒子层",
    "keywords": ["主播放器", "雪花", "下雨", "玻璃水珠", "气泡", "星尘"],
    "anchor": "player-theme-particles",
    "scene": "player"
  },
  {
    "id": "player-theme-progress",
    "group": "lyric",
    "title": "主播放器主题进度条",
    "keywords": ["主播放器", "进度条", "浪花", "雪花", "气泡管", "星轨"],
    "anchor": "player-theme-progress",
    "scene": "player"
  },
  {
    "id": "player-theme-planet-thumb",
    "group": "lyric",
    "title": "星轨天体滑块",
    "keywords": ["主播放器", "土星", "新月", "太阳", "星辰", "彗星", "滑块"],
    "anchor": "player-theme-planet-thumb",
    "scene": "player"
  },
  {
    "id": "player-theme-btn-mat",
    "group": "lyric",
    "title": "主播放器控制按钮玻璃材质",
    "keywords": ["主播放器", "液态玻璃", "磨砂", "冰冻", "按钮材质"],
    "anchor": "player-theme-btn-mat",
    "scene": "player"
  },
  {
    "id": "player-theme-tint",
    "group": "lyric",
    "title": "主播放器点睛配色",
    "keywords": ["主播放器", "主题色", "配色", "波纹"],
    "anchor": "player-theme-tint",
    "scene": "player"
  },
  {
    "id": "player-theme-fps",
    "group": "lyric",
    "title": "主播放器粒子与波纹帧率上限",
    "keywords": ["主播放器", "120", "fps", "帧率", "性能", "粒子"],
    "anchor": "player-theme-fps",
    "scene": "player"
  },
  {
    "id": "player-theme-backdrop-fps",
    "group": "lyric",
    "title": "主播放器背景画布帧率",
    "keywords": ["主播放器", "背景", "fps", "帧率", "30", "性能"],
    "anchor": "player-theme-backdrop-fps",
    "scene": "player"
  },
  {
    "id": "player-theme-progress-fps",
    "group": "lyric",
    "title": "主播放器主题进度条帧率",
    "keywords": ["主播放器", "进度条", "fps", "帧率", "60", "性能"],
    "anchor": "player-theme-progress-fps",
    "scene": "player"
  },
  {
    "id": "player-theme-density",
    "group": "lyric",
    "title": "主播放器粒子密度",
    "keywords": ["主播放器", "密度", "粒子"],
    "anchor": "player-theme-density",
    "scene": "player"
  },
  {
    "id": "player-theme-speed",
    "group": "lyric",
    "title": "主播放器动画速率",
    "keywords": ["主播放器", "速度", "速率", "动画"],
    "anchor": "player-theme-speed",
    "scene": "player"
  },
  {
    "id": "player-theme-ripple",
    "group": "lyric",
    "title": "点击与拖曳背景波纹",
    "keywords": ["主播放器", "波纹", "涟漪", "互动"],
    "anchor": "player-theme-ripple",
    "scene": "player"
  },
  {
    "id": "player-theme-wind",
    "group": "lyric",
    "title": "鼠标风场与气泡推开",
    "keywords": ["主播放器", "风场", "鼠标", "气泡"],
    "anchor": "player-theme-wind",
    "scene": "player"
  },
  {
    "id": "player-theme-pause-freeze",
    "group": "lyric",
    "title": "主播放器暂停时冻结动效",
    "keywords": ["主播放器", "暂停", "冻结", "省电"],
    "anchor": "player-theme-pause-freeze",
    "scene": "player"
  },
  {
    "id": "player-theme-custom",
    "group": "lyric",
    "title": "主播放器个人自定义搭配",
    "keywords": ["主播放器", "自定义", "套装", "保存"],
    "anchor": "player-theme-custom",
    "scene": "player"
  },
  {
    "id": "desktop-enabled",
    "group": "lyric",
    "title": "启用桌面歌词",
    "keywords": [],
    "anchor": "desktop-enabled",
    "scene": "desktop"
  },
  {
    "id": "desktop-style",
    "group": "lyric",
    "title": "歌词样式",
    "keywords": [
      "桌面歌词",
      "配色"
    ],
    "anchor": "desktop-style",
    "scene": "desktop"
  },
  {
    "id": "desktop-secondary",
    "group": "lyric",
    "title": "副歌词显示",
    "keywords": [
      "翻译",
      "音译"
    ],
    "anchor": "desktop-secondary",
    "scene": "desktop"
  },
  {
    "id": "desktop-lock",
    "group": "lyric",
    "title": "锁定窗口",
    "keywords": [
      "鼠标穿透"
    ],
    "anchor": "desktop-lock",
    "scene": "desktop"
  },
  {
    "id": "desktop-overlay",
    "group": "lyric",
    "title": "覆盖任务栏",
    "keywords": [],
    "anchor": "desktop-overlay",
    "scene": "desktop"
  },
  {
    "id": "desktop-size",
    "group": "lyric",
    "title": "尺寸",
    "keywords": [],
    "anchor": "desktop-size",
    "scene": "desktop"
  },
  {
    "id": "bar-enabled",
    "group": "lyric",
    "title": "显示底栏歌词",
    "keywords": [
      "播放栏"
    ],
    "anchor": "bar-enabled",
    "scene": "playerbar"
  },
  {
    "id": "bar-paused",
    "group": "lyric",
    "title": "暂停时保留歌词",
    "keywords": [],
    "anchor": "bar-paused",
    "scene": "playerbar"
  },
  {
    "id": "bar-mode",
    "group": "lyric",
    "title": "歌词模式",
    "keywords": [],
    "anchor": "bar-mode",
    "scene": "playerbar"
  },
  {
    "id": "bar-font-size",
    "group": "lyric",
    "title": "字体大小",
    "keywords": [],
    "anchor": "bar-font-size",
    "scene": "playerbar"
  },
  {
    "id": "bar-font",
    "group": "lyric",
    "title": "字体系列",
    "keywords": [],
    "anchor": "bar-font",
    "scene": "playerbar"
  },
  {
    "id": "bar-bold",
    "group": "lyric",
    "title": "字体加粗",
    "keywords": [],
    "anchor": "bar-bold",
    "scene": "playerbar"
  },
  {
    "id": "bar-opacity",
    "group": "lyric",
    "title": "文字不透明度",
    "keywords": [],
    "anchor": "bar-opacity",
    "scene": "playerbar"
  },
  {
    "id": "bar-theme",
    "group": "lyric",
    "title": "颜色跟随主题",
    "keywords": [],
    "anchor": "bar-theme",
    "scene": "playerbar"
  },
  {
    "id": "shortcut-enabled",
    "group": "shortcut",
    "title": "开启快捷键",
    "keywords": [],
    "anchor": "shortcut-enabled"
  },
  {
    "id": "shortcut-global",
    "group": "shortcut",
    "title": "全局可用",
    "keywords": [],
    "anchor": "shortcut-global"
  },
  {
    "id": "account-sync",
    "group": "account",
    "title": "个人账号与同步",
    "keywords": [
      "登录",
      "注册",
      "退出登录",
      "云同步"
    ],
    "anchor": "account-sync"
  },
  {
    "id": "third-party",
    "group": "account",
    "title": "三方账号",
    "keywords": [
      "酷狗",
      "网易",
      "QQ",
      "KL",
      "凭证"
    ],
    "anchor": "third-party"
  },
  {
    "id": "kl-accounts",
    "group": "account",
    "title": "KL 多账号与 KLAUTO 导入",
    "keywords": [
      "KL",
      "概念版",
      "KLAUTO",
      "导入",
      "多账号"
    ],
    "anchor": "kl-accounts"
  },
  {
    "id": "tuning",
    "group": "playback",
    "title": "变速变调",
    "keywords": [
      "速度",
      "音高"
    ],
    "anchor": "tuning"
  },
  {
    "id": "source-policy",
    "group": "playback",
    "title": "换源策略",
    "keywords": [
      "音源",
      "兜底"
    ],
    "anchor": "source-policy"
  },
  {
    "id": "dsp",
    "group": "playback",
    "title": "DSP V2 音效",
    "keywords": [
      "均衡器",
      "音色",
      "混响",
      "声场"
    ],
    "anchor": "dsp"
  },
  {
    "id": "shortcut-bind",
    "group": "shortcut",
    "title": "快捷键绑定",
    "keywords": [
      "按键",
      "热键"
    ],
    "anchor": "shortcut-bind"
  },
  {
    "id": "custom-source",
    "group": "lab",
    "title": "自定义音源",
    "keywords": [
      "脚本",
      "导入",
      "LX",
      "取链",
      "JS"
    ],
    "anchor": "custom-source"
  },
  {
    "id": "logs",
    "group": "lab",
    "title": "诊断日志中心与故障上报",
    "keywords": [
      "换源",
      "调试",
      "日志"
    ],
    "anchor": "logs"
  },
  {
    "id": "analysis-slot",
    "group": "lab",
    "title": "音频分析实验室",
    "keywords": [
      "频谱",
      "分析"
    ],
    "anchor": "analysis-slot"
  },
  {
    "id": "about",
    "group": "about",
    "title": "关于",
    "keywords": [
      "更新",
      "官网",
      "协议",
      "反馈",
      "隐私",
      "版权"
    ],
    "anchor": "about"
  },
  {
    "id": "announcements",
    "group": "about",
    "title": "公告",
    "keywords": [
      "通知"
    ],
    "anchor": "announcements"
  },
  {
    "id": "backup",
    "group": "storage",
    "title": "本地备份与恢复",
    "keywords": [
      "收藏",
      "歌单",
      "导入",
      "导出",
      "清理"
    ],
    "anchor": "backup"
  },
  {
    "id": "storage-summary",
    "group": "storage",
    "title": "分项存储统计",
    "keywords": [
      "缓存",
      "数据库",
      "体积",
      "占用"
    ],
    "anchor": "storage-summary"
  },
  {
    "id": "player-presets",
    "group": "lyric",
    "title": "歌词配色预设",
    "keywords": [
      "颜色",
      "方案",
      "保存"
    ],
    "anchor": "player-presets",
    "scene": "player"
  },
  {
    "id": "desktop-presets",
    "group": "lyric",
    "title": "桌面歌词配色预设",
    "keywords": [
      "颜色",
      "方案"
    ],
    "anchor": "desktop-presets",
    "scene": "desktop"
  }
];
const aliases: Record<string, SettingGroup> = {
  basic: "appearance",
  local: "storage",
  sync: "account",
  advance: "lab",
  announcements: "about",
  sound: "playback",
  data: "storage",
};
export function resolveSettingGroup(value: unknown, fallback: SettingGroup = "appearance"): SettingGroup {
  const tab = Array.isArray(value) ? value[0] : value;
  if (typeof tab !== "string") return fallback;
  return SETTING_GROUPS.find(group => group.id === tab)?.id ?? (Object.prototype.hasOwnProperty.call(aliases, tab) ? aliases[tab] : fallback);
}
export function searchSettings(query: string, backgroundMode: string): SettingEntry[] {
  const tokens = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (!tokens.length) return [];
  return SETTING_REGISTRY.filter(item => (!item.visible || item.visible === backgroundMode) && tokens.every(token => [item.title, item.id, ...item.keywords, SETTING_GROUPS.find(group => group.id === item.group)?.title, item.scene === "desktop" ? "桌面歌词" : item.scene === "playerbar" ? "底栏歌词 播放栏" : ""].join(" ").toLowerCase().includes(token)));
}

export type SettingProtocolTarget = {
  group: SettingGroup;
  anchor: string;
  scene?: LyricScene;
};

export const SETTING_PROTOCOL_MAP: Readonly<Record<string, SettingProtocolTarget>> = {
  "playback:auto_next_no_source": { group: "playback", anchor: "skip-no-source" },
  "playback:source_policy": { group: "playback", anchor: "source-policy" },
  "playback:tuning": { group: "playback", anchor: "tuning" },
  "download:download_location": { group: "download", anchor: "download-path" },
  "download:file_naming_rule": { group: "download", anchor: "download-naming" },
  "download:download_lyrics": { group: "download", anchor: "download-lyric" },
  "download:write_cover": { group: "download", anchor: "download-cover" },
  "download:write_tags": { group: "download", anchor: "download-tags" },
  "download:write_lyrics": { group: "download", anchor: "download-lyric" },
  "download:download_concurrency": { group: "download", anchor: "download-concurrency" },
  "appearance:theme_mode": { group: "appearance", anchor: "theme-mode" },
  "appearance:app_background": { group: "appearance", anchor: "app-background" },
  "appearance:low_power": { group: "appearance", anchor: "low-power" },
  "appearance:logo_animation": { group: "appearance", anchor: "logo-animation" },
  "appearance:perf_panel": { group: "appearance", anchor: "perf-panel" },
  "player:player_appearance": { group: "lyric", anchor: "player-theme-mode", scene: "player" },
  "player:dynamic_background_settings": { group: "lyric", anchor: "player-background", scene: "player" },
  "lyric:lyric_style": { group: "lyric", anchor: "player-style", scene: "player" },
  "lyric:lyric_colors": { group: "lyric", anchor: "player-presets", scene: "player" },
  "lyric:desktop_lyric": { group: "lyric", anchor: "desktop-enabled", scene: "desktop" },
  "lyric:playerbar_lyric": { group: "lyric", anchor: "bar-enabled", scene: "playerbar" },
  "storage:song_cache": { group: "storage", anchor: "cache-limit" },
  "storage:request_cache": { group: "storage", anchor: "request-enabled" },
  "storage:local_media_scan": { group: "storage", anchor: "scan-path" },
  "data:account_sync": { group: "account", anchor: "account-sync" },
  "data:backup_restore": { group: "storage", anchor: "backup" },
  "data:third_party_accounts": { group: "account", anchor: "third-party" },
  "data:kl_accounts": { group: "account", anchor: "kl-accounts" },
  "diagnostics:custom_source": { group: "lab", anchor: "custom-source" },
  "diagnostics:audio_analysis": { group: "lab", anchor: "analysis-slot" },
  "diagnostics:log_center": { group: "lab", anchor: "logs" },
  "diagnostics:shortcuts": { group: "shortcut", anchor: "shortcut-bind" },
};
