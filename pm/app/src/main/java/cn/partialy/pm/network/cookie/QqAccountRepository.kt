package cn.partialy.pm.network.cookie

import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.musicservice.MusicServiceApi
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QqAccountRepository @Inject constructor(
    private val config: ConfigManager,
    private val api: MusicServiceApi,
) {
    internal suspend fun isExpired(session: QqMusicSession): Boolean {
        val data = api.checkQqSession(runtime(), session.cookie).data()
        return data.get("expired")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
            ?: error("QQ 登录状态响应无效")
    }

    internal suspend fun isVip(session: QqMusicSession): Boolean {
        val vip = api.getQqVipInfo(runtime(), session.cookie).data()
        val identity = vip.obj("identity")
        val flags = listOf(MusicMembershipPolicy.flag(vip.scalar("svip")), MusicMembershipPolicy.flag(identity?.scalar("vip")), MusicMembershipPolicy.flagWithExpiry(identity?.scalar("huge_vip"), identity?.scalar("huge_vip_end")))
        return if (flags.contains(true)) true else if (flags.all { it == false }) false else error("QQ 会员状态暂无法确认")
    }

    internal suspend fun getProfile(session: QqMusicSession, previous: MusicLoginProfile?): MusicLoginProfile {
        val profile = previous ?: MusicLoginProfile(userId = session.userId)
        val homepage = session.encryptedUserId?.let { id -> readAppearance { getHomepage(session, id) } }
        val fallback = if (homepage?.first.isNullOrBlank() || homepage?.second.isNullOrBlank()) {
            readAppearance { getSonglistOwner(session) }
        } else null
        return profile.copy(
            nickname = homepage?.first.orEmpty().ifBlank { fallback?.first.orEmpty().ifBlank { profile.nickname } },
            avatarUrl = homepage?.second.orEmpty().ifBlank { fallback?.second.orEmpty().ifBlank { profile.avatarUrl } },
        )
    }

    private suspend fun readAppearance(read: suspend () -> Pair<String, String>?): Pair<String, String>? = try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    internal suspend fun refresh(session: QqMusicSession): QqMusicSession {
        val data = api.refreshQqSession(runtime(), session.cookie).data()
        val newId = QqWebLoginPolicy.normalizeId(data.scalar("musicid"))
        val returnedStringId = data.scalar("str_musicid")
        check(newId == session.userId && (returnedStringId.isBlank() || QqWebLoginPolicy.normalizeId(returnedStringId) == newId)) {
            "QQ 刷新返回的账号不匹配"
        }
        val newKey = data.scalar("musickey")
        check(newKey.isNotBlank() && newKey !in setOf("null", "undefined")) { "QQ 刷新未返回有效凭证" }
        val old = QqWebLoginPolicy.cookiePairs(session.cookie)
        val refreshed = linkedMapOf("musicid" to session.userId, "str_musicid" to session.userId, "musickey" to newKey)
        val webId = if (old["login_type"] == "2") "wxuin" else if (old.containsKey("uin")) "uin" else "wxuin"
        old[webId]?.takeIf { QqWebLoginPolicy.normalizeId(it) == session.userId }?.let {
            // 保留原网页登录字段，兼容现有投稿池的 QQ 凭据消费方。
            refreshed[webId] = it
            old["login_type"]?.let { type -> refreshed["login_type"] = type }
            refreshed["qm_keyst"] = newKey
            refreshed["qqmusic_key"] = newKey
        }
        for ((name, alias) in refreshFields) {
            val value = data.scalar(name).ifBlank { old[name] ?: old[alias].orEmpty() }
            if (value.isNotBlank()) refreshed[name] = value
        }
        val encryptedId = data.scalar("encryptUin").ifBlank { data.scalar("encrypt_uin") }
            .ifBlank { session.encryptedUserId.orEmpty() }
        if (encryptedId.isNotBlank()) refreshed["euin"] = encryptedId
        val cookie = refreshed.entries.joinToString("; ") { "${it.key}=${it.value}" }
        check(QqWebLoginPolicy.cookiePairs(cookie) == refreshed) {
            "QQ 刷新凭证格式无效"
        }
        val updated = checkNotNull(QqWebLoginPolicy.pick(cookie))
        check(!isExpired(updated)) { "QQ 刷新后的凭证已过期" }
        return updated
    }

    private suspend fun getHomepage(session: QqMusicSession, encryptedUserId: String): Pair<String, String> {
        val profile = api.getQqHomepage(runtime(), session.cookie, encryptedUserId).data().obj("base_info")
            ?: error("QQ 主页资料为空")
        val returnedId = QqWebLoginPolicy.decodeEncryptedId(profile.scalar("encrypted_uin"))
        check(returnedId == encryptedUserId) { "QQ 主页账号不匹配" }
        return profile.scalar("name") to avatarUrl(profile.scalar("avatar"))
    }

    private suspend fun getSonglistOwner(session: QqMusicSession): Pair<String, String>? {
        val response = api.getQqCreatedSonglists(runtime(), session.cookie, session.userId).data()
        val ownPlaylists = response.get("playlists")?.takeIf { it.isJsonArray }?.asJsonArray?.asSequence().orEmpty()
            .filter { it.isJsonObject }.map { it.asJsonObject }
            .filter { QqWebLoginPolicy.normalizeId(it.scalar("uin")) == session.userId }
        var name = ""
        var avatar = ""
        for (playlist in ownPlaylists) {
            name = name.ifBlank { playlist.scalar("nick") }
            avatar = avatar.ifBlank { avatarUrl(playlist.scalar("avatar")) }
            if (name.isNotBlank() && avatar.isNotBlank()) break
        }
        return name to avatar
    }

    private suspend fun runtime(): ConfigManager.RuntimeBootstrapState {
        config.ensureBootstrapReadyIfNeeded()
        val state = config.captureRuntimeState()
        val base = MusicSourceRuntime.serviceBaseUrl(state.musicSources?.sources?.get("qq")?.serviceBaseUrl)
            ?: MusicSourceRuntime.serviceBaseUrl(state.endpoints.msBaseUrl)
        check(base != null) { "QQ 音乐网关不可用" }
        return state.copy(
            endpoints = state.endpoints.copy(msBaseUrl = base),
            gatewayEndpointPrefixes = state.gatewayEndpointPrefixes + base,
        )
    }

    private fun avatarUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://") -> "https://${value.removePrefix("http://")}"
        value.startsWith("https://") -> value
        else -> ""
    }

    private fun JsonObject.data(): JsonObject {
        check(scalar("code") == "0") { "QQ 账号请求失败" }
        return obj("data") ?: error("QQ 账号响应缺少数据")
    }

    private fun JsonObject.obj(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonObject.scalar(name: String): String = get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
    private fun JsonObject.positive(name: String): Boolean = (scalar(name).toIntOrNull() ?: 0) > 0

    private companion object {
        val refreshFields = listOf(
            "openid" to "psrf_qqopenid", "unionid" to "psrf_qqunionid",
            "access_token" to "psrf_qqaccess_token", "refresh_token" to "psrf_qqrefresh_token",
            "expired_at" to "expired_at", "refresh_key" to "refresh_key",
        )
    }
}
