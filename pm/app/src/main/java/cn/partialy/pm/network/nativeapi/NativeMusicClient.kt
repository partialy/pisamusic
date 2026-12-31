package cn.partialy.pm.network.nativeapi

import android.content.Context
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricVariants
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.model.SearchSongResponse
import cn.partialy.pm.model.KgSearchPlaylistResponse
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgPlaylistTagsApiResponse
import cn.partialy.pm.model.KgPlaylistDetailApiResponse
import cn.partialy.pm.model.KgPlaylistTrackAllApiResponse
import cn.partialy.pm.model.TopPlaylistApiResponse
import cn.partialy.pm.model.NewSongInfo
import cn.partialy.pm.network.cookie.model.WyPlaylistDetailAuthorityResponse
import cn.partialy.pm.network.cookie.model.WyPlaylistTrackAllResponse
import cn.partialy.pm.network.wy.WyCategoryPlaylistsResponse
import cn.partialy.pm.network.wy.WyPersonalizedPlaylistResponse
import cn.partialy.pm.network.wy.WyPersonalizedNewSongResponse
import cn.partialy.pm.network.wy.WyPlaylistCategoriesResponse
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import cn.partialy.pm.network.nativeapi.kg.KgProtocolSigner
import cn.partialy.pm.network.search.toSearchTrackRow
import cn.partialy.pm.network.wy.WyCloudSearchResponse
import cn.partialy.pm.network.wy.WySongDto
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import cn.partialy.pm.logging.network.diagnostic
import cn.partialy.pm.logging.trace.withDiagnosticTrace
import cn.partialy.pm.network.kg.DfidHolder
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

internal class NativeSourceException(message: String, val status: Int? = null, val retryableTransport: Boolean = false) : IOException(message)

@Singleton
class NativeMusicClient @Inject internal constructor(
    @ApplicationContext context: Context,
    private val cache: RequestCacheManager,
    private val accounts: javax.inject.Provider<cn.partialy.pm.network.comment.CommentAccountResolver>,
    private val dfidHolder: DfidHolder = DfidHolder(),
    sharedConnectionPool: ConnectionPool = ConnectionPool(16, 5, TimeUnit.MINUTES),
    sharedDispatcher: Dispatcher = Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 12 },
) {
    private val registration = cn.partialy.pm.network.nativeapi.kg.KgDeviceRegistration(context)
    private val prefs = context.getSharedPreferences("native_music_device_v1", Context.MODE_PRIVATE)
    private val device = prefs.getString("id", null)?.takeIf { it.matches(Regex("[a-f0-9]{32}")) }
        ?: NativeMusicCrypto.randomText(32, "0123456789abcdef").also { prefs.edit().putString("id", it).apply() }
    private val mid = NativeMusicCrypto.mid(device)
    internal val gson = GsonBuilder().disableHtmlEscaping().create()
    private val http = OkHttpClient.Builder()
        .connectionPool(sharedConnectionPool)
        .dispatcher(sharedDispatcher)
        .diagnostic("native_music", context)
        .callTimeout(12, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()
    private val privateReadHttp = OkHttpClient.Builder()
        .connectionPool(sharedConnectionPool)
        .dispatcher(sharedDispatcher)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    private val mediaTransferHttp = http.newBuilder().apply {
        interceptors().removeAll { it is cn.partialy.pm.logging.network.NetworkLogInterceptor }
    }.callTimeout(300, TimeUnit.SECONDS).build()
    private val uploadHttp = mediaTransferHttp.newBuilder().writeTimeout(300, TimeUnit.SECONDS).build()
    private val privateUploadHttp = privateReadHttp.newBuilder().callTimeout(300, TimeUnit.SECONDS).writeTimeout(300, TimeUnit.SECONDS).build()

    internal fun cookies(raw: String): Map<String, String> = raw.split(';', '\r', '\n').mapNotNull {
        val s = it.trim(); val i = s.indexOf('=')
        if (i <= 0) null else s.substring(0, i) to s.substring(i + 1)
    }.toMap()
    internal fun kgSession(raw: String): Map<String, String> {
        val c = cookies(raw)
        val defaultDfid = dfidHolder.dfid?.takeIf { it.isNotBlank() } ?: "-"
        return mapOf("dfid" to (c["dfid"] ?: defaultDfid), "mid" to (c["KUGOU_API_MID"] ?: mid),
            "uuid" to (c["KUGOU_API_GUID"] ?: device), "token" to c["token"].orEmpty(), "userid" to (c["userid"] ?: "0"))
    }
    internal fun bindKgPersonalCookie(profile: KgProtocolProfile, raw: String): String {
        require(raw.none { it == '\r' || it == '\n' })
        return registration.boundCookie(profile, raw) ?: kotlinx.coroutines.runBlocking { registration.bindCookie(profile, raw) }
    }
    internal fun nowSec() = (System.currentTimeMillis() / 1000).toString()
    internal fun execute(request: Request, uploading: Boolean = false, onCall: ((Call) -> Unit)? = null, privateRead: Boolean = false): ByteArray {
        require(request.url.isHttps && request.url.username.isEmpty() && request.url.password.isEmpty()) { "不安全的音源地址" }
        val call = (if (privateRead && uploading) privateUploadHttp else if (privateRead) privateReadHttp else if (uploading) uploadHttp else http).newCall(if (privateRead) request else request.withDiagnosticTrace())
        onCall?.invoke(call)
        try {
            call.execute().use { r -> return readResponseBytes(r, privateRead) }
        } catch (e: NativeSourceException) { throw e }
        catch (_: IOException) { throw NativeSourceException("音源网络请求失败", 502, retryableTransport = !privateRead) }
    }
    private suspend fun executeCancellable(request: Request, privateRead: Boolean = false): ByteArray {
        require(request.url.isHttps && request.url.username.isEmpty() && request.url.password.isEmpty()) { "不安全的音源地址" }
        val call = (if (privateRead) privateReadHttp else http).newCall(if (privateRead) request else request.withDiagnosticTrace())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCancelled || call.isCanceled()) return
                    cont.resumeWithException(NativeSourceException("音源网络请求失败", 502, retryableTransport = !privateRead))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val bytes = response.use { readResponseBytes(it, privateRead) }
                        if (cont.isActive) cont.resume(bytes)
                    } catch (t: Throwable) {
                        if (!cont.isCancelled && cont.isActive) cont.resumeWithException(t)
                    }
                }
            })
        }
    }
    private fun readResponseBytes(r: Response, privateRead: Boolean): ByteArray {
        if (!r.isSuccessful) throw NativeSourceException("音源请求失败 ("+r.code+")", r.code, retryableTransport = !privateRead)
        if (r.header("ssa-code") != null) throw NativeSourceException("音源要求安全验证", 403)
        val body = r.body ?: throw NativeSourceException("音源响应为空")
        val source = body.source()
        if (source.request(8L * 1024 * 1024 + 1)) throw NativeSourceException("音源响应过大")
        return source.readByteArray()
    }
    internal fun json(bytes: ByteArray): JSONObject = try { JSONObject(bytes.toString(Charsets.UTF_8)) }
        catch (_: Exception) { throw NativeSourceException("音源响应无效") }
    private fun <T> parseGson(bytes: ByteArray, type: Class<T>): T = try {
        bytes.inputStream().reader(Charsets.UTF_8).use { gson.fromJson(it, type) }
            ?: throw NativeSourceException("音源响应无效")
    } catch (e: NativeSourceException) { throw e }
    catch (_: Exception) { throw NativeSourceException("音源响应无效") }
    internal fun request(url: HttpUrl, params: Map<String, String> = emptyMap(), body: RequestBody? = null,
        headers: Map<String, String> = emptyMap(), method: String = if (body == null) "GET" else "POST"): Request {
        val target = url.newBuilder().apply { params.forEach { (k,v) -> addQueryParameter(k,v) } }.build()
        return Request.Builder().url(target).apply { headers.forEach { (k,v) -> header(k,v) } }
            .method(method, body).build()
    }
    internal fun kg(path: String, params: Map<String, String>, cookie: String? = null, host: String = "gateway.kugou.com",
        route: String? = null, data: String? = null, clear: Boolean = false,
        profile: KgProtocolProfile = KgProtocolProfile.KG, onCall: ((Call)->Unit)? = null, privateRead: Boolean = false, kgTid: Int? = null): JSONObject {
        require(host == "kugou.com" || host.endsWith(".kugou.com"))
        val source = if (profile.isLite) SongType.KGL else SongType.KG
        val session = if (cookie == null) accounts.get().captureGeneral(source) else null
        val rawCookie = cookie ?: session?.cookie.orEmpty()
        val effectiveCookie = if (rawCookie.isNotBlank()) bindKgPersonalCookie(profile, rawCookie) else ""
        val authenticated = effectiveCookie.isNotBlank()
        val personal = cookies(effectiveCookie)
        val c = kgSession(effectiveCookie); val t = nowSec()
        if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" }
        val p = linkedMapOf<String,String>()
        if (!clear) {
            p.putAll(mapOf("dfid" to c.getValue("dfid"), "mid" to c.getValue("mid"), "uuid" to (if (authenticated) c.getValue("uuid") else "-"),
                "appid" to profile.appid, "clientver" to profile.clientver, "clienttime" to t))
            if (c.getValue("token").isNotBlank()) { p["token"] = c.getValue("token"); p["userid"] = c.getValue("userid") }
        }
        p.putAll(params)
        if (authenticated && !clear) {
            for (key in listOf("userid", "token", "dfid", "mid", "uuid")) p[key] = c.getValue(key)
        }
        val actualData = if (authenticated && data != null) {
            JSONObject(data).apply {
                if (has("userid")) put("userid", c.getValue("userid").toLongOrNull() ?: c.getValue("userid"))
                for (key in listOf("token", "mid", "dfid", "uuid")) if (has(key)) put(key, c.getValue(key))
            }.toString()
        } else data
        p["signature"] = KgProtocolSigner.signAndroid(profile, p, actualData?.toByteArray() ?: byteArrayOf())
        val headers = mutableMapOf("User-Agent" to "PisaMusic", "kg-rc" to "1", "dfid" to c.getValue("dfid"),
            "mid" to c.getValue("mid"), "clienttime" to (p["clienttime"] ?: t))
        if (profile.isLite) {
            headers["kg-thash"] = "5d816a0"
            headers["kg-rec"] = "1"
            headers["kg-rf"] = "B9EDA08A64250DEFFBCADDEE00F8F25F"
        }
        if (route != null) headers["x-router"] = route
        if (kgTid != null) headers["KG-TID"] = kgTid.toString()
        if (authenticated) headers["Cookie"] = (personal.filterKeys { it !in setOf("dfid","mid","uuid","kg_dfid","kg_mid","KUGOU_API_GUID","KUGOU_API_MID") } +
            mapOf("dfid" to c.getValue("dfid"), "KUGOU_API_MID" to c.getValue("mid"), "KUGOU_API_GUID" to c.getValue("uuid")))
            .entries.joinToString("; ") { (k,v) -> "$k=$v" }
        return json(execute(request(("https://"+host+path).toHttpUrl(),p,actualData?.toRequestBody("application/json".toMediaType()),headers),onCall=onCall, privateRead=privateRead || authenticated))
            .also { if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" } }
    }
    private fun enc(s:String) = URLEncoder.encode(s, "UTF-8").replace("+","%20")
    internal fun wy(uri: String, data: Map<String, Any>, cookie: String? = null, weapi: Boolean = false,
        onCall: ((Call)->Unit)? = null, privateRead: Boolean = false): JSONObject {
        val session = if (cookie == null) accounts.get().captureGeneral(SongType.WY) else null
        val effectiveCookie = cookie ?: session?.cookie.orEmpty()
        val c = cookies(effectiveCookie); val csrf = c["__csrf"].orEmpty(); val now = System.currentTimeMillis()
        val header = linkedMapOf("osver" to (c["osver"] ?: "Microsoft-Windows-10-Professional-build-19045-64bit"),
            "deviceId" to (c["deviceId"] ?: device), "os" to (c["os"] ?: "pc"), "appver" to (c["appver"] ?: "3.1.17.204416"),
            "versioncode" to "140", "buildver" to (now/1000).toString(), "resolution" to "1920x1080", "__csrf" to csrf,
            "channel" to (c["channel"] ?: "netease"), "requestId" to (now.toString()+"_0001"))
        listOf("MUSIC_U","MUSIC_A","NMTID").forEach { k -> c[k]?.takeIf { it.isNotBlank() }?.let { header[k] = it } }
        val payload = LinkedHashMap<String,Any>(data).apply { put("e_r",false); if(weapi) put("csrf_token",csrf) else put("header",header) }
        val form = if (weapi) NativeMusicCrypto.wyWeapi(gson.toJson(payload)) else NativeMusicCrypto.wyEapi(uri,gson.toJson(payload))
        val body = FormBody.Builder().apply { form.forEach { (k,v)->add(k,v) } }.build()
        val sent = if (weapi) c + ("__csrf" to csrf) else header
        val url = (if (weapi) "https://music.163.com/weapi/" else "https://interfacepc.music.163.com/eapi/") + uri.removePrefix("/api/")
        return json(execute(request(url.toHttpUrl(),body=body,headers=mapOf("Referer" to "https://music.163.com/",
            "User-Agent" to "Mozilla/5.0", "Cookie" to sent.entries.joinToString("; ") { enc(it.key)+"="+enc(it.value) })),onCall=onCall, privateRead=privateRead || effectiveCookie.isNotBlank()))
            .also { if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" } }
    }
    private suspend fun kgRawBytes(path: String, params: Map<String, String>, cookie: String? = null, host: String = "gateway.kugou.com",
        route: String? = null, data: String? = null, clear: Boolean = false,
        profile: KgProtocolProfile = KgProtocolProfile.KG, privateRead: Boolean = false, kgTid: Int? = null): ByteArray {
        require(host == "kugou.com" || host.endsWith(".kugou.com"))
        val source = if (profile.isLite) SongType.KGL else SongType.KG
        val session = if (cookie == null) accounts.get().captureGeneral(source) else null
        val rawCookie = cookie ?: session?.cookie.orEmpty()
        val effectiveCookie = if (rawCookie.isNotBlank()) bindKgPersonalCookie(profile, rawCookie) else ""
        val authenticated = effectiveCookie.isNotBlank()
        val personal = cookies(effectiveCookie)
        val c = kgSession(effectiveCookie); val t = nowSec()
        if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" }
        val p = linkedMapOf<String,String>()
        if (!clear) {
            p.putAll(mapOf("dfid" to c.getValue("dfid"), "mid" to c.getValue("mid"), "uuid" to (if (authenticated) c.getValue("uuid") else "-"),
                "appid" to profile.appid, "clientver" to profile.clientver, "clienttime" to t))
            if (c.getValue("token").isNotBlank()) { p["token"] = c.getValue("token"); p["userid"] = c.getValue("userid") }
        }
        p.putAll(params)
        if (authenticated && !clear) {
            for (key in listOf("userid", "token", "dfid", "mid", "uuid")) p[key] = c.getValue(key)
        }
        val actualData = if (authenticated && data != null) {
            JSONObject(data).apply {
                if (has("userid")) put("userid", c.getValue("userid").toLongOrNull() ?: c.getValue("userid"))
                for (key in listOf("token", "mid", "dfid", "uuid")) if (has(key)) put(key, c.getValue(key))
            }.toString()
        } else data
        p["signature"] = KgProtocolSigner.signAndroid(profile, p, actualData?.toByteArray() ?: byteArrayOf())
        val headers = mutableMapOf("User-Agent" to "PisaMusic", "kg-rc" to "1", "dfid" to c.getValue("dfid"),
            "mid" to c.getValue("mid"), "clienttime" to (p["clienttime"] ?: t))
        if (profile.isLite) {
            headers["kg-thash"] = "5d816a0"
            headers["kg-rec"] = "1"
            headers["kg-rf"] = "B9EDA08A64250DEFFBCADDEE00F8F25F"
        }
        if (route != null) headers["x-router"] = route
        if (kgTid != null) headers["KG-TID"] = kgTid.toString()
        if (authenticated) headers["Cookie"] = (personal.filterKeys { it !in setOf("dfid","mid","uuid","kg_dfid","kg_mid","KUGOU_API_GUID","KUGOU_API_MID") } +
            mapOf("dfid" to c.getValue("dfid"), "KUGOU_API_MID" to c.getValue("mid"), "KUGOU_API_GUID" to c.getValue("uuid")))
            .entries.joinToString("; ") { (k,v) -> "$k=$v" }
        return executeCancellable(
            request(("https://"+host+path).toHttpUrl(), p, actualData?.toRequestBody("application/json".toMediaType()), headers),
            privateRead = privateRead || authenticated,
        ).also { if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" } }
    }
    internal fun kgOk(root: JSONObject): JSONObject {
        val code=root.optInt("error_code",-1)
        if (root.optInt("status",-1)!=1 || code!=0) throw NativeSourceException("酷狗请求失败 ($code)",code)
        return root
    }
    private fun kgOkStatus(status: Int, errorCode: Int) {
        if (status != 1 || errorCode != 0) throw NativeSourceException("酷狗请求失败 ($errorCode)", errorCode)
    }
    internal fun wyOk(root: JSONObject): JSONObject {
        val code=root.optInt("code",-1)
        if (code!=200) throw NativeSourceException("网易云请求失败 ($code)",code)
        return root
    }
    suspend fun hotSearchKg(): cn.partialy.pm.model.HotSearchResponse = withContext(Dispatchers.IO) {
        KgHotSearchParser.parse(kgRawBytes("/api/v3/search/hot_tab", mapOf("navid" to "1", "plat" to "2"),
            route = "msearch.kugou.com").toString(Charsets.UTF_8))
    }

    suspend fun suggestKg(keyword: String): List<String> = withContext(Dispatchers.IO) {
        val bytes = kgRawBytes("/v2/getSearchTip", mapOf(
            "keyword" to keyword, "AlbumTipCount" to "10", "CorrectTipCount" to "10",
            "MVTipCount" to "10", "MusicTipCount" to "10", "radiotip" to "1",
        ), route = "searchtip.kugou.com")
        val parsed = parseGson(bytes, cn.partialy.pm.model.KgSearchSuggestionResponse::class.java)
        kgOkStatus(parsed.status ?: -1, parsed.errorCode ?: -1)
        parsed.keywords()
    }

    suspend fun searchKg(keyword:String,page:Int,limit:Int,routeCacheSuffix:String = "fixed", fresh: Boolean = false, guard: () -> Unit = {}): SearchSongResponse =
        searchKgInternal(keyword, page, limit, routeCacheSuffix, KgProtocolProfile.KG, fresh, guard)

    suspend fun searchKl(keyword:String,page:Int,limit:Int,routeCacheSuffix:String = "fixed"): SearchSongResponse =
        searchKgInternal(keyword, page, limit, routeCacheSuffix, KgProtocolProfile.KL)

    private suspend fun searchKgInternal(keyword:String,page:Int,limit:Int,routeCacheSuffix:String, profile: KgProtocolProfile, fresh: Boolean = false, guard: () -> Unit = {}, cookie: String? = null): SearchSongResponse =
        cache.load<SearchSongResponse>(PublicCacheOperation.SONG_SEARCH,"${profile.source}|native-v1|"+routeCacheSuffix,listOf(keyword,page,limit),
            {it.lists.isNotEmpty()},forceRefresh=fresh,negative={it.total==0&&it.lists.isEmpty()}) {
            withContext(Dispatchers.IO) {
                val bytes = kgRawBytes("/v2/search/song", mapOf("keyword" to keyword,"page" to page.toString(),"pagesize" to limit.toString(),
                    "platform" to "AndroidFilter","iscorrection" to "1","privilegefilter" to "0","area_code" to "1"),
                    route="complexsearch.kugou.com", profile=profile, cookie=cookie)
                val envelope = parseGson(bytes, cn.partialy.pm.model.KgLiteSearchEnvelope::class.java)
                kgOkStatus(envelope.status, envelope.errorCode)
                val data = envelope.data ?: throw NativeSourceException("酷狗搜索响应结构异常")
                guard()
                data
            }
        }.also { guard() }
    suspend fun searchWy(keyword:String,page:Int,limit:Int,routeCacheSuffix:String = "fixed"): WyCloudSearchResponse =
        cache.load<WyCloudSearchResponse>(PublicCacheOperation.SONG_SEARCH,"wy|native-v1|"+routeCacheSuffix,listOf(keyword,page,limit),
            {it.result?.songs?.isNotEmpty()==true},negative={it.isConfirmedEmptySongSearch()}) {
            withContext(Dispatchers.IO) {
                val r=wyOk(wy("/api/cloudsearch/pc",mapOf("s" to keyword,"type" to 1,"limit" to limit,"offset" to (page-1)*limit,"total" to true)))
                val result=r.optJSONObject("result") ?: throw NativeSourceException("网易云搜索响应结构异常")
                val songs=result.optJSONArray("songs") ?: throw NativeSourceException("网易云搜索响应结构异常")
                for(i in 0 until songs.length()) songs.optJSONObject(i)?.apply {
                    if(!has("ar")) put("ar",optJSONArray("artists")); if(!has("al")) put("al",optJSONObject("album")); if(!has("dt"))put("dt",optLong("duration"))
                }
                gson.fromJson(r.toString(),WyCloudSearchResponse::class.java)
            }
        }
    suspend fun searchKgPlaylists(keyword: String, page: Int, limit: Int): KgSearchPlaylistResponse = withContext(Dispatchers.IO) {
        val data = kgOk(kg("/v1/search/special", mapOf("albumhide" to "0", "iscorrection" to "1",
            "keyword" to keyword, "nocollect" to "0", "page" to page.toString(), "pagesize" to limit.toString(),
            "platform" to "AndroidFilter"), route = "complexsearch.kugou.com")).optJSONObject("data")
            ?: throw NativeSourceException("酷狗歌单搜索响应结构异常")
        check(data.optJSONArray("lists") != null && data.optInt("page") == page) { "酷狗歌单搜索分页响应异常" }
        gson.fromJson(data.toString(), KgSearchPlaylistResponse::class.java)
    }
    suspend fun kgPlaylistCategories(): KgPlaylistTagsApiResponse = withContext(Dispatchers.IO) {
        val data = gson.toJson(mapOf("tag_type" to "collection", "tag_id" to 0, "source" to 3))
        val response = kgOk(kg("/pubsongs/v1/get_tags_by_type", emptyMap(), data = data))
        check(response.optJSONArray("data") != null) { "酷狗歌单分类响应异常" }
        gson.fromJson(response.toString(), KgPlaylistTagsApiResponse::class.java)
    }
    suspend fun searchWyPlaylists(keyword: String, offset: Int, limit: Int): WyCloudSearchResponse = withContext(Dispatchers.IO) {
        val response = wyOk(wy("/api/cloudsearch/pc", mapOf("s" to keyword, "type" to 1000, "limit" to limit, "offset" to offset, "total" to true)))
        check(response.optJSONObject("result")?.optJSONArray("playlists") != null) { "网易歌单搜索响应结构异常" }
        gson.fromJson(response.toString(), WyCloudSearchResponse::class.java)
    }
    suspend fun wyPlaylistCategories(): WyPlaylistCategoriesResponse = withContext(Dispatchers.IO) {
        val response = wyOk(wy("/api/playlist/catalogue", emptyMap()))
        check(response.optJSONArray("sub") != null) { "网易歌单分类响应异常" }
        gson.fromJson(response.toString(), WyPlaylistCategoriesResponse::class.java)
    }
    suspend fun kgPlaylistDetail(ids: List<String>): KgPlaylistDetailApiResponse = withContext(Dispatchers.IO) {
        require(ids.isNotEmpty() && ids.size <= 100 && ids.distinct().size == ids.size)
        val body = gson.toJson(mapOf("data" to ids.map { mapOf("global_collection_id" to it) }, "userid" to 0, "token" to ""))
        val bytes = kgRawBytes("/v3/get_list_info", emptyMap(), route = "pubsongs.kugou.com", data = body)
        val dto = parseGson(bytes, KgPlaylistDetailApiResponse::class.java)
        kgOkStatus(dto.status, dto.errorCode)
        check(dto.data.size == ids.size && dto.data.map { it.globalCollectionId }.sorted() == ids.sorted() && dto.data.all { it.isPublic() }) { "歌单身份或公开性未确认" }
        dto
    }
    suspend fun kgPlaylistTracks(
        id: String,
        page: Int,
        size: Int,
        offsetOverride: Long? = null,
        skipProof: Boolean = false,
    ): KgPlaylistTrackAllApiResponse = withContext(Dispatchers.IO) {
        require(page in 1..10000 && size in 1..200)
        val offset = offsetOverride ?: (page - 1L) * size
        require(offset >= 0L)
        if (!skipProof) {
            val proof = kgPlaylistDetail(listOf(id)).data.single()
            check(proof.globalCollectionId == id)
        }
        val bytes = kgRawBytes(
            "/pubsongs/v2/get_other_list_file_nofilt",
            mapOf(
                "area_code" to "1",
                "begin_idx" to offset.toString(),
                "plat" to "1",
                "type" to "1",
                "mode" to "1",
                "personal_switch" to "1",
                "pagesize" to size.toString(),
                "global_collection_id" to id,
            ),
        )
        val dto = parseGson(bytes, KgPlaylistTrackAllApiResponse::class.java)
        kgOkStatus(dto.status, dto.errorCode)
        val data = requireNotNull(dto.data)
        check(data.beginIndex == offset && data.matchesOffset(offset, size)) { "歌单分页位置异常" }
        val info = data.listInfo
        if (!info?.globalCollectionId.isNullOrBlank()) check(info?.globalCollectionId == id && info.isPublic()) { "歌单身份或公开性变化" }
        dto
    }
    suspend fun wyPlaylistDetail(id: String): WyPlaylistDetailAuthorityResponse = withContext(Dispatchers.IO) {
        val r = wyOk(wy("/api/v6/playlist/detail", mapOf("id" to id, "n" to 100000, "s" to 0), cookie = ""))
        val dto = gson.fromJson(r.toString(), WyPlaylistDetailAuthorityResponse::class.java)
        val list = requireNotNull(dto.playlist)
        check(list.id?.toString() == id && list.privacy == 0 && list.cloudTrackCount == 0) { "歌单身份或公开性未确认" }
        dto
    }
    suspend fun wyPlaylistTracks(id: String, offset: Int, size: Int): WyPlaylistTrackAllResponse = withContext(Dispatchers.IO) {
        require(offset >= 0 && size in 1..200)
        val list = requireNotNull(wyPlaylistDetail(id).playlist)
        val ids = requireNotNull(list.trackIds).map { requireNotNull(it?.id).also { value -> require(value > 0) } }
        check(ids.size == list.trackCount) { "歌单完整曲目ID未确认" }
        val expected = ids.drop(offset).take(size)
        if (expected.isEmpty()) return@withContext WyPlaylistTrackAllResponse(emptyList(), 200)
        val r = wyOk(wy("/api/v3/song/detail", mapOf("c" to gson.toJson(expected.map { mapOf("id" to it) })), cookie = "", weapi = true))
        val dto = gson.fromJson(r.toString(), WyPlaylistTrackAllResponse::class.java)
        check(dto.songs?.map { it.id } == expected) { "歌单曲目ID或顺序异常" }
        dto
    }
    suspend fun kgPublicPlaylists(category: Int, page: Int, size: Int): TopPlaylistApiResponse = withContext(Dispatchers.IO) {
        val t = nowSec()
        val body = gson.toJson(mapOf("appid" to 1005, "mid" to mid, "clientver" to 20489, "platform" to "android", "clienttime" to t, "userid" to 0, "module_id" to 1, "page" to page, "pagesize" to size, "key" to NativeMusicCrypto.kgParamsKey(t), "special_recommend" to mapOf("withtag" to 1,"withsong" to 1,"sort" to 1,"ugc" to 1,"is_selected" to 0,"withrecommend" to 1,"area_code" to 1,"categoryid" to category), "req_multi" to 1, "retrun_min" to 5, "return_special_falg" to 1))
        val r = kgOk(kg("/v2/special_recommend", emptyMap(), route = "specialrec.service.kugou.com", data = body))
        check(r.optJSONObject("data")?.optJSONArray("special_list") != null) { "歌单推荐分页响应未确认" }
        gson.fromJson(r.toString(), TopPlaylistApiResponse::class.java)
    }
    suspend fun wyPublicPlaylists(category: String, page: Int, size: Int): WyCategoryPlaylistsResponse = withContext(Dispatchers.IO) {
        val r = wyOk(wy("/api/playlist/list", mapOf("cat" to category,"order" to "hot","limit" to size,"offset" to (page-1)*size,"total" to true), weapi = true))
        check(r.optJSONArray("playlists") != null)
        gson.fromJson(r.toString(), WyCategoryPlaylistsResponse::class.java)
    }
    suspend fun kgPublicNewSongs(): List<NewSongInfo> = withContext(Dispatchers.IO) {
        val r = kgOk(kg("/musicadservice/container/v1/newsong_publish", emptyMap(), data = gson.toJson(mapOf("rank_id" to 21608,"userid" to 0,"page" to 1,"pagesize" to 30,"tags" to emptyList<String>()))))
        val rows = requireNotNull(r.optJSONArray("data"))
        (0 until rows.length()).map { gson.fromJson(rows.getJSONObject(it).toString(), NewSongInfo::class.java) }
    }
    suspend fun wyPublicRecommendations(limit: Int): WyPersonalizedPlaylistResponse = withContext(Dispatchers.IO) {
        val r = wyOk(wy("/api/personalized/playlist", mapOf("limit" to limit,"total" to true,"n" to 1000), weapi = true))
        check(r.optJSONArray("result") != null)
        gson.fromJson(r.toString(), WyPersonalizedPlaylistResponse::class.java)
    }
    suspend fun wyPublicNewSongs(limit: Int, anonymous: Boolean = false): WyPersonalizedNewSongResponse = withContext(Dispatchers.IO) {
        val r = wyOk(wy("/api/personalized/newsong", mapOf("type" to "recommend","limit" to limit,"areaId" to 0), cookie = if (anonymous) "" else null, weapi = true))
        check(r.optJSONArray("result") != null)
        gson.fromJson(r.toString(), WyPersonalizedNewSongResponse::class.java)
    }
    /** Hash 权威查询只提供音频字段；使用官方搜索补全，必须再按原 Hash 精确匹配。 */
    internal suspend fun exactKgHash(type: SongType, id: String, suffix: String, fresh: Boolean, guard: () -> Unit): SongInfo {
        require(type == SongType.KG || type == SongType.KGL)
        require(id.matches(Regex("[a-fA-F0-9]{32}"))) { "无效歌曲Hash" }
        val hash = id.lowercase(java.util.Locale.ROOT)
        val session = accounts.get().captureGeneral(type)
        val profile = if (type == SongType.KGL && session != null) KgProtocolProfile.KL else KgProtocolProfile.KG
        val hashCookie = session?.cookie.orEmpty()
        val result = cache.load<SongInfo>(PublicCacheOperation.METADATA, "${type.toCanonicalSource()}|kg|hash-v4|$suffix", listOf(hash),
            { it.type == type && it.id.equals(hash, true) && it.name.isNotBlank() }, forceRefresh = fresh) {
            val audio = withContext(Dispatchers.IO) {
                val t = System.currentTimeMillis()
                val body = gson.toJson(mapOf("appid" to profile.appid.toInt(), "clienttime" to t, "clientver" to profile.clientver.toInt(),
                    "data" to listOf(mapOf("hash" to hash, "audio_id" to 0)), "dfid" to "-",
                    "key" to NativeMusicCrypto.md5(profile.appid + profile.androidSalt + profile.clientver + t), "mid" to mid))
                val raw = kgOk(kg("/v1/audio/audio", emptyMap(), route = "kmr.service.kugou.com", data = body, profile = profile, cookie = hashCookie))
                val rows = raw.getJSONArray("data")
                (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                    .singleOrNull { it.optString("hash").equals(hash, true) } ?: error("未找到指定歌曲")
            }
            val keyword = audio.optString("audio_name").trim()
            val durationMs = audio.optString("timelength").toLongOrNull()?.takeIf { it > 0 }
            check(keyword.isNotBlank()) { "歌曲信息不完整" }
            guard()
            val rows = searchKgInternal(keyword, 1, 30, "hash-v4|$suffix", profile, fresh, guard, hashCookie).lists
            guard()
            val song = KgExactHashMapper.resolve(type, hash, rows, durationMs)
            guard()
            song
        }
        guard()
        if (session != null) check(accounts.get().isCurrent(session)) { "Music source account changed" }
        return result.copy(id = id)
    }

    suspend fun exact(song:SongInfo):SongInfo? {
        if(song.type==SongType.KG) {
            val rows=searchKg(listOf(song.name,song.artist).filter(String::isNotBlank).joinToString(" "),1,20).lists
            return rows.firstOrNull { row -> listOf(row.fileHash,row.hqFileHash,row.sqFileHash,row.resFileHash,row.superFileHash).any { it.equals(song.id,true) } }
                ?.toSearchTrackRow()?.toSongInfo()?.copy(id=song.id)
        }
        if(song.type!=SongType.WY) return null
        return exactWy(song.id)
    }
    suspend fun exactWy(songId: String, suffix: String = "fixed", fresh: Boolean = false, guard: () -> Unit = {}): SongInfo? {
        val id = songId.toLongOrNull()?.takeIf { it > 0 && it.toString() == songId } ?: return null
        val result=cache.load<WySongDto>(PublicCacheOperation.METADATA,"wy|native-v1|detail|$suffix",listOf(id),{it.id==id}, forceRefresh = fresh) {
            withContext(Dispatchers.IO) {
                val r=wyOk(wy("/api/v3/song/detail",mapOf("c" to gson.toJson(listOf(mapOf("id" to id)))),weapi=true))
                val songs=r.optJSONArray("songs") ?: throw NativeSourceException("网易云歌曲详情为空")
                val item=(0 until songs.length()).mapNotNull { songs.optJSONObject(it) }.firstOrNull { it.optLong("id")==id }
                    ?: throw NativeSourceException("未找到指定歌曲")
                guard()
                gson.fromJson(item.toString(),WySongDto::class.java)
            }
        }
        guard()
        return result.toSearchTrackRow()?.toSongInfo()
    }
    suspend fun kgMixMetadata(id: String): KgKrmAudioResponse = withContext(Dispatchers.IO) {
        val numeric = id.toLongOrNull()?.takeIf { it > 0 && it.toString() == id } ?: error("无效混合歌曲ID")
        val body = gson.toJson(mapOf("data" to listOf(mapOf("entity_id" to numeric)), "fields" to "album_info,base,authors.base,audio_info,extra"))
        val response = kgOk(kg("/kmr/v2/audio", emptyMap(), route = "openapi.kugou.com", data = body, kgTid = 238))
        val dto = gson.fromJson(response.toString(), KgKrmAudioResponse::class.java)
        check(dto.data.orEmpty().any { it.itemStatus == 1 && it.base?.albumAudioId == id }) { "酷狗歌曲元数据ID不一致" }
        dto
    }
    internal suspend fun kgPublicTopCard(cardId: Int): cn.partialy.pm.model.TopCardApiResponse = withContext(Dispatchers.IO) {
        require(cardId in 3..5)
        val t = System.currentTimeMillis()
        val fakem = "60f7ebf1f812edbac3c63a7310001701760f"
        val body = gson.toJson(mapOf("appid" to 1005, "clientver" to 20489, "platform" to "android",
            "clienttime" to t, "userid" to 0, "key" to NativeMusicCrypto.kgParamsKey(t.toString()),
            "fakem" to fakem, "area_code" to 1, "mid" to mid, "uuid" to "-", "client_playlist" to emptyList<String>(),
            "u_info" to "a0c35cd40af564444b5584c2754dedec"))
        val raw = kgOk(kg("/singlecardrec.service/v1/single_card_recommend",
            mapOf("card_id" to cardId.toString(), "fakem" to fakem, "area_code" to "1", "platform" to "ios"), data = body))
        val data = raw.getJSONObject("data")
        check(data.getInt("card_id") == cardId && data.getJSONArray("song_list").length() == data.getInt("song_list_size"))
        gson.fromJson(raw.toString(), cn.partialy.pm.model.TopCardApiResponse::class.java)
    }

    /** Verified anonymous public artist/album endpoints only. */
    internal suspend fun publicArtistRead(source: SongType, path: String, params: Map<String, String>): JsonObject = withContext(Dispatchers.IO) {
        val id = params["id"].orEmpty()
        if (path != "search" && path != "cloudSearch") require(id.matches(Regex("[1-9][0-9]{0,19}")))
        val page = params["page"]?.toIntOrNull() ?: 1
        val offset = params["offset"]?.toIntOrNull() ?: 0
        val size = (params["pagesize"] ?: params["limit"])?.toIntOrNull() ?: 30
        require(page in 1..100000 && offset >= 0 && size in 1..100)
        val fields = "album_id,album_name,publish_date,sizable_cover,intro,language,is_publish,heat,type,quality,authors,exclusive,author_name,trans_param"
        val raw = when (source) {
            SongType.KG -> kgOk(when (path) {
                "search" -> {
                    require(params["type"] == "author" && !params["keywords"].isNullOrBlank())
                    kg("/v1/search/author", mapOf("albumhide" to "0", "iscorrection" to "1", "keyword" to params.getValue("keywords"), "nocollect" to "0", "page" to "$page", "pagesize" to "$size", "platform" to "AndroidFilter"), route = "complexsearch.kugou.com")
                }
                "artist/detail" -> kg("/kmr/v3/author", emptyMap(), route = "openapi.kugou.com", data = gson.toJson(mapOf("author_id" to id)), kgTid = 36)
                "artist/audios/new" -> kg("/openapi/kmr/v2/audio_group/author", mapOf("author_id" to id, "area_code" to "all", "sort" to if (params["sort"] == "hot") "1" else "2", "page" to "$page", "pagesize" to "$size", "replace_api_version" to "1", "mvdata_need" to "1", "show_audio_honor" to "1", "show_audio_tag" to "1", "replace_need" to "1"), kgTid = 36)
                "artist/honour" -> kg("/v1/query_singer_honour_detail", mapOf("singer_id" to id, "pagesize" to "30", "page" to "1"), host = "h5activity.kugou.com", data = "{}")
                "artist/albums" -> kg("/kmr/v1/author/albums", emptyMap(), route = "openapi.kugou.com", data = gson.toJson(mapOf("author_id" to id, "pagesize" to size, "page" to page, "sort" to 1, "category" to 1, "area_code" to "all")), kgTid = 36)
                "album/detail" -> kg("/kmr/v2/albums", emptyMap(), route = "openapi.kugou.com", data = gson.toJson(mapOf("data" to listOf(mapOf("album_id" to id)), "is_buy" to 0, "fields" to fields)), kgTid = 255)
                "album/songs" -> kg("/v1/album_audio/lite", emptyMap(), route = "openapi.kugou.com", data = gson.toJson(mapOf("album_id" to id, "is_buy" to "", "page" to page, "pagesize" to size)), kgTid = 255)
                else -> error("未验证的酷狗歌手接口")
            })
            SongType.WY -> wyOk(when (path) {
                "cloudSearch" -> {
                    require(params["type"] == "100" && !params["keywords"].isNullOrBlank())
                    wy("/api/cloudsearch/pc", mapOf("s" to params.getValue("keywords"), "type" to 100, "limit" to size, "offset" to offset, "total" to true))
                }
                "artist/detail" -> wy("/api/artist/head/info/get", mapOf("id" to id))
                "artist/songs" -> wy("/api/v1/artist/songs", mapOf("id" to id, "private_cloud" to "false", "work_type" to 1, "order" to if (params["order"] == "hot") "hot" else "time", "offset" to offset, "limit" to size))
                "artist/album" -> wy("/api/artist/albums/$id", mapOf("limit" to size, "offset" to offset, "total" to true), weapi = true)
                "artist/desc" -> wy("/api/artist/introduction", mapOf("id" to id), weapi = true)
                "artist/follow/count" -> wy("/api/artist/follow/count/get", mapOf("id" to id), weapi = true)
                "album" -> wy("/api/v1/album/$id", emptyMap(), weapi = true)
                else -> error("未验证的网易云歌手接口")
            })
            else -> error("不支持的音源")
        }
        // Reject a missing payload or mismatched resource instead of caching an empty success.
        if (source == SongType.KG) when (path) {
            "search" -> raw.getJSONObject("data").getJSONArray("lists")
            "artist/detail" -> check(raw.getJSONObject("data").getString("author_id") == id)
            "artist/audios/new", "album/songs" -> raw.getJSONObject("data").getJSONArray("songs")
            "artist/albums" -> raw.getJSONArray("data")
            "artist/honour" -> raw.getJSONObject("data").getJSONArray("info_list")
            "album/detail" -> check(raw.getJSONArray("data").let { it.length() == 1 && it.getJSONObject(0).getString("album_id") == id })
        } else when (path) {
            "cloudSearch" -> raw.getJSONObject("result").getJSONArray("artists")
            "artist/detail" -> check(raw.getJSONObject("data").getJSONObject("artist").getString("id") == id)
            "artist/songs" -> raw.getJSONArray("songs")
            "artist/album" -> { check(raw.getJSONObject("artist").getString("id") == id); raw.getJSONArray("hotAlbums") }
            "artist/desc" -> raw.getJSONArray("introduction")
            "artist/follow/count" -> raw.getJSONObject("data").getLong("fansCnt")
            "album" -> { check(raw.getJSONObject("album").getString("id") == id); raw.getJSONArray("songs") }
        }
        gson.fromJson(raw.toString(), JsonObject::class.java)
    }

    suspend fun kgArtistMetadata(id: String): KgArtistDetailResponse = withContext(Dispatchers.IO) {
        require(id.matches(Regex("[1-9][0-9]{0,19}")))
        val response = kgOk(kg("/kmr/v3/author", emptyMap(), route = "openapi.kugou.com", data = gson.toJson(mapOf("author_id" to id)), kgTid = 36))
        val dto = gson.fromJson(response.toString(), KgArtistDetailResponse::class.java)
        check(dto.data?.authorId == id) { "酷狗歌手ID不一致" }
        dto
    }
    suspend fun lyricVariants(song: SongInfo, routeCacheSuffix: String = "fixed"): LyricVariants {
        if (song.type != SongType.KG && song.type != SongType.KGL && song.type != SongType.WY) return LyricVariants.EMPTY
        val sourceKey = song.type.toCanonicalSource()
        return cache.load<LyricVariants>(
            PublicCacheOperation.LYRICS,
            "$sourceKey|native-v1|lyric-variants|$routeCacheSuffix",
            listOf(song.id),
            valid = { it.word != null || it.line != null },
        ) {
            withContext(Dispatchers.IO) {
                if (song.type == SongType.KG || song.type == SongType.KGL) {
                    val lite = song.type == SongType.KGL
                    val session = accounts.get().captureGeneral(song.type)
                    val profile = if (lite && session != null) KgProtocolProfile.KL else KgProtocolProfile.KG
                    val lyricCookie = session?.cookie.orEmpty()
                    val albumAudioId = song.kgMixSongId ?: song.musicServiceExtra?.get("album_audio_id") ?: "0"
                    val q = kg(
                        "/v1/search",
                        mapOf(
                            "album_audio_id" to albumAudioId,
                            "appid" to profile.appid,
                            "clientver" to profile.clientver,
                            "duration" to (song.durationMs ?: 0L).toString(),
                            "hash" to song.id,
                            "keyword" to "",
                            "lrctxt" to "1",
                            "man" to "no",
                        ),
                        host = "lyrics.kugou.com",
                        cookie = lyricCookie, profile = profile, clear = true,
                    )
                    if (q.optInt("status") != 200) throw NativeSourceException("酷狗歌词搜索失败")
                    val c = q.optJSONArray("candidates")?.optJSONObject(0) ?: return@withContext LyricVariants.EMPTY
                    val cid = c.optString("id")
                    val accesskey = c.optString("accesskey")
                    if (cid.isBlank() || accesskey.isBlank()) return@withContext LyricVariants.EMPTY

                    fun fetchFmt(fmt: String, expectedFormat: LyricFormat, tag: String): RawLyric? {
                        val v = runCatching {
                            kg(
                                "/download",
                                mapOf("ver" to "1", "client" to "android", "id" to cid, "accesskey" to accesskey, "fmt" to fmt, "charset" to "utf8"),
                                host = "lyrics.kugou.com", cookie = lyricCookie, profile = profile,
                            )
                        }.getOrNull() ?: return null
                        if (v.optInt("status") != 200) return null
                        val content = v.optString("content")
                        if (content.isBlank()) return null
                        return if (v.optInt("contenttype") == 0) {
                            RawLyric(NativeMusicCrypto.decodeKrc(content), LyricFormat.KRC, tag)
                        } else {
                            RawLyric(Base64.getDecoder().decode(content).toString(Charsets.UTF_8), expectedFormat, tag)
                        }
                    }

                    val krc = fetchFmt("krc", LyricFormat.KRC, "native_kg_krc")
                    val lrc = fetchFmt("lrc", LyricFormat.LRC, "native_kg_lrc")
                    val validKrc = krc?.takeIf { LyricParser.parseContent(it).hasWordTiming }
                    val validLrc = lrc?.takeIf { LyricParser.parseContent(it).hasLyrics }
                    val mergedLrc = if (validKrc == null && krc != null && validLrc != null) {
                        val krcParsed = LyricParser.parseContent(krc)
                        if (krcParsed.hasSecondaryLyric) {
                            validLrc.copy(
                                translatedText = krcParsed.lines.joinToString("\n") { line ->
                                    "[%02d:%02d.%03d]%s".format(
                                        line.startTime / 60_000L,
                                        (line.startTime % 60_000L) / 1000L,
                                        line.startTime % 1000L,
                                        line.translatedText.orEmpty(),
                                    )
                                }.takeIf { krcParsed.hasTranslation },
                                romanText = krcParsed.lines.joinToString("\n") { line ->
                                    "[%02d:%02d.%03d]%s".format(
                                        line.startTime / 60_000L,
                                        (line.startTime % 60_000L) / 1000L,
                                        line.startTime % 1000L,
                                        line.romanText.orEmpty(),
                                    )
                                }.takeIf { krcParsed.hasRomanization },
                            )
                        } else validLrc
                    } else validLrc
                    LyricVariants(word = validKrc, line = mergedLrc ?: validLrc)
                } else {
                    val v = wyOk(wy("/api/song/lyric/v1", mapOf("id" to song.id, "cp" to false, "tv" to 0, "lv" to 0, "rv" to 0, "kv" to 0, "yv" to 0, "ytv" to 0, "yrv" to 0)))
                    fun field(k: String) = v.optJSONObject(k)?.optString("lyric")?.takeIf(String::isNotBlank)
                    val yrc = field("yrc")?.let { RawLyric(it, LyricFormat.YRC, "native_wy", field("ytlrc") ?: field("tlyric"), field("yromalrc") ?: field("romalrc")) }
                    val lrc = field("lrc")?.let { RawLyric(it, LyricFormat.LRC, "native_wy", field("tlyric"), field("romalrc")) }
                    LyricVariants(word = yrc, line = lrc)
                }
            }
        }
    }

    suspend fun lyrics(song: SongInfo, routeCacheSuffix: String = "fixed"): RawLyric? {
        val variants = lyricVariants(song, routeCacheSuffix)
        return variants.word ?: variants.line
    }
    internal suspend fun queryKgDownloadQualities(
        hash: String,
        albumId: String?,
        albumAudioId: String?,
        profile: KgProtocolProfile,
        routeCacheSuffix: String = "fixed",
    ): List<JsonObject> {
        val cleanHash = hash.trim().lowercase(java.util.Locale.ROOT)
        val rawStr = cache.load<String>(
            PublicCacheOperation.METADATA,
            "${profile.source}|native-v2|quality-info|$routeCacheSuffix",
            listOf(cleanHash, albumId.orEmpty(), albumAudioId.orEmpty()),
            valid = { it.isNotBlank() },
        ) {
            withContext(Dispatchers.IO) {
                val resItem = JSONObject()
                    .put("album_audio_id", albumAudioId?.toLongOrNull() ?: 0L)
                    .put("album_id", albumId.orEmpty())
                    .put("hash", cleanHash)
                    .put("id", 0)
                    .put("name", "")
                    .put("page_id", 0)
                    .put("type", "audio")
                val bodyJson = JSONObject()
                    .put("appid", profile.appid.toIntOrNull() ?: 1005)
                    .put("area_code", "1")
                    .put("behavior", "play")
                    .put("clientver", profile.clientver)
                    .put("need_hash_offset", 1)
                    .put("relate", 1)
                    .put("qualities", org.json.JSONArray(KG_QUERY_QUALITIES))
                    .put("resource", org.json.JSONArray().put(resItem))
                    .put("token", "")
                    .put("userid", "0")
                    .put("vip", 0)
                    .toString()
                val root = kgOk(
                    kg(
                        "/v2/get_res_privilege/lite",
                        emptyMap(),
                        route = "media.store.kugou.com",
                        data = bodyJson,
                        profile = profile,
                    ),
                )
                val relate = root.optJSONArray("data")?.optJSONObject(0)?.optJSONArray("relate_goods")
                    ?: org.json.JSONArray()
                val out = org.json.JSONArray()
                for (i in 0 until relate.length()) {
                    val g = relate.optJSONObject(i) ?: continue
                    val q = g.optString("quality").trim()
                    if (!q.matches(Regex("[a-z0-9_]{1,32}"))) continue
                    val info = g.optJSONObject("info")
                    val size = info?.optLong("filesize") ?: 0L
                    if (size <= 0L) continue
                    val item = JSONObject()
                        .put("quality", q)
                        .put("exists", true)
                        .put("size", size)
                    val br = info?.optLong("bitrate") ?: 0L
                    if (br > 0L) item.put("bitrate", br)
                    val ext = info?.optString("extname").orEmpty().trim()
                    if (ext.isNotEmpty()) item.put("extname", ext)
                    out.put(item)
                }
                out.toString()
            }
        }
        val arr = org.json.JSONArray(rawStr)
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { gson.fromJson(it.toString(), JsonObject::class.java) }
        }
    }

    private companion object {
        private val KG_QUERY_QUALITIES = listOf(
            "128", "320", "flac", "high",
            "viper_atmos", "viper_clear", "viper_tape", "viper_hifi",
            "dolby", "multichannel", "acappella", "super",
        )
    }

    internal suspend fun queryWyDownloadQualities(
        songId: String,
        routeCacheSuffix: String = "fixed",
    ): List<JsonObject> {
        val numericId = songId.trim().toLongOrNull() ?: return emptyList()
        val rawStr = cache.load<String>(
            PublicCacheOperation.METADATA,
            "wy|native-v1|quality-info|$routeCacheSuffix",
            listOf(numericId),
            valid = { it.isNotBlank() },
        ) {
            withContext(Dispatchers.IO) {
                val root = wyOk(wy("/api/song/music/detail/get", mapOf("songId" to numericId)))
                val data = root.optJSONObject("data") ?: JSONObject()
                val mapping = listOf(
                    "l" to "standard",
                    "m" to "higher",
                    "h" to "exhigh",
                    "sq" to "lossless",
                    "hr" to "hires",
                    "je" to "jyeffect",
                    "sk" to "sky",
                    "db" to "dolby",
                    "jm" to "jymaster",
                    "vi" to "vivid",
                )
                val out = org.json.JSONArray()
                for ((field, quality) in mapping) {
                    val obj = data.optJSONObject(field) ?: continue
                    val size = obj.optLong("size", 0L)
                    if (size <= 0L) continue
                    val item = JSONObject()
                        .put("quality", quality)
                        .put("exists", true)
                        .put("size", size)
                    val br = obj.optLong("br", 0L)
                    if (br > 0L) item.put("bitrate", br)
                    out.put(item)
                }
                out.toString()
            }
        }
        val arr = org.json.JSONArray(rawStr)
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { gson.fromJson(it.toString(), JsonObject::class.java) }
        }
    }

    internal suspend fun kgComments(
        mixSongId: String,
        page: Int,
        pageSize: Int,
        specialChildId: String? = null,
        parentId: String? = null,
        cookie: String = "",
        lite: Boolean = false,
    ): JsonObject = withContext(Dispatchers.IO) {
        val profile = if (lite && cookie.isNotBlank()) KgProtocolProfile.KL else KgProtocolProfile.KG
        val raw = if (parentId.isNullOrBlank()) {
            kg(
                "/v1/cmtlist",
                mapOf(
                    "code" to "fc4be23b4e972707f36b8a828a93ba8a",
                    "extdata" to mixSongId,
                    "mixsongid" to mixSongId,
                    "p" to page.toString(),
                    "pagesize" to pageSize.toString(),
                    "ver" to "10",
                    "show_classify" to "0",
                    "show_hotword_list" to "0",
                ),
                route = "m.comment.service.kugou.com",
                cookie = cookie, profile = profile, privateRead = cookie.isNotBlank(),
            )
        } else {
            kg(
                "/v1/replylist",
                mapOf(
                    "code" to "fc4be23b4e972707f36b8a828a93ba8a",
                    "childrenid" to specialChildId.orEmpty(),
                    "tid" to parentId,
                    "p" to page.toString(),
                    "pagesize" to pageSize.toString(),
                ),
                route = "m.comment.service.kugou.com",
                cookie = cookie, profile = profile, privateRead = cookie.isNotBlank(),
            )
        }
        gson.fromJson(raw.toString(), JsonObject::class.java)
    }

    internal suspend fun wyComments(
        songId: String,
        sortUpstream: Int,
        page: Int,
        pageSize: Int,
        cursor: String?,
        cookie: String = "",
        parentId: String? = null,
    ): JsonObject = withContext(Dispatchers.IO) {
        val raw = if (parentId.isNullOrBlank()) {
            val map = cookies(cookie).toMutableMap()
            map["os"] = "android"
            map["appver"] = "9.6.22"
            val effectiveCookie = map.entries.joinToString("; ") { "${it.key}=${it.value}" }
            wy(
                "/api/v2/resource/comments",
                wyCommentListParams(songId, sortUpstream, page, pageSize, cursor),
                cookie = effectiveCookie, privateRead = cookie.isNotBlank(),
            )
        } else {
            wy(
                "/api/resource/comment/floor/get",
                mapOf(
                    "threadId" to "R_SO_4_$songId",
                    "parentCommentId" to parentId,
                    "limit" to pageSize,
                    "time" to (cursor?.toLongOrNull() ?: -1L),
                ),
                cookie = cookie, privateRead = cookie.isNotBlank(),
            )
        }
        gson.fromJson(raw.toString(), JsonObject::class.java)
    }

    internal suspend fun wyCommentAccountId(cookie: String): String? = withContext(Dispatchers.IO) {
        val result = wy("/api/nuser/account/get", emptyMap(), cookie, weapi = true, privateRead = true)
        if (result.optInt("code") == 200) result.optJSONObject("account")?.optString("id")?.takeIf { it.matches(Regex("[1-9][0-9]{0,18}")) } else null
    }

    internal fun kgCloud(path:String,data:Any,cookie:String,onCall:((Call)->Unit)?=null):JSONObject{
        val boundCookie=bindKgPersonalCookie(KgProtocolProfile.KG,cookie);val c=kgSession(boundCookie);require(c.getValue("token").isNotBlank()&&c.getValue("userid")!="0"){"请先登录酷狗"}
        val key=NativeMusicCrypto.randomText(6,"abcdefghijklmnopqrstuvwxyz0123456789");val t=nowSec()
        val payload=NativeMusicCrypto.kgCloudEncrypt(gson.toJson(data),key)
        val p=NativeMusicCrypto.kgCloudRsa(gson.toJson(linkedMapOf("aes" to key,"uid" to c.getValue("userid"),"token" to c.getValue("token"))))
        val params=mapOf("clienttime" to t,"mid" to c.getValue("mid"),"key" to NativeMusicCrypto.kgParamsKey(t),
            "clientver" to NativeMusicCrypto.KG_VERSION.toString(),"appid" to NativeMusicCrypto.KG_APP_ID.toString(),"p" to p)
        val bytes=execute(request(("https://mcloudservice.kugou.com"+path).toHttpUrl(),params,payload.toRequestBody("application/octet-stream".toMediaType()),
            mapOf("dfid" to c.getValue("dfid"),"mid" to c.getValue("mid"),"clienttime" to t,"Cookie" to boundCookie)),onCall=onCall,privateRead=true)
        val decoded=try{JSONObject(NativeMusicCrypto.kgCloudDecrypt(bytes,key))}catch(_:Exception){json(bytes)}
        return kgOk(decoded)
    }
    internal fun downloadMedia(source: String, url: String, expected: Long?, file: java.io.File, guard: () -> Unit) {
        val allowed = if (source == "kg") listOf("kugou.com","kugou.net") else listOf("126.net","127.net","163.com")
        val target = url.toHttpUrl()
        require(target.username.isEmpty() && target.password.isEmpty() &&
            allowed.any { target.host == it || target.host.endsWith("."+it) }) { "云盘下载地址不受信任" }
        val limit = 512L * 1024 * 1024
        require(expected == null || expected in 1..limit)
        // Some authenticated upstream CDN links are HTTP-only. No cookie, account token or authorization is forwarded.
        val client = mediaTransferHttp.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
        guard()
        client.newCall(Request.Builder().url(target).get().build()).execute().use { r ->
            check(r.isSuccessful && r.code == 200) { "云盘文件下载失败" }
            val body = requireNotNull(r.body)
            check(body.contentType()?.let { it.type != "text" && it.subtype != "json" } != false) { "无效音频响应" }
            val declared = body.contentLength()
            require(declared <= limit)
            var size = 0L
            body.byteStream().use { input -> file.outputStream().use { output ->
                val buffer = ByteArray(32768)
                while (true) {
                    guard()
                    val count = input.read(buffer); if (count < 0) break
                    size += count; require(size <= limit); output.write(buffer,0,count)
                }
            } }
            guard()
            check(size > 0 && (declared < 0 || size == declared) && (expected == null || size == expected)) { "下载文件不完整" }
        }
    }

    internal fun cloud(source:String,path:String,params:Map<String,String>,cookie:String):JSONObject {
        if(source=="kg") return when(path){
            "user/cloud" -> kgCloud("/v1/get_list",mapOf("page" to params.getValue("page"),"pagesize" to params.getValue("pagesize"),"getkmr" to 1),cookie)
            "user/cloud/url" -> {
                val hash=params.getValue("hash").lowercase(java.util.Locale.ROOT)
                kgOk(kg("/bsstrackercdngz/v2/query_musicclound_url",mapOf("hash" to hash,"ssa_flag" to "is_fromtrack","version" to "20102","ssl" to "0",
                    "album_audio_id" to (params["album_audio_id"]?:"0"),"pid" to "20026","audio_id" to (params["audio_id"]?:"0"),"kv_id" to "2",
                    "key" to NativeMusicCrypto.kgCloudKey(hash),"bucket" to "musicclound","name" to params["name"].orEmpty(),"with_res_tag" to "0"),cookie))
            }
            "user/cloud/del" -> {
                val ids=params.getValue("fileid").split(",");val albums=params["album_audio_id"].orEmpty().split(",")
                kgCloud("/v1/del_files",mapOf("data" to ids.mapIndexed { i,id -> mapOf("kv_id" to (id.toLongOrNull() ?: id),"album_audio_id" to (albums.getOrNull(i)?.toLongOrNull()?:0L)) }),cookie)
            }
            else -> error("不支持的酷狗云盘操作")
        }
        require(source=="wy"&&cookies(cookie)["MUSIC_U"]?.isNotBlank()==true){"请先登录网易云"}
        return when(path){
            "user/cloud" -> wyOk(wy("/api/v1/cloud/get",mapOf("limit" to params.getValue("limit").toInt(),"offset" to params.getValue("offset").toInt()),cookie,true))
            "song/url" -> wyOk(wy("/api/song/enhance/player/url",mapOf("ids" to gson.toJson(listOf(params.getValue("id"))),"br" to params.getValue("br").toInt()),cookie))
            "user/cloud/del" -> wyOk(wy("/api/cloud/del",mapOf("songIds" to listOf(params.getValue("id"))),cookie,true))
            else -> error("不支持的网易云盘操作")
        }
    }
}

internal fun wyCommentListParams(
    songId: String, sortUpstream: Int, page: Int, pageSize: Int, cursor: String?,
): Map<String, Any> {
    val offset = (page - 1L) * pageSize
    val (sortType, requestCursor) = when (sortUpstream) {
        1 -> 99 to offset
        2 -> 2 to "normalHot#$offset"
        else -> 3 to (cursor ?: "0")
    }
    return mapOf(
        "threadId" to "R_SO_4_$songId", "pageNo" to page, "pageSize" to pageSize,
        "sortType" to sortType, "cursor" to requestCursor,
    )
}
