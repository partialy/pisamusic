// Generated from shared/pm-action/schema.json; do not edit generated copies.
export const schema = {
  "schemaVersion": 1,
  "maxBytes": 65536,
  "categories": {
    "navigation": "页面导航",
    "dialog": "弹窗与面板",
    "content": "网页与交互",
    "music": "音乐与社交",
    "system": "系统与工具"
  },
  "actions": {
    "open_page": {
      "label": "打开页面",
      "category": "navigation",
      "params": {
        "page": {
          "type": "enum",
          "required": true,
          "options": {
            "home": "首页",
            "fm": "FM 电台",
            "roam": "随听空间",
            "discover": "发现页面",
            "mine": "我的",
            "library": "我的音乐",
            "search": "搜索",
            "player": "播放页面",
            "announcements": "系统公告",
            "notifications": "站内通知",
            "contact_author": "联系作者",
            "profile": "个人资料",
            "edit_profile": "编辑个人资料",
            "login": "登录",
            "register": "账号注册",
            "reset_password": "找回密码",
            "feedback": "意见反馈",
            "about": "关于",
            "checkin": "签到",
            "faq": "问答",
            "listening_footprint": "听歌足迹",
            "lan_link": "内网组播",
            "concept_vip": "概念会员",
            "cloud_music": "音乐空间",
            "playlist_square": "歌单广场",
            "playlist_explore": "歌单分类广场",
            "recommend_playlists": "推荐歌单",
            "recommend_songs": "每日推荐歌曲",
            "personal_cloud": "个人云盘",
            "downloads": "下载管理",
            "local_music": "本地音乐",
            "favorites": "我的收藏",
            "favorite_playlists": "收藏歌单",
            "favorite_artists": "收藏歌手",
            "kg_account": "KG 账号空间",
            "wy_account": "WY 账号空间",
            "playlist_management": "歌单管理",
            "local_playlist_management": "本地歌单管理",
            "favorites_management": "收藏歌曲管理",
            "third_party_playlist_import": "三方歌单导入",
            "cloud_music_submission": "云盘投稿",
            "credential_contribution": "萤火计划",
            "redemption": "兑换码中心",
            "feedback_history": "反馈历史",
            "cached_songs": "已缓存歌曲",
            "local_media_match": "本地批量词图匹配",
            "local_music_scan": "本地音乐导入扫描",
            "labs_settings": "实验室",
            "custom_source": "自定义音源",
            "audio_analysis": "音频分析实验室",
            "nfc_center": "NFC 音乐贴纸",
            "diagnostics_settings": "诊断与日志",
            "log_center": "日志中心",
            "dev_debug": "开发者调试",
            "settings": "设置",
            "account_settings": "个人账号设置",
            "playback_settings": "播放设置",
            "download_settings": "下载设置",
            "appearance_settings": "外观设置",
            "player_settings": "播放器设置",
            "lyric_settings": "歌词设置",
            "lyric_color_presets": "歌词颜色预设",
            "desktop_lyric_settings": "桌面歌词设置",
            "playerbar_lyric_settings": "底栏歌词设置",
            "status_bar_lyric": "状态栏歌词",
            "bluetooth_lyric": "车载蓝牙歌词",
            "bluetooth_lyric_devices": "蓝牙歌词设备",
            "player_theme": "播放器主题",
            "audio_effects": "音效设置",
            "basic_audio_effects": "基础调音",
            "advanced_audio_effects": "高级调音",
            "audio_effect_peq": "参数均衡器 PEQ",
            "audio_effect_tone": "音色增强",
            "audio_effect_spatial": "空间音效",
            "audio_effect_reverb": "环境混响",
            "audio_effect_output": "输出与保护",
            "audio_effect_presets": "音效预设管理",
            "shortcut_settings": "快捷键设置",
            "cache_management": "存储与缓存",
            "data_management": "数据管理",
            "favorites_sync": "数据同步",
            "third_party_accounts": "第三方账号",
            "permission_settings": "权限查看"
          },
          "label": "页面",
          "placeholder": "请选择页面"
        },
        "tab": {
          "type": "enum",
          "required": false,
          "options": {
            "recommend": "推荐",
            "fm": "FM 电台",
            "kg": "酷狗",
            "wy": "网易云",
            "qq": "QQ 音乐",
            "roam": "随听",
            "radio": "电台",
            "rank": "榜单",
            "cloud": "云盘",
            "playlist_square": "歌单广场",
            "feed": "发现",
            "checkin": "签到",
            "faq": "问答",
            "local": "本地音乐",
            "playlist": "歌单",
            "download": "下载管理",
            "account": "账号",
            "overview": "我的概览",
            "custom_playlists": "自建歌单",
            "favorite_playlists": "收藏歌单",
            "leaderboard": "贡献榜",
            "mine": "我的投稿",
            "rewards": "奖励明细",
            "submit": "我要投稿",
            "history": "投稿记录",
            "refreshed": "焕新主题",
            "classic": "经典主题",
            "custom": "自定义主题"
          },
          "label": "子标签页",
          "placeholder": "可选，默认打开页面首标签"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true,
      "optionGroups": {
        "page": {
          "核心导航": [
            "home",
            "discover",
            "mine",
            "library",
            "search",
            "player",
            "announcements",
            "notifications",
            "contact_author",
            "profile",
            "edit_profile",
            "login",
            "register",
            "reset_password",
            "feedback",
            "about"
          ],
          "音乐与发现": [
            "checkin",
            "faq",
            "listening_footprint",
            "lan_link",
            "concept_vip",
            "cloud_music",
            "playlist_square",
            "playlist_explore",
            "recommend_playlists",
            "recommend_songs",
            "personal_cloud",
            "downloads",
            "local_music",
            "favorites",
            "favorite_playlists",
            "favorite_artists",
            "kg_account",
            "wy_account",
            "fm",
            "roam"
          ],
          "管理与工具": [
            "playlist_management",
            "local_playlist_management",
            "favorites_management",
            "third_party_playlist_import",
            "cloud_music_submission",
            "credential_contribution",
            "redemption",
            "feedback_history",
            "cached_songs",
            "local_media_match",
            "local_music_scan"
          ],
          "实验室与诊断": [
            "labs_settings",
            "custom_source",
            "audio_analysis",
            "nfc_center",
            "diagnostics_settings",
            "log_center",
            "dev_debug"
          ],
          "设置中心": [
            "settings",
            "account_settings",
            "playback_settings",
            "download_settings",
            "appearance_settings",
            "player_settings",
            "lyric_settings",
            "lyric_color_presets",
            "desktop_lyric_settings",
            "playerbar_lyric_settings",
            "status_bar_lyric",
            "bluetooth_lyric",
            "bluetooth_lyric_devices",
            "player_theme",
            "audio_effects",
            "basic_audio_effects",
            "advanced_audio_effects",
            "audio_effect_peq",
            "audio_effect_tone",
            "audio_effect_spatial",
            "audio_effect_reverb",
            "audio_effect_output",
            "audio_effect_presets",
            "shortcut_settings",
            "cache_management",
            "data_management",
            "favorites_sync",
            "third_party_accounts",
            "permission_settings"
          ]
        }
      },
      "optionPlatforms": {
        "page": {
          "register": [
            "android"
          ],
          "reset_password": [
            "android"
          ],
          "permission_settings": [
            "android"
          ],
          "status_bar_lyric": [
            "android"
          ],
          "bluetooth_lyric": [
            "android"
          ],
          "bluetooth_lyric_devices": [
            "android"
          ],
          "nfc_center": [
            "android"
          ],
          "fm": [
            "android"
          ],
          "roam": [
            "android"
          ],
          "shortcut_settings": [
            "desktop"
          ],
          "desktop_lyric_settings": [
            "desktop"
          ],
          "playerbar_lyric_settings": [
            "desktop"
          ]
        }
      },
      "paramConstraints": [
        {
          "param": "tab",
          "dependsOn": "page",
          "allowedValues": {
            "home": [
              "recommend",
              "cloud",
              "playlist_square",
              "fm"
            ],
            "fm": [
              "kg",
              "wy",
              "qq"
            ],
            "roam": [
              "roam",
              "radio",
              "rank"
            ],
            "discover": [
              "feed",
              "checkin",
              "faq"
            ],
            "mine": [
              "local",
              "playlist",
              "download",
              "cloud",
              "account",
              "overview",
              "custom_playlists",
              "favorite_playlists"
            ],
            "local_music": [
              "local",
              "cloud"
            ],
            "credential_contribution": [
              "leaderboard",
              "mine",
              "rewards"
            ],
            "cloud_music_submission": [
              "submit",
              "history"
            ],
            "player_theme": [
              "refreshed",
              "classic",
              "custom"
            ]
          },
          "valuePlatforms": {
            "home": {
              "fm": [
                "android"
              ]
            },
            "mine": {
              "local": [
                "desktop"
              ],
              "download": [
                "desktop"
              ],
              "cloud": [
                "desktop"
              ],
              "account": [
                "desktop"
              ],
              "overview": [
                "android"
              ],
              "custom_playlists": [
                "android"
              ],
              "favorite_playlists": [
                "android"
              ]
            },
            "player_theme": {
              "custom": [
                "android"
              ]
            }
          }
        }
      ]
    },
    "open_setting": {
      "label": "打开设置项",
      "category": "navigation",
      "params": {
        "section": {
          "type": "enum",
          "required": true,
          "options": {
            "playback": "播放设置",
            "download": "下载设置",
            "appearance": "外观设置",
            "player": "播放器设置",
            "lyric": "歌词设置",
            "storage": "存储与缓存",
            "data": "数据与同步",
            "diagnostics": "诊断与实验室"
          },
          "label": "设置分组",
          "placeholder": "请选择设置分组"
        },
        "item": {
          "type": "enum",
          "required": true,
          "options": {
            "auto_next_no_source": "无源自动下一曲",
            "keep_screen_on": "保持屏幕常亮",
            "audio_coexistence": "音频焦点与共存",
            "auto_switch_list": "自动切换播放列表",
            "playback_quality_kg": "酷狗播放音质",
            "playback_quality_wy": "网易云播放音质",
            "source_policy": "自动换源策略",
            "tuning": "变速变调",
            "download_location": "下载目录",
            "file_naming_rule": "文件命名规则",
            "download_lyrics": "同时下载歌词",
            "write_cover": "写入音频封面",
            "write_tags": "写入音频标签",
            "write_lyrics": "写入内嵌歌词",
            "folder_access": "目录访问权限",
            "storage_mode": "下载存储模式",
            "download_quality_kg": "酷狗下载音质",
            "download_quality_wy": "网易云下载音质",
            "download_concurrency": "同时下载任务数",
            "local_mode_priority": "本地模式优先",
            "screen_orientation": "屏幕方向",
            "theme_mode": "深浅色主题",
            "bottom_nav_style": "底部导航栏样式",
            "landscape_nav_position": "横屏导航栏位置",
            "landscape_immersive_fullscreen": "横屏沉浸式全屏",
            "splash_color_scheme": "启动页配色",
            "header_frosted_glass": "顶栏磨砂",
            "bottom_nav_frosted_glass": "底栏效果",
            "bottom_nav_liquid_sensor_highlight": "液态高光跟随设备方向",
            "header_edge_feather": "边缘羽化",
            "header_feather_height": "边缘羽化高度",
            "app_background": "应用背景与壁纸",
            "low_power": "低能耗模式",
            "logo_animation": "品牌 Logo 动画",
            "perf_panel": "渲染性能监控面板",
            "player_interface_style": "播放页风格",
            "player_appearance": "播放页外观",
            "dynamic_background_settings": "动态背景设置",
            "player_cover_linkage": "封面联动转场",
            "mini_player_backdrop": "迷你播放器底盘",
            "mini_player_water_tint": "气泡水色调",
            "mini_player_water_advanced": "气泡水高级设置",
            "lyric_style": "歌词样式",
            "lyric_colors": "歌词配色预设",
            "status_bar_lyric": "状态栏歌词",
            "bluetooth_lyric": "车载蓝牙歌词",
            "desktop_lyric": "桌面悬浮歌词",
            "playerbar_lyric": "底栏歌词",
            "song_cache": "歌曲媒体缓存",
            "request_cache": "公共请求缓存",
            "local_media_scan": "本地音乐扫描",
            "lyric_cache": "歌词缓存",
            "downloaded_storage": "已下载存储空间",
            "account_sync": "账号与收藏同步",
            "backup_restore": "本地备份与恢复",
            "third_party_accounts": "第三方音乐账号",
            "kl_accounts": "KL 多账号管理",
            "custom_source": "自定义音源",
            "audio_analysis": "音频分析",
            "log_center": "诊断日志中心",
            "fault_report": "立即故障上报",
            "nfc_center": "NFC 音乐贴纸",
            "shortcuts": "全局快捷键"
          },
          "label": "具体设置项",
          "placeholder": "请选择设置项"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true,
      "paramConstraints": [
        {
          "param": "item",
          "dependsOn": "section",
          "allowedValues": {
            "playback": [
              "auto_next_no_source",
              "keep_screen_on",
              "audio_coexistence",
              "auto_switch_list",
              "playback_quality_kg",
              "playback_quality_wy",
              "source_policy",
              "tuning"
            ],
            "download": [
              "download_location",
              "file_naming_rule",
              "download_lyrics",
              "write_cover",
              "write_tags",
              "write_lyrics",
              "folder_access",
              "storage_mode",
              "download_quality_kg",
              "download_quality_wy",
              "download_concurrency"
            ],
            "appearance": [
              "local_mode_priority",
              "screen_orientation",
              "theme_mode",
              "bottom_nav_style",
              "landscape_nav_position",
              "landscape_immersive_fullscreen",
              "splash_color_scheme",
              "header_frosted_glass",
              "bottom_nav_frosted_glass",
              "bottom_nav_liquid_sensor_highlight",
              "header_edge_feather",
              "header_feather_height",
              "app_background",
              "low_power",
              "logo_animation",
              "perf_panel"
            ],
            "player": [
              "player_interface_style",
              "player_appearance",
              "dynamic_background_settings",
              "player_cover_linkage",
              "mini_player_backdrop",
              "mini_player_water_tint",
              "mini_player_water_advanced"
            ],
            "lyric": [
              "lyric_style",
              "lyric_colors",
              "status_bar_lyric",
              "bluetooth_lyric",
              "desktop_lyric",
              "playerbar_lyric"
            ],
            "storage": [
              "song_cache",
              "request_cache",
              "local_media_scan",
              "lyric_cache",
              "downloaded_storage"
            ],
            "data": [
              "account_sync",
              "backup_restore",
              "third_party_accounts",
              "kl_accounts"
            ],
            "diagnostics": [
              "custom_source",
              "audio_analysis",
              "log_center",
              "fault_report",
              "nfc_center",
              "shortcuts"
            ]
          },
          "valuePlatforms": {
            "playback": {
              "keep_screen_on": [
                "android"
              ],
              "audio_coexistence": [
                "android"
              ],
              "auto_switch_list": [
                "android"
              ],
              "playback_quality_kg": [
                "android"
              ],
              "playback_quality_wy": [
                "android"
              ],
              "source_policy": [
                "desktop"
              ],
              "tuning": [
                "desktop"
              ]
            },
            "download": {
              "folder_access": [
                "android"
              ],
              "storage_mode": [
                "android"
              ],
              "download_quality_kg": [
                "android"
              ],
              "download_quality_wy": [
                "android"
              ],
              "download_concurrency": [
                "desktop"
              ]
            },
            "appearance": {
              "local_mode_priority": [
                "android"
              ],
              "screen_orientation": [
                "android"
              ],
              "bottom_nav_style": [
                "android"
              ],
              "landscape_nav_position": [
                "android"
              ],
              "landscape_immersive_fullscreen": [
                "android"
              ],
              "splash_color_scheme": [
                "android"
              ],
              "header_frosted_glass": [
                "android"
              ],
              "bottom_nav_frosted_glass": [
                "android"
              ],
              "bottom_nav_liquid_sensor_highlight": [
                "android"
              ],
              "header_edge_feather": [
                "android"
              ],
              "header_feather_height": [
                "android"
              ],
              "app_background": [
                "desktop"
              ],
              "low_power": [
                "desktop"
              ],
              "logo_animation": [
                "desktop"
              ],
              "perf_panel": [
                "desktop"
              ]
            },
            "player": {
              "player_interface_style": [
                "android"
              ],
              "player_cover_linkage": [],
              "mini_player_backdrop": [
                "android"
              ],
              "mini_player_water_tint": [
                "android"
              ],
              "mini_player_water_advanced": [
                "android"
              ]
            },
            "lyric": {
              "status_bar_lyric": [
                "android"
              ],
              "bluetooth_lyric": [
                "android"
              ],
              "desktop_lyric": [
                "desktop"
              ],
              "playerbar_lyric": [
                "desktop"
              ]
            },
            "storage": {
              "lyric_cache": [
                "android"
              ],
              "downloaded_storage": [
                "android"
              ]
            },
            "data": {
              "third_party_accounts": [
                "desktop"
              ],
              "kl_accounts": [
                "desktop"
              ]
            },
            "diagnostics": {
              "fault_report": [
                "android"
              ],
              "nfc_center": [
                "android"
              ],
              "shortcuts": [
                "desktop"
              ]
            }
          }
        }
      ]
    },
    "open_faq": {
      "label": "打开问答详情",
      "category": "navigation",
      "params": {
        "id": {
          "type": "string",
          "required": true,
          "max": 64,
          "pattern": "^[A-Za-z0-9_-]{1,64}$",
          "label": "问答编号",
          "placeholder": "请输入问答编号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "open_dialog": {
      "label": "打开弹窗",
      "category": "dialog",
      "params": {
        "dialog": {
          "type": "enum",
          "required": true,
          "options": {
            "play_queue": "播放队列",
            "sleep_timer": "定时关闭",
            "theme": "主题",
            "lyric_style": "歌词样式",
            "dynamic_background_settings": "动态背景设置",
            "mini_player_water_settings": "气泡水高级设置",
            "listen_together": "一起听",
            "link_import": "链接导入",
            "redemption_history": "兑换记录",
            "checkin_history": "签到记录",
            "extra_quota_history": "永久额外配额记录",
            "my_questions": "我的提问",
            "ask_question": "我要提问",
            "feedback": "意见反馈"
          },
          "label": "弹窗",
          "placeholder": "请选择弹窗"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true,
      "optionGroups": {
        "dialog": {
          "播放与外观": [
            "play_queue",
            "sleep_timer",
            "theme",
            "lyric_style",
            "dynamic_background_settings",
            "mini_player_water_settings"
          ],
          "互动与记录": [
            "listen_together",
            "link_import",
            "redemption_history",
            "checkin_history",
            "extra_quota_history"
          ],
          "问答与反馈": [
            "my_questions",
            "ask_question",
            "feedback"
          ]
        }
      },
      "optionPlatforms": {
        "dialog": {
          "mini_player_water_settings": [
            "android"
          ]
        }
      }
    },
    "open_url": {
      "label": "打开网页",
      "category": "content",
      "params": {
        "mode": {
          "type": "enum",
          "required": true,
          "options": {
            "header": "带顶栏",
            "no_header": "无顶栏",
            "browser": "浏览器"
          },
          "label": "打开方式",
          "placeholder": "请选择打开方式"
        },
        "url": {
          "type": "web_url",
          "required": true,
          "max": 2048,
          "label": "网页地址",
          "placeholder": "请输入 HTTP 或 HTTPS 网页地址"
        },
        "title": {
          "type": "string",
          "required": false,
          "max": 100,
          "label": "标题",
          "placeholder": "请输入标题"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "copy_text": {
      "label": "复制文本",
      "category": "content",
      "params": {
        "text": {
          "type": "string",
          "required": true,
          "max": 10000,
          "label": "文本",
          "placeholder": "请输入文本"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "show_message": {
      "label": "显示消息",
      "category": "content",
      "params": {
        "type": {
          "type": "enum",
          "required": true,
          "options": {
            "success": "成功",
            "error": "错误",
            "warning": "警告",
            "info": "信息"
          },
          "label": "类型",
          "placeholder": "请选择类型"
        },
        "text": {
          "type": "string",
          "required": true,
          "max": 1000,
          "label": "文本",
          "placeholder": "请输入文本"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "open_login": {
      "label": "登录",
      "category": "system",
      "params": {},
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "share_app": {
      "label": "分享 App",
      "category": "system",
      "params": {},
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "check_update": {
      "label": "检查更新",
      "category": "system",
      "params": {},
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "scan": {
      "label": "扫码",
      "category": "system",
      "params": {},
      "platforms": [
        "android"
      ],
      "requiresUserGesture": true
    },
    "search": {
      "label": "搜索歌曲",
      "category": "music",
      "params": {
        "keyword": {
          "type": "string",
          "required": true,
          "max": 300,
          "label": "搜索关键词",
          "placeholder": "请输入搜索关键词"
        },
        "source": {
          "type": "enum",
          "required": false,
          "options": {
            "kg": "酷狗音乐",
            "kg-lite": "酷狗概念版",
            "wy": "网易云音乐",
            "kw": "酷我音乐",
            "qq": "QQ 音乐",
            "soda": "汽水音乐",
            "migu": "咪咕音乐",
            "qianqian": "千千音乐",
            "fivesing": "5sing 原创音乐",
            "bilibili": "哔哩哔哩",
            "apple": "Apple Music（苹果音乐）",
            "jamendo": "Jamendo 音乐",
            "joox": "JOOX 音乐"
          },
          "label": "音源",
          "placeholder": "默认使用当前可用音源"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "open_playlist": {
      "label": "打开歌单",
      "category": "music",
      "params": {
        "source": {
          "type": "enum",
          "required": true,
          "options": {
            "kg": "酷狗音乐",
            "wy": "网易云音乐",
            "kw": "酷我音乐",
            "qq": "QQ 音乐",
            "soda": "汽水音乐",
            "migu": "咪咕音乐",
            "qianqian": "千千音乐",
            "fivesing": "5sing 原创音乐",
            "bilibili": "哔哩哔哩",
            "apple": "Apple Music（苹果音乐）",
            "jamendo": "Jamendo 音乐",
            "joox": "JOOX 音乐"
          },
          "label": "音源",
          "placeholder": "请选择音源"
        },
        "id": {
          "type": "string",
          "required": true,
          "max": 512,
          "label": "歌单编号",
          "placeholder": "请输入歌单编号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "playback_control": {
      "label": "播放控制",
      "category": "music",
      "params": {
        "command": {
          "type": "enum",
          "required": true,
          "options": {
            "play": "播放",
            "pause": "暂停",
            "toggle": "切换播放 / 暂停",
            "next": "下一首",
            "previous": "上一首"
          },
          "label": "播放操作",
          "placeholder": "请选择播放操作"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "join_room": {
      "label": "加入一起听",
      "category": "music",
      "params": {
        "room_id": {
          "type": "string",
          "required": true,
          "max": 128,
          "pattern": "^[0-9]{4,8}$",
          "label": "房间号",
          "placeholder": "请输入房间号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "open_share": {
      "label": "打开分享",
      "category": "music",
      "params": {
        "uuid": {
          "type": "string",
          "required": true,
          "max": 128,
          "pattern": "^[0-9a-fA-F-]{32,40}$",
          "label": "分享编号",
          "placeholder": "请输入分享编号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "appeal_20028": {
      "label": "萤火计划凭据申诉恢复",
      "category": "system",
      "params": {
        "credentialId": {
          "type": "string",
          "required": true,
          "max": 64,
          "pattern": "^[A-Za-z0-9_-]{1,64}$",
          "label": "凭据编号",
          "placeholder": "请输入凭据编号"
        },
        "notificationId": {
          "type": "string",
          "required": false,
          "max": 64,
          "pattern": "^[A-Za-z0-9_-]{1,64}$",
          "label": "通知编号",
          "placeholder": "请输入通知编号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "set_theme": {
      "label": "切换主题",
      "category": "system",
      "params": {
        "theme": {
          "type": "enum",
          "required": true,
          "options": {
            "light": "浅色",
            "dark": "深色",
            "system": "跟随系统"
          },
          "label": "主题模式",
          "placeholder": "请选择主题模式"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    }
  },
  "errors": [
    "INVALID_PROTOCOL",
    "UNKNOWN_ACTION",
    "INVALID_PARAMS",
    "UNSUPPORTED_PLATFORM",
    "UNTRUSTED_SOURCE",
    "LOGIN_REQUIRED",
    "PERMISSION_DENIED",
    "CONTEXT_UNAVAILABLE",
    "USER_CANCELLED",
    "EXECUTION_FAILED",
    "BUSY",
    "TIMEOUT",
    "HOST_UNAVAILABLE"
  ]
} as const;
export type Operation = keyof typeof schema.actions;
export type Category = keyof typeof schema.categories;
export type Platform = "android" | "desktop";
export type ErrorCode = typeof schema.errors[number];
export type ActionResult = {success:true;code:"SUCCESS"} | {success:false;code:ErrorCode;message:string};
type Param = {label:string;placeholder:string;type:"string"|"enum"|"web_url";required:boolean;max?:number;pattern?:string;options?:Readonly<Record<string,string>>};
export type ParamConstraint = {
  param:string;
  dependsOn:string;
  allowedValues:Readonly<Record<string,readonly string[]>>;
  valuePlatforms?:Readonly<Record<string,Readonly<Record<string,readonly Platform[]>>>>;
};
type Definition = {
  label:string;
  category:Category;
  params:Readonly<Record<string,Param>>;
  platforms:readonly Platform[];
  requiresUserGesture:boolean;
  optionGroups?:Readonly<Record<string,Readonly<Record<string,readonly string[]>>>>;
  optionPlatforms?:Readonly<Record<string,Readonly<Record<string,readonly Platform[]>>>>;
  paramConstraints?:readonly ParamConstraint[];
};
type Params<O extends Operation> = typeof schema.actions[O]["params"];
type Value<P> = P extends {options:infer T} ? keyof T & string : string;
export type ActionParams<O extends Operation> = { [K in keyof Params<O> as Params<O>[K] extends {required:true}?K:never]:Value<Params<O>[K]> } & { [K in keyof Params<O> as Params<O>[K] extends {required:false}?K:never]?:Value<Params<O>[K]> };
export type Action = { [O in Operation]: {operation:O;params:ActionParams<O>} }[Operation];
export type ActionBinding = {default:string;overrides?:Partial<Record<Platform,string>>};
export class ProtocolError extends Error {
  readonly code:ErrorCode;
  constructor(code:ErrorCode,message:string){super(message);this.code=code;}
}
function fail(code:ErrorCode,message:string):never {throw new ProtocolError(code,message);}
const own=(obj:object,key:string)=>Object.prototype.hasOwnProperty.call(obj,key);
const record=(x:unknown):x is Record<string,unknown>=>!!x&&typeof x==="object"&&!Array.isArray(x);
export const isOperation=(x:string):x is Operation=>own(schema.actions,x);
export function definition(operation:Operation):Definition{return schema.actions[operation] as Definition;}
/** Human-readable summary; wire keys and enum values remain unchanged. */
export function describeAction(action:Action):string{
  const def=definition(action.operation);
  const details=Object.entries(action.params).map(([key,value])=>{
    const p=def.params[key];return p.label+"："+(p.options?.[value]??value);
  });
  return [def.label,...details].join(" · ");
}
function encode(s:string):string{return encodeURIComponent(s).replace(/[!'()*]/g,c=>"%"+c.charCodeAt(0).toString(16).toUpperCase());}
function decode(s:string):string{try{return decodeURIComponent(s);}catch{return fail("INVALID_PROTOCOL","协议编码无效");}}
function checkSize(s:string){if(new TextEncoder().encode(s).length>schema.maxBytes)fail("INVALID_PROTOCOL","协议长度超过限制");}
function validUrl(value:string):boolean{
  if(!/^https?:\/\/[^/?#]+/i.test(value)||/[\\\u0000-\u0020\u007f]/.test(value))return false;
  try{const u=new URL(value);return (u.protocol==="https:"||u.protocol==="http:")&&!!u.hostname&&!u.username&&!u.password&&!/^https?:\/\/[^/?#]*@/i.test(value);}catch{return false;}
}
function validate(operation:Operation,params:Record<string,unknown>):void{
  const def=definition(operation);
  const defs=def.params;
  for(const key of Object.keys(params)){
    if(!own(defs,key))fail("INVALID_PARAMS","存在未知参数");
    const value=params[key], pDef=defs[key];
    if(typeof value!=="string"||(!value.trim()&&pDef.required))fail("INVALID_PARAMS","请正确填写「"+pDef.label+"」");
    if(pDef.max!==undefined&&Array.from(value).length>pDef.max)fail("INVALID_PARAMS","「"+pDef.label+"」不能超过 "+pDef.max+" 个字符");
    try{encode(value);}catch{fail("INVALID_PARAMS","「"+pDef.label+"」包含无效字符");}
    if(pDef.pattern&&!new RegExp(pDef.pattern).test(value))fail("INVALID_PARAMS","「"+pDef.label+"」格式无效");
    if(pDef.type==="enum"&&(!pDef.options||!own(pDef.options,value)))fail("INVALID_PARAMS","请选择有效的「"+pDef.label+"」");
    if(pDef.type==="web_url"&&!validUrl(value))fail("INVALID_PARAMS","请输入有效的 HTTP 或 HTTPS 网页地址");
  }
  for(const [key,pDef] of Object.entries(defs))if(pDef.required&&!own(params,key))fail("INVALID_PARAMS","请填写「"+pDef.label+"」");
  for(const c of def.paramConstraints??[]){
    const val=params[c.param];
    if(typeof val!=="string"||!val)continue;
    const parentVal=params[c.dependsOn];
    const allowed=typeof parentVal==="string"&&own(c.allowedValues,parentVal)?c.allowedValues[parentVal]:undefined;
    if(!allowed||!allowed.includes(val)){
      const pLabel=defs[c.param]?.label??c.param;
      const dLabel=defs[c.dependsOn]?.label??c.dependsOn;
      fail("INVALID_PARAMS","当前「"+dLabel+"」不支持所选「"+pLabel+"」");
    }
  }
}
export function parseAction(uri:string):Action{
  if(typeof uri!=="string")fail("INVALID_PROTOCOL","动作协议必须为字符串");
  checkSize(uri);
  const match=/^pm:\/\/action\/([a-z][a-z0-9_]*)(?:\?([^#]+))?$/.exec(uri);
  if(!match||match[0]!==uri||/[\s\u0000-\u001f\u007f]/.test(uri))fail("INVALID_PROTOCOL","动作协议格式无效");
  const operation=match[1];
  if(!isOperation(operation))fail("UNKNOWN_ACTION","未知动作");
  const params:Record<string,string>=Object.create(null);
  if(match[2])for(const part of match[2].split("&")){
    const idx=part.indexOf("=");
    if(idx<1)fail("INVALID_PROTOCOL","动作参数无效");
    const key=part.slice(0,idx);
    if(!/^[a-z][A-Za-z0-9_]*$/.test(key)||own(params,key))fail("INVALID_PARAMS","动作参数无效或重复");
    const raw=part.slice(idx+1);
    if(!/^(?:[A-Za-z0-9._~-]|%[0-9A-Fa-f]{2})*$/.test(raw))fail("INVALID_PROTOCOL","动作参数未正确编码");
    params[key]=decode(raw);
  }
  validate(operation,params);
  return {operation,params} as Action;
}
export function buildAction<O extends Operation>(operation:O,params:ActionParams<O>):string{
  if(!isOperation(operation))fail("UNKNOWN_ACTION","未知动作");
  if(!record(params))fail("INVALID_PARAMS","动作参数必须为对象");
  validate(operation,params);
  const query=Object.keys(definition(operation).params).filter(k=>own(params,k)&&typeof (params as Record<string,unknown>)[k]==="string"&&(params as Record<string,string>)[k]!=="").map(k=>k+"="+encode((params as Record<string,string>)[k])).join("&");
  const uri="pm://action/"+operation+(query?"?"+query:"");
  checkSize(uri);return uri;
}
export function optionSupportedPlatforms(operation:Operation,param:string,value:string,params?:Record<string,string>):readonly Platform[]{
  const def=definition(operation);
  let supported:readonly Platform[]=def.platforms;
  const choices=def.optionPlatforms?.[param];
  if(choices&&own(choices,value))supported=supported.filter(p=>choices[value].includes(p));
  if(params){
    for(const c of def.paramConstraints??[]){
      if(c.param!==param)continue;
      const parentVal=params[c.dependsOn];
      const byParent=parentVal&&c.valuePlatforms&&own(c.valuePlatforms,parentVal)?c.valuePlatforms[parentVal]:undefined;
      if(byParent&&own(byParent,value))supported=supported.filter(p=>byParent[value].includes(p));
    }
  }
  return supported;
}
export function allowedParamValues(operation:Operation,param:string,params:Record<string,string>,platform?:Platform):string[]{
  const def=definition(operation);
  const pDef=def.params[param];
  if(!pDef?.options)return [];
  let candidates=Object.keys(pDef.options);
  for(const c of def.paramConstraints??[]){
    if(c.param!==param)continue;
    const parentVal=params[c.dependsOn];
    const allowed=parentVal&&own(c.allowedValues,parentVal)?c.allowedValues[parentVal]:[];
    candidates=candidates.filter(v=>allowed.includes(v));
  }
  if(platform)candidates=candidates.filter(v=>optionSupportedPlatforms(operation,param,v,params).includes(platform));
  return candidates;
}
export function supportsPlatform(action:Action,platform:Platform):boolean{
  const def=definition(action.operation);
  if(!def.platforms.includes(platform))return false;
  const pRecord=action.params as Record<string,string>;
  for(const [key,value] of Object.entries(pRecord)){
    if(typeof value!=="string")continue;
    if(!optionSupportedPlatforms(action.operation,key,value,pRecord).includes(platform))return false;
  }
  return true;
}
export function parseBinding(value:unknown):ActionBinding{
  if(!record(value)||Object.keys(value).some(k=>k!=="default"&&k!=="overrides")||typeof value.default!=="string")fail("INVALID_PARAMS","动作配置格式无效");
  const base=parseAction(value.default);
  const out:ActionBinding={default:value.default};
  if(value.overrides!==undefined){
    if(!record(value.overrides))fail("INVALID_PARAMS","平台独立动作配置无效");
    out.overrides={};
    for(const [platform,uri] of Object.entries(value.overrides)){
      if((platform!=="android"&&platform!=="desktop")||typeof uri!=="string")fail("INVALID_PARAMS","平台独立动作格式无效");
      if(!supportsPlatform(parseAction(uri),platform))fail("UNSUPPORTED_PLATFORM","当前平台不支持该独立动作");
      out.overrides[platform]=uri;
    }
  }
  if(!(["android","desktop"] as const).some(p=>supportsPlatform(base,p)))fail("UNSUPPORTED_PLATFORM","默认动作没有可用平台");
  return out;
}
export function selectAction(binding:ActionBinding,platform:Platform):string{return binding.overrides?.[platform]??binding.default;}
export type Handler=(action:Action)=>void|ActionResult|Promise<void|ActionResult>;
export class ActionDispatcher {
  private readonly handlers=new Map<Operation,Handler>();
  private readonly platform:Platform;
  constructor(platform:Platform){this.platform=platform;}
  register(operation:Operation,handler:Handler):void{
    if(this.handlers.has(operation))throw new Error("Duplicate action handler: "+operation);
    this.handlers.set(operation,handler);
  }
  supports(uri:string):boolean{try{const a=parseAction(uri);return supportsPlatform(a,this.platform)&&this.handlers.has(a.operation);}catch{return false;}}
  async execute(uri:string):Promise<ActionResult>{
    try{const a=parseAction(uri);const handler=this.handlers.get(a.operation);
      if(!supportsPlatform(a,this.platform)||!handler)fail("UNSUPPORTED_PLATFORM","当前平台不支持该动作");
      return (await handler(a))??{success:true,code:"SUCCESS"};
    }catch(err){return err instanceof ProtocolError?{success:false,code:err.code,message:err.message}:{success:false,code:"EXECUTION_FAILED",message:"动作执行失败"};}
  }
}
