package cn.partialy.pm.network.cookie

import cn.partialy.pm.network.CookieHttpResult
import cn.partialy.pm.network.CookieRequest
import cn.partialy.pm.network.CookieSessionHttp
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicApiOperation
import cn.partialy.pm.network.config.MusicApiRoute
import cn.partialy.pm.network.config.MusicApiRoutePolicy
import cn.partialy.pm.network.config.logMusicApiRoute
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cookie.model.VerifiedWyPlaylistPage
import cn.partialy.pm.network.cookie.model.provesPublicPage
import cn.partialy.pm.network.cookie.model.WyAccountResponse
import cn.partialy.pm.network.cookie.model.WyPlaylistItem
import cn.partialy.pm.network.cookie.model.WyPlaylistTrackAllResponse
import cn.partialy.pm.network.cookie.model.WyPlaylistDetailAuthorityResponse
import cn.partialy.pm.network.cookie.model.WyPlaylistDetailAuthority
import cn.partialy.pm.network.cookie.model.WyUserPlaylistResponse
import cn.partialy.pm.network.wy.WyCloudSearchResponse
import cn.partialy.pm.network.wy.WyLyricResponse
import cn.partialy.pm.network.wy.WyPersonalizedNewSongResponse
import cn.partialy.pm.network.wy.WyPersonalizedPlaylistResponse
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.lang.reflect.Type
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 网易会话接口，按需附加 Cookie；公开歌单详情允许匿名访问。
 *
 * 流程：[needCookieAPI.md] 先 [getAccount] 取 uid，再 [getUserPlaylists]。
 * Base URL 使用系统配置下发的 WY 业务地址。
 */
@Singleton
class WyCookieRepository @Inject constructor(
    private val cookieManager: MusicCookieManager,
    private val configManager: ConfigManager,
    private val requestCache: RequestCacheManager,
    private val native: cn.partialy.pm.network.nativeapi.NativeMusicClient,
) {

    private val http = CookieSessionHttp(MusicCookieManager.SOURCE_WY, cookieManager)
    private val gson = Gson()

    /** 写入 Cookie 串，保留已有账号资料；正式登录请走 [saveLoginSession]。 */
    fun setCookie(raw: String) {
        cookieManager.saveSession(
            source = MusicCookieManager.SOURCE_WY,
            cookie = raw,
            profile = cookieManager.getProfile(MusicCookieManager.SOURCE_WY) ?: MusicLoginProfile(),
        )
    }

    fun getCookie(): String = cookieManager.getCookie(MusicCookieManager.SOURCE_WY).cookie

    fun hasCookie(): Boolean = ThirdPartyCookiePolicy.extractValidWyMusicU(getCookie()) != null

    fun getProfile(): MusicLoginProfile? = cookieManager.getProfile(MusicCookieManager.SOURCE_WY)

    suspend fun saveLoginSession(rawCookie: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cookie = ThirdPartyCookiePolicy.buildSanitizedWyCookie(rawCookie)
                ?: error("未检测到有效的网易云登录凭证，请先完成登录")
            val profile = fetchProfileForCookie(cookie).getOrThrow()
            cookieManager.saveSession(
                source = MusicCookieManager.SOURCE_WY,
                cookie = cookie,
                profile = profile,
            )
        }
    }

    private fun requireValidWyCookie(session: MusicSessionSnapshot? = null) {
        val raw = session?.cookie ?: getCookie()
        check(ThirdPartyCookiePolicy.extractValidWyMusicU(raw) != null) {
            "网易云账号未登录或凭证无效"
        }
    }

    /** 第一步：`/user/account` */
    suspend fun getAccount(session: MusicSessionSnapshot? = null): Result<WyAccountResponse> = withContext(Dispatchers.IO) {
        runCatching {
            requireValidWyCookie(session)
            val result = http.getBlocking(
                target = configManager.wyApiTarget("user/account"),
                params = ThirdPartyCookiePolicy.withTimestamp(),
                session = session,
                extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
            )
            result.parseAccountOrThrow()
        }
    }

    suspend fun getAccountRaw(session: MusicSessionSnapshot? = null): CookieHttpResult = withContext(Dispatchers.IO) {
        requireValidWyCookie(session)
        http.getBlocking(
            target = configManager.wyApiTarget("user/account"),
            params = ThirdPartyCookiePolicy.withTimestamp(),
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
    }

    internal suspend fun getMusicVip(session: MusicSessionSnapshot, uid: Long): Boolean = withContext(Dispatchers.IO) {
        requireValidWyCookie(session)
        val response = http.getBlocking(
            target = configManager.wyApiTarget("vip/info/v2"),
            params = ThirdPartyCookiePolicy.withTimestamp(mapOf("uid" to uid.toString())),
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
        check(response.isSuccessful) { "网易会员查询失败" }
        val json = org.json.JSONObject(response.body)
        val data = json.optJSONObject("data") ?: error("网易会员资料为空")
        check(json.optInt("code", -1) == 200) { "网易会员响应无效" }
        val returnedUid = data.optLong("userId", uid)
        check(returnedUid == uid) { "网易会员账号不匹配" }
        val now = data.optLong("now").takeIf { it >= 1_000_000_000_000 } ?: System.currentTimeMillis()
        val products = listOf("associator", "musicPackage", "redplus").map { key ->
            if (!data.has(key)) null else if (data.isNull(key)) 0L else
                (data.optJSONObject(key)?.opt("expireTime") as? Number)?.toLong()?.takeIf { it >= 0 }
        }
        if (products.any { it != null && it > now }) true
        else if (products.all { it != null }) false
        else error("网易会员状态暂无法确认")
    }

    /** 只接收响应正文中的 MUSIC_U，忽略响应头及 Cookie 属性。 */
    internal suspend fun refreshCookie(session: MusicSessionSnapshot): String = withContext(Dispatchers.IO) {
        requireValidWyCookie(session)
        val result = http.getBlocking(
            target = configManager.wyApiTarget("login/refresh"),
            params = ThirdPartyCookiePolicy.withTimestamp(),
            session = session,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
        check(result.isSuccessful) { "网易刷新请求失败" }
        val response = gson.fromJson(result.body, com.google.gson.JsonObject::class.java)
            ?: error("网易刷新响应为空")
        check(response.get("code")?.asInt == 200) { "网易刷新未成功" }
        val raw = response.get("cookie")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val musicU = ThirdPartyCookiePolicy.extractValidWyMusicU(raw)
            ?: error("网易刷新缺少 MUSIC_U")
        ThirdPartyCookiePolicy.sanitizeCookiePairs(session.cookie).apply { put("MUSIC_U", musicU) }
            .entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /**
     * 第二步：`/user/playlist?uid=...`
     * @param uid 来自 [WyAccountResponse.account.id] 或 [WyAccountResponse.profile.userId]
     */
    suspend fun getUserPlaylists(
        uid: Long,
        limit: Int? = null,
        offset: Int? = null,
        session: MusicSessionSnapshot? = null,
    ): Result<WyUserPlaylistResponse> = withContext(Dispatchers.IO) {
        runCatching {
            requireValidWyCookie(session)
            val params = ThirdPartyCookiePolicy.withTimestamp(
                buildMap {
                    put("uid", uid.toString())
                    limit?.let { put("limit", it.toString()) }
                    offset?.let { put("offset", it.toString()) }
                },
            )
            val result = http.getBlocking(
                target = configManager.wyApiTarget("user/playlist"),
                params = params,
                session = session,
                extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
            )
            result.parsePlaylistOrThrow()
        }
    }

    /** [WyAccountResponse.profile.userId] 优先，否则 [WyAccountResponse.account.id]。 */
    fun resolveUid(account: WyAccountResponse): Long? =
        account.profile?.userId ?: account.account?.id

    /**
     * 分页拉取用户全部歌单：[WyUserPlaylistResponse.more] 为 true 时继续，[offset] 累加本批条数。
     */
    suspend fun fetchAllUserPlaylists(
        uid: Long,
        limit: Int = 30,
        session: MusicSessionSnapshot? = null,
    ): Result<List<WyPlaylistItem>> = withContext(Dispatchers.IO) {
        runCatching {
            requireValidWyCookie(session)
            val all = mutableListOf<WyPlaylistItem>()
            var offset = 0
            var guard = 0
            while (guard++ < 500) {
                val resp = getUserPlaylists(uid, limit, offset, session).getOrThrow()
                if (resp.code != 200) error("code=${resp.code}")
                val batch = resp.playlist.orEmpty()
                all.addAll(batch)
                if (resp.more != true || batch.isEmpty()) break
                offset += batch.size
            }
            all
        }
    }

    suspend fun getUserPlaylistsRaw(
        uid: Long,
        limit: Int? = null,
        offset: Int? = null,
    ): CookieHttpResult = withContext(Dispatchers.IO) {
        requireValidWyCookie()
        val params = ThirdPartyCookiePolicy.withTimestamp(
            buildMap {
                put("uid", uid.toString())
                limit?.let { put("limit", it.toString()) }
                offset?.let { put("offset", it.toString()) }
            },
        )
        http.getBlocking(
            target = configManager.wyApiTarget("user/playlist"),
            params = params,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
        )
    }

    /** 新鲜成员身份快照，用于校验分页没有提前结束或漏页。 */
    private suspend fun getPlaylistDetailAuthority(id: String): Result<WyPlaylistDetailAuthorityResponse> {
        if (!MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST)) {
            return Result.failure(IllegalStateException("网易歌单已停用"))
        }
        val session = cookieManager.snapshot(MusicCookieManager.SOURCE_WY)
            .takeIf { ThirdPartyCookiePolicy.extractValidWyMusicU(it.cookie) != null }
        val public = session == null
        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, "wy", MusicApiOperation.PLAYLIST_DETAIL)
        if (public) logMusicApiRoute(ticket, "wy", decision.operation, decision.route)
        if (public && decision.route == MusicApiRoute.DIRECT) return try {
            Result.success(native.wyPlaylistDetail(id).also { configManager.requireMusicApiRouteCurrent(ticket) })
        } catch (cancelled: CancellationException) { throw cancelled } catch (e: Exception) { Result.failure(e) }
        return requestJson<WyPlaylistDetailAuthorityResponse>(
            path = "playlist/detail",
            params = mapOf("id" to id, "s" to "0", "timestamp" to System.currentTimeMillis().toString()),
            type = WyPlaylistDetailAuthorityResponse::class.java,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
            anonymous = public, session = session,
        ).mapCatching { response ->
            if (public) {
                configManager.requireMusicApiRouteCurrent(ticket)
                check(response.code == 200 && response.playlist?.id?.toString() == id && response.playlist.privacy == 0 && response.playlist.cloudTrackCount == 0) { "歌单身份或公开性未确认" }
            }
            response
        }
    }

    /** 分享链接打开前校验元信息，不要求完整歌曲列表或非关键展示字段。 */
    suspend fun getPlaylistMetadata(id: String): Result<WyPlaylistDetailAuthority> {
        return try {
            val response = getPlaylistDetailAuthority(id).getOrThrow()
            val playlist = response.playlist
            if (response.code != 200 || playlist == null || playlist.id?.toString() != id || playlist.name.isNullOrBlank()) {
                Result.failure(IllegalStateException("歌单不存在或当前无法访问"))
            } else {
                Result.success(playlist)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    internal fun playlistSessionKey(): String = cookieManager.snapshot(MusicCookieManager.SOURCE_WY).sessionKey

    /**
     * 歌单全部歌曲（分页）：`/playlist/track/all?id=&limit=&offset=`。
     * @param limit null 时由服务端按歌单曲目数决定（尽量不传以免超大响应）。
     */
    suspend fun getPlaylistTrackAll(
        id: String,
        limit: Int? = null,
        offset: Int = 0,
        forceRefresh: Boolean = false,
        expectedSessionKey: String? = null,
    ): Result<WyPlaylistTrackAllResponse> = withContext(Dispatchers.IO) {
        if (!MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAYLIST)) {
            return@withContext Result.failure(IllegalStateException("网易歌单已停用"))
        }
        val snapshot = cookieManager.snapshot(MusicCookieManager.SOURCE_WY)
        if (expectedSessionKey != null && snapshot.sessionKey != expectedSessionKey) {
            return@withContext Result.failure(IllegalStateException("网易云账号已变化"))
        }
        val session = snapshot.takeIf { ThirdPartyCookiePolicy.extractValidWyMusicU(it.cookie) != null }
        val public = session == null
        fun requireCurrentSession() {
            check(cookieManager.withCurrentSession(snapshot) { true } == true) { "网易云账号已变化" }
        }
        val ticket = configManager.musicApiRouteTicket()
        val decision = MusicApiRoutePolicy.decide(ticket, "wy", MusicApiOperation.PLAYLIST_TRACKS)
        if (public && decision.route == MusicApiRoute.DIRECT) {
            logMusicApiRoute(ticket, "wy", decision.operation, decision.route)
            return@withContext try {
                require(limit != null && limit in 1..200 && offset >= 0) { "公开歌单必须指定有效分页" }
                val response = requestCache.load<WyPlaylistTrackAllResponse>(
                    PublicCacheOperation.PLAYLIST_TRACKS, "wy|native-v4|" + decision.cacheNamespace,
                    listOf(id, limit, offset), { it.code == 200 && !it.songs.isNullOrEmpty() }, coalesce = false, forceRefresh = forceRefresh,
                ) { native.wyPlaylistTracks(id, offset, limit).also { configManager.requireMusicApiRouteCurrent(ticket) } }
                configManager.requireMusicApiRouteCurrent(ticket)
                requireCurrentSession()
                Result.success(response)
            } catch (cancelled: CancellationException) { throw cancelled } catch (e: Exception) { Result.failure(e) }
        }
        val fetchPage: suspend () -> WyPlaylistTrackAllResponse = {
            val params = buildMap {
                put("id", id)
                put("offset", offset.toString())
                put("timestamp", System.currentTimeMillis().toString())
                limit?.let { put("limit", it.toString()) }
            }
            val target = configManager.wyApiTarget("playlist/track/all")
            val headers = if (forceRefresh || session != null) ThirdPartyCookiePolicy.NO_CACHE_HEADERS else emptyMap()
            val result = if (public) CookieRequest.getBlocking(target.url, params, cookie = null, extraHeaders = headers, mergeResponseSetCookie = false, runtimeState = target.state)
                else http.getBlocking(target, params, session = session, extraHeaders = headers + ("Cache-Control" to "no-store"))
            if (public) configManager.requireMusicApiRouteCurrent(ticket)
            requireCurrentSession()
            result.parseTrackAllOrThrow()
        }
        try {
            if (!public) return@withContext Result.success(fetchPage())
            val namespace = configManager.isLocalMode().toString() + "|wy|" + configManager.getRuntimeBootstrapState().endpoints.wyBaseUrl + "|" + decision.cacheNamespace
            if (limit == null || limit <= 0 || offset < 0) return@withContext Result.success(fetchPage())
            val page = requestCache.load<VerifiedWyPlaylistPage>(
                PublicCacheOperation.PLAYLIST_TRACKS, namespace, listOf(id, limit, offset),
                { it.verified && it.response.code == 200 && !it.response.songs.isNullOrEmpty() },
                coalesce = false, forceRefresh = forceRefresh,
            ) {
                val response = fetchPage()
                val verified = if (requestCache.canCache(PublicCacheOperation.PLAYLIST_TRACKS, namespace) &&
                    response.code == 200 && !response.songs.isNullOrEmpty()) {
                    val authority = if (playlistSessionKey() == snapshot.sessionKey) getPlaylistDetailAuthority(id) else null
                    val error = authority?.exceptionOrNull()
                    if (error is CancellationException) throw error
                    authority?.getOrNull()?.provesPublicPage(id, limit, offset, response) == true && playlistSessionKey() == snapshot.sessionKey
                } else false
                VerifiedWyPlaylistPage(response, verified)
            }
            configManager.requireMusicApiRouteCurrent(ticket)
            requireCurrentSession()
            Result.success(page.response)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun cloudSearch(
        keywords: String,
        limit: Int? = null,
        offset: Int? = null,
        type: Int? = null,
    ): Result<WyCloudSearchResponse> = requestJson(
        path = "cloudSearch",
        params = mapOf(
            "keywords" to keywords,
            "limit" to limit?.toString(),
            "offset" to offset?.toString(),
            "type" to type?.toString(),
        ),
        type = WyCloudSearchResponse::class.java,
    )

    suspend fun personalizedPlaylists(limit: Int? = null): Result<WyPersonalizedPlaylistResponse> =
        requestJson(
            path = "personalized",
            params = mapOf("limit" to limit?.toString()),
            type = WyPersonalizedPlaylistResponse::class.java,
        )

    suspend fun personalizedNewSongs(limit: Int? = null): Result<WyPersonalizedNewSongResponse> =
        requestJson(
            path = "personalized/newsong",
            params = mapOf("limit" to limit?.toString()),
            type = WyPersonalizedNewSongResponse::class.java,
        )

    suspend fun lyric(id: Long): Result<WyLyricResponse> = requestJson(
        path = "lyric/new",
        params = mapOf("id" to id.toString()),
        type = WyLyricResponse::class.java,
    )

    private fun CookieHttpResult.parseAccountOrThrow(): WyAccountResponse {
        if (!isSuccessful) error("HTTP $code")
        return gson.fromJson(body, WyAccountResponse::class.java) ?: error("empty json")
    }

    private fun fetchProfileForCookie(cookie: String): Result<MusicLoginProfile> = runCatching {
        val target = configManager.wyApiTarget("user/account")
        val result = CookieRequest.getBlocking(
            url = target.url,
            params = ThirdPartyCookiePolicy.withTimestamp(),
            cookie = cookie,
            extraHeaders = ThirdPartyCookiePolicy.NO_CACHE_HEADERS,
            mergeResponseSetCookie = false,
            runtimeState = target.state,
        )
        if (!result.isSuccessful) throw cn.partialy.pm.network.cache.CacheHttpStatusException(result.code)
        val account = result.parseAccountOrThrow()
        check(account.code == 200) { "网易云登录校验失败（code=${account.code}）" }
        val uid = resolveUid(account)?.takeIf { it > 0 }
            ?: error("网易云账号未登录或凭证无效")
        val p = account.profile
        val a = account.account
        MusicLoginProfile(
            userId = uid.toString(),
            username = a?.userName.orEmpty(),
            nickname = p?.nickname.orEmpty(),
            avatarUrl = p?.avatarUrl.orEmpty(),
            backgroundUrl = p?.backgroundUrl.orEmpty(),
            rawProfileJson = result.body.ifBlank { "{}" },
        )
    }

    private fun CookieHttpResult.parsePlaylistOrThrow(): WyUserPlaylistResponse {
        if (!isSuccessful) error("HTTP $code")
        return gson.fromJson(body, WyUserPlaylistResponse::class.java) ?: error("empty json")
    }

    private fun CookieHttpResult.parseTrackAllOrThrow(): WyPlaylistTrackAllResponse {
        if (!isSuccessful) error("HTTP $code")
        return gson.fromJson(body, WyPlaylistTrackAllResponse::class.java) ?: error("empty json")
    }

    private suspend fun <T> requestJson(
        path: String,
        params: Map<String, String?>,
        type: Type,
        extraHeaders: Map<String, String> = emptyMap(),
        anonymous: Boolean = false,
        session: MusicSessionSnapshot? = null,
    ): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val target = configManager.wyApiTarget(path)
            val result = if (anonymous) CookieRequest.getBlocking(target.url, params, cookie = null, extraHeaders = extraHeaders, mergeResponseSetCookie = false, runtimeState = target.state)
                else http.getBlocking(target, params, session = session, extraHeaders = extraHeaders)
            if (!result.isSuccessful) throw cn.partialy.pm.network.cache.CacheHttpStatusException(result.code)
            gson.fromJson<T>(result.body, type) ?: error("empty json")
        }
    }

    companion object {
        /** 与 music-login-hub `musicApi.ts` 中 `realIP` 查询参数一致 */
        const val WY_LOGIN_REAL_IP: String = "116.25.146.177"

        fun currentWyRealIp(): String =
            cn.partialy.pm.network.config.MusicSourceRuntime.wyRealIp().ifBlank { WY_LOGIN_REAL_IP }

        val WY_LOGIN_BROWSER_HEADERS: Map<String, String> = emptyMap()
    }
}
