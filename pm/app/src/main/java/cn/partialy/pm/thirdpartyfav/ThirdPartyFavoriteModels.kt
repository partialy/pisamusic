package cn.partialy.pm.thirdpartyfav

import androidx.annotation.StringRes
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType

/** 支持的三方红心收藏音源。 */
enum class ThirdPartyFavoriteSource(
    val wire: String,
    val songType: SongType,
    val badgeText: String,
    @StringRes val titleRes: Int,
    @StringRes val introRes: Int,
) {
    KG(
        wire = "kg",
        songType = SongType.KG,
        badgeText = "KG",
        titleRes = R.string.mine_third_party_fav_kg,
        introRes = R.string.third_party_fav_kg_intro,
    ),
    WY(
        wire = "wy",
        songType = SongType.WY,
        badgeText = "WY",
        titleRes = R.string.mine_third_party_fav_wy,
        introRes = R.string.third_party_fav_wy_intro,
    ),
    QQ(
        wire = "qq",
        songType = SongType.QQ,
        badgeText = "QQ",
        titleRes = R.string.mine_third_party_fav_qq,
        introRes = R.string.third_party_fav_qq_intro,
    ),
    ;

    fun batchPlaylistId(): String = "$BATCH_PREFIX$wire$BATCH_SUFFIX"

    companion object {
        private const val BATCH_PREFIX = "__pm_tp_fav_"
        private const val BATCH_SUFFIX = "__"

        fun fromWire(wire: String?): ThirdPartyFavoriteSource? {
            val normalized = wire?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wire == normalized }
        }

        fun fromBatchPlaylistId(id: String?): ThirdPartyFavoriteSource? {
            val raw = id?.trim().orEmpty()
            if (!raw.startsWith(BATCH_PREFIX) || !raw.endsWith(BATCH_SUFFIX)) return null
            val wire = raw.removePrefix(BATCH_PREFIX).removeSuffix(BATCH_SUFFIX)
            return fromWire(wire)
        }
    }
}

data class ThirdPartyFavoriteMeta(
    val cacheScope: String,
    val source: ThirdPartyFavoriteSource,
    val accountId: String,
    val lastRefreshedAt: Long,
    val songCount: Int,
    val listHash: String,
)

data class ThirdPartyFavoriteSummary(
    val source: ThirdPartyFavoriteSource,
    val loggedIn: Boolean,
    val expired: Boolean,
    val hasSynced: Boolean,
    val songCount: Int,
    val lastRefreshedAt: Long,
)

data class ThirdPartyFavoriteSnapshot(
    val source: ThirdPartyFavoriteSource,
    val songs: List<SongInfo>,
    val lastRefreshedAt: Long,
    val hasSynced: Boolean,
)

data class ThirdPartyFavoriteRefreshResult(
    val addedCount: Int,
    val removedCount: Int,
    val updatedCount: Int,
    val totalCount: Int,
) {
    val changed: Boolean
        get() = addedCount > 0 || removedCount > 0 || updatedCount > 0
}

/** 凭据缺失或服务端返回 401 时抛出，便于界面区分引导重登与普通网络异常。 */
class ThirdPartyFavoriteAuthException(message: String) : IllegalStateException(message)
