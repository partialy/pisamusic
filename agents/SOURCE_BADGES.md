# 客户端音源标签

歌曲列表、播放页、音源选择及三方账号统一按协议键识别音源。普通宽度显示完整缩写，紧凑窗口和窄抽屉显示短标。标签及音源选项使用字母或数字。历史中文标识仅用于识别，iOS 将 Android 曾用的千千短标映射为 `QI`，避免与 QQ 的 `Q` 冲突。酷我新搜索保留 `WN`，个人云盘保留 `KC`、`YC`，分别复用 KW、KG、WY 配色。公共云盘标 `C`，本地标 `L`。

配色根据 [Android 歌源标签绑定器](../pm/app/src/main/java/cn/partialy/pm/ui/widget/SongSourceTagBinder.kt) 和 [浅色资源](../pm/app/src/main/res/values/colors.xml)、[深色资源](../pm/app/src/main/res/values-night/colors.xml) 的实际覆盖值登记。表中各配色按边框、底色、文字排序，八位颜色值为 ARGB。禁用态沿用 Android 次要文字色，边框和底色 Alpha 分别为 120 / 255 和 16 / 255。

| 协议键 | 普通 | 紧凑 | 浅色列表 | 深色列表 | 播放页 |
| --- | --- | --- | --- | --- | --- |
| `kg` | `KG` | `K` | #409EFF / #ECF5FF / #409EFF | #66B1FF / #1A2F4A / #79BBFF | #79BBFF / #33409EFF / #A8D0FF |
| `wy` | `WY` | `Y` | #F56C6C / #FEF0F0 / #F56C6C | #F89898 / #3A2424 / #FAB6B6 | #FAB6B6 / #33F56C6C / #FFC8C8 |
| `qq` | `QQ` | `Q` | #78BB82 / #EAF7E9 / #2E713C | #81C48C / #233C2A / #ACE2AF | #81C48C / #3381C48C / #ACE2AF |
| `kw` | `KW` | `W` | #E6A23C / #FDF6EC / #E6A23C | #EEBE77 / #3A3020 / #F0C78A | #F0C78A / #33E6A23C / #FFD89E |
| `kg-lite` | `KL` | `KL` | #A855F7 / #F5ECFF / #9333EA | #C084FC / #2E1E44 / #D8B4FE | #C084FC / #33A855F7 / #E9D5FF |
| `soda` | `SD` | `S` | #63AC83 / #E5F4EB / #23714B | #79C596 / #23392D / #A8E8BC | #79C596 / #3379C596 / #A8E8BC |
| `migu` | `MG` | `M` | #DA868C / #FCECEE / #9C3D49 | #DF909A / #43292E / #FFC0C8 | #DF909A / #33DF909A / #FFC0C8 |
| `qianqian` | `QIAN` | `QI` | #749CCE / #EAF2FD / #295D9C | #8AB8F0 / #263A51 / #B8DAFF | #8AB8F0 / #338AB8F0 / #B8DAFF |
| `fivesing` | `5S` | `5` | #AC92CB / #F4ECFA / #69498E | #C5A5EB / #392B4C / #E1CCFF | #C5A5EB / #33C5A5EB / #E1CCFF |
| `bilibili` | `BL` | `B` | #DD85AE / #FDEDF5 / #A03367 | #DD85AE / #FDEDF5 / #A03367 | #F094BE / #33F094BE / #FFBBD8 |
| `apple` | `AP` | `A` | #DE717A / #FDEBED / #A9243B | #DE717A / #FDEBED / #A9243B | #F88393 / #33F88393 / #FFACB7 |
| `jamendo` | `JM` | `JM` | #7C6AC8 / #EFEBFA / #5942A2 | #7C6AC8 / #EFEBFA / #5942A2 | #AA98F1 / #33AA98F1 / #D5CAFF |
| `joox` | `JX` | `JX` | #159B72 / #E4F6EE / #087450 | #159B72 / #E4F6EE / #087450 | #4ACDA3 / #334ACDA3 / #91E9C8 |
| `cloud` | `C` | `C` | #14B8A6 / #F0FDFA / #0F766E | #5EEAD4 / #173A37 / #99F6E4 | #99F6E4 / #3342B8A5 / #CCFBF1 |
| `local` | `L` | `L` | #67C23A / #F0F9EB / #67C23A | #85CE61 / #243820 / #95D475 | #95D475 / #3367C23A / #B8E994 |
