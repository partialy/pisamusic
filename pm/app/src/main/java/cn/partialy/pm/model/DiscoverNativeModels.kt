package cn.partialy.pm.model

import cn.partialy.pm.action.PmActionBinding

object DiscoverModuleIds {
    const val NOTICE_STRIP = "notice_strip"
    const val ADMIN_BANNER = "admin_banner"
    const val FIREFLY_TOP3 = "firefly_top3"
    const val LISTENING_DIGEST = "listening_digest"
    const val LISTEN_TOGETHER = "listen_together"
    const val SERVICE_GRID = "service_grid"
    const val HOT_KEYWORDS = "hot_keywords"
    const val NEW_SONGS = "new_songs"
    const val FAQ_QUICK = "faq_quick"

    private const val LEGACY_CHECKIN_QUOTA = "checkin_quota"

    val ALL: List<String> = listOf(
        NOTICE_STRIP,
        ADMIN_BANNER,
        FIREFLY_TOP3,
        LISTENING_DIGEST,
        LISTEN_TOGETHER,
        SERVICE_GRID,
        HOT_KEYWORDS,
        NEW_SONGS,
        FAQ_QUICK,
    )

    internal fun isLegacyCheckin(id: String): Boolean = id == LEGACY_CHECKIN_QUOTA
}

data class DiscoverNativeModuleDto(
    val id: String = "",
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
)

data class DiscoverNoticeDto(
    val id: String = "",
    val sourceAnnouncementId: String? = null,
    val badge: String = "公告",
    val tone: String = "brand",
    val title: String = "",
    val action: PmActionBinding? = null,
)

data class DiscoverBannerItemDto(
    val id: String = "",
    val capsule: String = "",
    val title: String = "",
    val subtitle: String = "",
    val bgType: String = "gradient",
    val bgGradient: String = "sky",
    val bgImageUrl: String = "",
    val bgImageFileId: String? = null,
    val thumbUrl: String = "",
    val thumbFileId: String? = null,
    val sortOrder: Int = 0,
    val action: PmActionBinding? = null,
)

data class DiscoverBannerConfigDto(
    val autoPlay: Boolean = true,
    val intervalMs: Int = 4000,
    val items: List<DiscoverBannerItemDto> = emptyList(),
)

data class DiscoverServiceEntryDto(
    val id: String = "",
    val title: String = "",
    val subtitle: String = "",
    val tone: String = "sky",
    val icon: String = "spark",
    val badgeRule: SidebarBadgeRuleDto = SidebarBadgeRuleDto(),
    val badgeVersion: Int = 1,
    val action: PmActionBinding? = null,
)

data class DiscoverFaqDto(
    val id: String = "",
    val sourceFaqId: String? = null,
    val question: String = "",
    val answer: String = "",
)

data class DiscoverNativeLayoutDto(
    val schemaVersion: Int = 1,
    val updatedAt: Long = 0L,
    val modules: List<DiscoverNativeModuleDto> = emptyList(),
    val notices: List<DiscoverNoticeDto> = emptyList(),
    val banner: DiscoverBannerConfigDto = DiscoverBannerConfigDto(),
    val serviceEntries: List<DiscoverServiceEntryDto> = emptyList(),
    val faqs: List<DiscoverFaqDto> = emptyList(),
    val faqMoreAction: PmActionBinding? = null,
) {
    /** 补齐缺失的白名单模块（置 enabled = false）并按 sortOrder 排序，过滤非法模块 ID。 */
    fun normalized(): DiscoverNativeLayoutDto {
        val allowed = DiscoverModuleIds.ALL.toSet()
        val seen = LinkedHashSet<String>()
        val result = ArrayList<DiscoverNativeModuleDto>(DiscoverModuleIds.ALL.size)
        var hadLegacyCheckin = false
        for (item in modules) {
            if (DiscoverModuleIds.isLegacyCheckin(item.id)) {
                hadLegacyCheckin = true
                continue
            }
            if (item.id in allowed && seen.add(item.id)) {
                result.add(item)
            }
        }
        val ordered = result.sortedBy { it.sortOrder }.toMutableList()
        for (id in DiscoverModuleIds.ALL) {
            if (seen.add(id)) {
                if (id == DiscoverModuleIds.FIREFLY_TOP3 && hadLegacyCheckin) {
                    val bannerIdx = ordered.indexOfFirst { it.id == DiscoverModuleIds.ADMIN_BANNER }
                    val insertAt = if (bannerIdx >= 0) bannerIdx + 1 else 0
                    ordered.add(insertAt, DiscoverNativeModuleDto(id = id, enabled = true, sortOrder = insertAt))
                } else {
                    ordered.add(DiscoverNativeModuleDto(id = id, enabled = false, sortOrder = ordered.size))
                }
            }
        }
        val sortedModules = ordered.mapIndexed { idx, mod -> mod.copy(sortOrder = idx) }
        val sortedBanners = banner.items
            .sortedBy { it.sortOrder }
            .mapIndexed { idx, item -> item.copy(sortOrder = idx) }
        return copy(
            modules = sortedModules,
            notices = notices.take(2),
            banner = banner.copy(
                intervalMs = banner.intervalMs.coerceIn(2000, 15000),
                items = sortedBanners,
            ),
            serviceEntries = serviceEntries.take(4),
            faqs = faqs.take(3),
        )
    }
}

object DiscoverNativeDefaults {
    fun createDefaultLayout(): DiscoverNativeLayoutDto = DiscoverNativeLayoutDto(
        schemaVersion = 1,
        updatedAt = 0L,
        modules = DiscoverModuleIds.ALL.mapIndexed { idx, id ->
            DiscoverNativeModuleDto(id = id, enabled = true, sortOrder = idx)
        },
        notices = listOf(
            DiscoverNoticeDto(
                id = "notice_default_1",
                badge = "公告",
                tone = "brand",
                title = "发现页原生升级完成，支持双端统一下发与快捷入口",
                action = PmActionBinding(default = "pm://action/open_page?page=announcements"),
            ),
        ),
        banner = DiscoverBannerConfigDto(
            autoPlay = true,
            intervalMs = 4000,
            items = listOf(
                DiscoverBannerItemDto(
                    id = "banner_default_1",
                    capsule = "全新发现页",
                    title = "多音源同步体验已升级",
                    subtitle = "支持签到配额、听歌足迹、一起听与热门新歌速递",
                    bgType = "gradient",
                    bgGradient = "sky",
                    sortOrder = 0,
                    action = PmActionBinding(default = "pm://action/open_page?page=announcements"),
                ),
            ),
        ),
        serviceEntries = listOf(
            DiscoverServiceEntryDto(
                id = "entry_downloads",
                title = "下载管理",
                subtitle = "查看离线歌曲与进度",
                tone = "emerald",
                icon = "download",
                action = PmActionBinding(default = "pm://action/open_page?page=downloads"),
            ),
            DiscoverServiceEntryDto(
                id = "entry_favorites",
                title = "我的收藏",
                subtitle = "云端同步红心歌曲",
                tone = "rose",
                icon = "star",
                action = PmActionBinding(default = "pm://action/open_page?page=favorites"),
            ),
            DiscoverServiceEntryDto(
                id = "entry_accounts",
                title = "第三方账号",
                subtitle = "管理音源授权状态",
                tone = "sky",
                icon = "spark",
                action = PmActionBinding(default = "pm://action/open_page?page=third_party_accounts"),
            ),
            DiscoverServiceEntryDto(
                id = "entry_contribution",
                title = "萤火计划",
                subtitle = "授权账号，参与贡献",
                tone = "emerald",
                icon = "spark",
                action = PmActionBinding(default = "pm://action/open_page?page=credential_contribution"),
            ),
            DiscoverServiceEntryDto(
                id = "entry_feedback",
                title = "反馈与建议",
                subtitle = "问题排查与官方回复",
                tone = "violet",
                icon = "chat",
                action = PmActionBinding(default = "pm://action/open_dialog?dialog=feedback"),
            ),
        ),
        faqs = listOf(
            DiscoverFaqDto(
                id = "faq_default_1",
                question = "为什么部分音源偶尔播放失败或降档？",
                answer = "在线音源受上游波动与版权策略影响，建议优先选择稳定音源或重试切换。",
            ),
            DiscoverFaqDto(
                id = "faq_default_2",
                question = "下载配额多久刷新？如何获取额外次数？",
                answer = "常规配额按北京时间自然周期自动复位，每日签到或兑换码可获得永久额外下载次数。",
            ),
            DiscoverFaqDto(
                id = "faq_default_3",
                question = "一起听支持手机端与桌面端互通吗？",
                answer = "支持 PM（Android）与 Yixi（桌面端）实时互通，创建房间后分享房号即可协同听歌。",
            ),
        ),
        faqMoreAction = null,
    )
}
