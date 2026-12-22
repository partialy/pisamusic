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
export type AppearanceTab = "window" | "player";
export type SettingEntry = {
  id: string;
  group: SettingGroup;
  title: string;
  keywords: readonly string[];
  anchor: string;
  scene?: LyricScene;
  appearanceTab?: AppearanceTab;
};
export const SETTING_REGISTRY: readonly SettingEntry[] = [
  {id:"desktop-font-size",group:"lyric",title:"字体大小",keywords:["字号"],anchor:"desktop-font-size",scene:"desktop"},
  {id:"desktop-font-family",group:"lyric",title:"字体系列",keywords:["字体"],anchor:"desktop-font-family",scene:"desktop"},
  {id:"desktop-font-weight",group:"lyric",title:"字体粗细",keywords:["字重"],anchor:"desktop-font-weight",scene:"desktop"},
  {id:"desktop-outline",group:"lyric",title:"自动描边",keywords:["边缘"],anchor:"desktop-outline",scene:"desktop"},
  {id:"desktop-fps",group:"lyric",title:"渲染帧率",keywords:["fps","刷新率"],anchor:"desktop-fps",scene:"desktop"},
  {
    "id": "theme-mode",
    "group": "appearance",
    "title": "明暗模式",
    "keywords": [
      "深色",
      "浅色",
      "夜间",
      "系统",
      "主题模式"
    ],
    "anchor": "theme-mode",
    "appearanceTab": "window"
  },
  {
    "id": "theme-accent",
    "group": "appearance",
    "title": "主题强调色 / 点睛配色",
    "keywords": [
      "主题色",
      "强调色",
      "配色"
    ],
    "anchor": "theme-accent",
    "appearanceTab": "window"
  },
  {
    "id": "song-accent",
    "group": "appearance",
    "title": "跟随歌曲自动换色",
    "keywords": [
      "封面"
    ],
    "anchor": "song-accent",
    "appearanceTab": "window"
  },
  {
    "id": "color-progress",
    "group": "appearance",
    "title": "三色流光配色",
    "keywords": [
      "彩色进度条",
      "流光"
    ],
    "anchor": "color-progress",
    "appearanceTab": "window"
  },
  {
    "id": "logo-animation",
    "group": "appearance",
    "title": "logo动画",
    "keywords": [
      "标志"
    ],
    "anchor": "logo-animation",
    "appearanceTab": "window"
  },
  {
    "id": "page-animation",
    "group": "appearance",
    "title": "页面切换动画",
    "keywords": [],
    "anchor": "page-animation",
    "appearanceTab": "window"
  },
  {
    "id": "startup-animation",
    "group": "appearance",
    "title": "启动动画",
    "keywords": [],
    "anchor": "startup-animation",
    "appearanceTab": "window"
  },
  {
    "id": "app-background",
    "group": "appearance",
    "title": "背景类型",
    "keywords": [
      "背景模式",
      "壁纸",
      "纯色",
      "动态"
    ],
    "anchor": "app-background",
    "appearanceTab": "window"
  },
  {
    "id": "auto-background",
    "group": "appearance",
    "title": "自动生成背景渐变",
    "keywords": ["自动设置背景"],
    "anchor": "auto-background",
    "appearanceTab": "window"
  },
  {
    "id": "gradient-direction",
    "group": "appearance",
    "title": "渐变方向",
    "keywords": [],
    "anchor": "gradient-direction",
    "appearanceTab": "window"
  },
  {
    "id": "gradient-color",
    "group": "appearance",
    "title": "渐变颜色",
    "keywords": [],
    "anchor": "gradient-color",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-presets",
    "group": "appearance",
    "title": "窗口内置预设套装",
    "keywords": ["焕新", "换新", "下雪", "下雨", "气泡", "星轨", "经典纯色", "壁纸通透"],
    "anchor": "refreshed-presets",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-backdrop",
    "group": "appearance",
    "title": "窗口背景类型",
    "keywords": ["焕新", "背景", "极光", "夜景", "壁纸"],
    "anchor": "refreshed-backdrop",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-weather",
    "group": "appearance",
    "title": "前景天气特效类型",
    "keywords": ["渗水", "积雪", "冰冻", "窗花", "雨", "雪"],
    "anchor": "refreshed-weather",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-progress",
    "group": "appearance",
    "title": "底栏进度条样式",
    "keywords": ["浪花", "雪花", "进度条", "底栏", "流光"],
    "anchor": "refreshed-progress",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-surface",
    "group": "appearance",
    "title": "底栏玻璃窗材质",
    "keywords": ["磨砂", "液态玻璃", "冰冻", "玻璃窗"],
    "anchor": "refreshed-surface",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-button-mat",
    "group": "appearance",
    "title": "按钮玻璃材质",
    "keywords": ["磨砂", "液态玻璃", "按钮"],
    "anchor": "refreshed-button-mat",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-fps",
    "group": "appearance",
    "title": "天气粒子帧率上限",
    "keywords": ["120", "帧率", "fps", "性能", "天气"],
    "anchor": "refreshed-fps",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-backdrop-fps",
    "group": "appearance",
    "title": "动态背景帧率",
    "keywords": ["背景", "帧率", "fps", "30", "性能"],
    "anchor": "refreshed-backdrop-fps",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-bar-fx-fps",
    "group": "appearance",
    "title": "底栏特效与进度条帧率",
    "keywords": ["冰冻", "结霜", "进度条", "底栏", "帧率", "fps", "60"],
    "anchor": "refreshed-bar-fx-fps",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-density",
    "group": "appearance",
    "title": "天气粒子密度",
    "keywords": ["粒子", "密度", "下雪", "下雨"],
    "anchor": "refreshed-density",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-upper-weather",
    "group": "appearance",
    "title": "业务区前景落雨/飘雪",
    "keywords": ["前景", "下雨", "下雪"],
    "anchor": "refreshed-upper-weather",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-pause-freeze",
    "group": "appearance",
    "title": "暂停播放时冻结动效",
    "keywords": ["冻结", "暂停", "省电"],
    "anchor": "refreshed-pause-freeze",
    "appearanceTab": "window"
  },
  {
    "id": "refreshed-custom-presets",
    "group": "appearance",
    "title": "窗口个人混搭套装",
    "keywords": ["自定义", "套装", "焕新", "混搭"],
    "anchor": "refreshed-custom-presets",
    "appearanceTab": "window"
  },
  {
    "id": "low-power",
    "group": "appearance",
    "title": "自动低能耗",
    "keywords": [
      "性能",
      "省电"
    ],
    "anchor": "low-power",
    "appearanceTab": "window"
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
    "anchor": "perf-panel",
    "appearanceTab": "window"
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
    "anchor": "close-action",
    "appearanceTab": "window"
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
    "group": "appearance",
    "title": "主播放器背景类型",
    "keywords": [
      "播放界面背景",
      "流光",
      "壁纸",
      "暗夜雨海"
    ],
    "anchor": "player-background",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-presets",
    "group": "appearance",
    "title": "主播放器内置预设套装",
    "keywords": ["主播放器", "冬日落雪", "听雨观窗", "暗夜雨海", "深海气泡", "深空星轨", "封面流光", "套装"],
    "anchor": "player-theme-presets",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-backdrop",
    "group": "appearance",
    "title": "主播放器背景氛围",
    "keywords": ["主播放器", "极光", "夜景", "深海", "星云", "流光"],
    "anchor": "player-theme-backdrop",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-particles",
    "group": "appearance",
    "title": "主播放器精细粒子层",
    "keywords": ["主播放器", "雪花", "下雨", "玻璃水珠", "气泡", "星尘"],
    "anchor": "player-theme-particles",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-progress",
    "group": "appearance",
    "title": "主播放器主题进度条",
    "keywords": ["主播放器", "进度条", "浪花", "雪花", "气泡管", "星轨"],
    "anchor": "player-theme-progress",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-planet-thumb",
    "group": "appearance",
    "title": "星轨天体滑块",
    "keywords": ["主播放器", "土星", "新月", "太阳", "星辰", "彗星", "滑块"],
    "anchor": "player-theme-planet-thumb",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-btn-mat",
    "group": "appearance",
    "title": "主播放器控制按钮玻璃材质",
    "keywords": ["主播放器", "液态玻璃", "磨砂", "冰冻", "按钮材质"],
    "anchor": "player-theme-btn-mat",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-cover-frame",
    "group": "appearance",
    "title": "主播放器封面框样式",
    "keywords": ["主播放器", "封面框", "液态玻璃", "磨砂"],
    "anchor": "player-theme-cover-frame",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-tint",
    "group": "appearance",
    "title": "主播放器点睛配色",
    "keywords": ["主播放器", "主题色", "配色", "波纹"],
    "anchor": "player-theme-tint",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-fps",
    "group": "appearance",
    "title": "主播放器粒子与波纹帧率上限",
    "keywords": ["主播放器", "120", "fps", "帧率", "性能", "粒子"],
    "anchor": "player-theme-fps",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-backdrop-fps",
    "group": "appearance",
    "title": "主播放器背景画布帧率",
    "keywords": ["主播放器", "背景", "fps", "帧率", "30", "性能"],
    "anchor": "player-theme-backdrop-fps",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-progress-fps",
    "group": "appearance",
    "title": "主播放器主题进度条帧率",
    "keywords": ["主播放器", "进度条", "fps", "帧率", "60", "性能"],
    "anchor": "player-theme-progress-fps",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-density",
    "group": "appearance",
    "title": "主播放器粒子密度",
    "keywords": ["主播放器", "密度", "粒子"],
    "anchor": "player-theme-density",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-speed",
    "group": "appearance",
    "title": "主播放器动画速率",
    "keywords": ["主播放器", "速度", "速率", "动画"],
    "anchor": "player-theme-speed",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-wind",
    "group": "appearance",
    "title": "鼠标风场与气泡推开",
    "keywords": ["主播放器", "风场", "鼠标", "气泡"],
    "anchor": "player-theme-wind",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-pause-freeze",
    "group": "appearance",
    "title": "主播放器暂停时冻结动效",
    "keywords": ["主播放器", "暂停", "冻结", "省电"],
    "anchor": "player-theme-pause-freeze",
    "appearanceTab": "player"
  },
  {
    "id": "player-theme-custom",
    "group": "appearance",
    "title": "主播放器个人混搭套装",
    "keywords": ["主播放器", "自定义", "套装", "保存", "混搭"],
    "anchor": "player-theme-custom",
    "appearanceTab": "player"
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
export function searchSettings(query: string, _backgroundMode?: string): SettingEntry[] {
  const tokens = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (!tokens.length) return [];
  return SETTING_REGISTRY.filter((item) =>
    tokens.every((token) =>
      [
        item.title,
        item.id,
        ...item.keywords,
        SETTING_GROUPS.find((group) => group.id === item.group)?.title,
        item.appearanceTab === "player"
          ? "主播放器主题"
          : item.appearanceTab === "window"
            ? "窗口主题"
            : "",
        item.scene === "desktop"
          ? "桌面歌词"
          : item.scene === "playerbar"
            ? "底栏歌词 播放栏"
            : "",
      ]
        .join(" ")
        .toLowerCase()
        .includes(token)
    )
  );
}

export type SettingProtocolTarget = {
  group: SettingGroup;
  anchor: string;
  scene?: LyricScene;
  appearanceTab?: AppearanceTab;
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
  "appearance:theme_mode": { group: "appearance", anchor: "theme-mode", appearanceTab: "window" },
  "appearance:app_background": { group: "appearance", anchor: "app-background", appearanceTab: "window" },
  "appearance:low_power": { group: "appearance", anchor: "low-power", appearanceTab: "window" },
  "appearance:logo_animation": { group: "appearance", anchor: "logo-animation", appearanceTab: "window" },
  "appearance:perf_panel": { group: "appearance", anchor: "perf-panel", appearanceTab: "window" },
  "player:player_appearance": { group: "appearance", anchor: "player-theme-presets", appearanceTab: "player" },
  "player:dynamic_background_settings": { group: "appearance", anchor: "player-background", appearanceTab: "player" },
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
