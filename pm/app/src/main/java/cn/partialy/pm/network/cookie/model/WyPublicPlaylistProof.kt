package cn.partialy.pm.network.cookie.model

/** A successful song/detail response alone cannot establish playlist visibility. */
internal fun WyPlaylistDetailAuthorityResponse.provesPublicPage(
    id: String, limit: Int, offset: Int, response: WyPlaylistTrackAllResponse,
): Boolean {
    if (code != 200 || limit <= 0 || offset < 0 || response.code != 200) return false
    val list = playlist ?: return false
    if (list.id?.toString() != id || list.privacy != 0 || list.cloudTrackCount != 0) return false
    val ids = list.trackIds ?: return false
    if (list.trackCount != ids.size || ids.any { (it?.id ?: 0) <= 0 }) return false
    val actual = response.songs?.map { it.id } ?: return false
    if (actual.isEmpty() || actual.any { (it ?: 0) <= 0 }) return false
    return actual == ids.drop(offset).take(limit).map { it?.id }
}

internal data class VerifiedWyPlaylistPage(
    val response: WyPlaylistTrackAllResponse,
    val verified: Boolean,
)
