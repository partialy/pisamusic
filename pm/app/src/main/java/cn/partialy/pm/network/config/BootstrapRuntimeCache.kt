package cn.partialy.pm.network.config

import android.content.Context
import android.content.SharedPreferences
import cn.partialy.pm.model.BootstrapBatchDownloadConfig
import cn.partialy.pm.model.BootstrapConfigData
import cn.partialy.pm.model.BootstrapEndpoints
import cn.partialy.pm.model.GatewaySignConfig
import cn.partialy.pm.model.BootstrapLoggingPolicyDto
import cn.partialy.pm.model.BootstrapMusicService
import cn.partialy.pm.model.BootstrapMusicSources
import cn.partialy.pm.model.BootstrapPlaybackQuality
import cn.partialy.pm.model.BootstrapPlaybackSourceFallback
import cn.partialy.pm.model.BootstrapUserPermissions
import cn.partialy.pm.model.ClientRequestCachePolicy
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.json.JSONArray
import org.json.JSONObject

internal object BootstrapPermissionCacheCodec {
    private val gson = Gson()

    fun encode(permissions: BootstrapUserPermissions): String = gson.toJson(permissions)

    fun decode(raw: String): BootstrapUserPermissions? = runCatching {
        val json = JsonParser.parseString(raw).asJsonObject
        val permissions = gson.fromJson(json, BootstrapUserPermissions::class.java)
        val downloadEnabled = json.get("downloadEnabled")?.takeIf { it.isJsonPrimitive }?.asString
        permissions.copy(downloadEnabled = !downloadEnabled.equals("false", ignoreCase = true))
    }.getOrNull()
}

/**
 * 最近一次在线成功下发的 Bootstrap 运行时配置及主动本地模式标记的持久化抽象。
 * 供进程被系统回收后跳过启动页直接重建 Activity / Service 时秒恢复音乐网关地址与签名配置。
 */
interface BootstrapRuntimeCache {
    fun readBootstrap(): BootstrapConfigData?
    fun saveBootstrap(data: BootstrapConfigData)
    fun readExplicitLocalMode(): Boolean
    fun setExplicitLocalMode(enabled: Boolean)
}

class NoOpBootstrapRuntimeCache : BootstrapRuntimeCache {
    override fun readBootstrap(): BootstrapConfigData? = null
    override fun saveBootstrap(data: BootstrapConfigData) = Unit
    override fun readExplicitLocalMode(): Boolean = false
    override fun setExplicitLocalMode(enabled: Boolean) = Unit
}

class BootstrapRuntimePrefs private constructor(
    private val preferences: SharedPreferences,
) : BootstrapRuntimeCache {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    override fun readBootstrap(): BootstrapConfigData? = synchronized(PROCESS_LOCK) {
        val raw = preferences.getString(KEY_BOOTSTRAP_JSON, null)?.takeIf { it.isNotBlank() }
            ?: return@synchronized null
        return@synchronized runCatching {
            val root = JSONObject(raw)
            val sign = readGatewaySign(root)
            val endpointsObj = root.optJSONObject("endpoints") ?: return@synchronized null
            val endpoints = BootstrapEndpoints(
                kgBaseUrl = endpointsObj.optString("kgBaseUrl").trim(),
                wyBaseUrl = endpointsObj.optString("wyBaseUrl").trim(),
                proxyBaseUrl = endpointsObj.optString("proxyBaseUrl").trim(),
                kwBaseUrl = endpointsObj.optString("kwBaseUrl").trim(),
                kgSongUrl = endpointsObj.optString("kgSongUrl").trim(),
                wySongUrl = endpointsObj.optString("wySongUrl").trim(),
                wySongUrlV1 = endpointsObj.optString("wySongUrlV1").trim(),
                msBaseUrl = endpointsObj.optString("msBaseUrl").trim().takeIf(String::isNotEmpty),
            )
            if (!endpoints.hasAllHttpUrls()) return@synchronized null
            val batchDownloadObj = root.optJSONObject("batchDownload")
            val batchDownload = batchDownloadObj?.let { obj ->
                val standardMax = if (obj.has("standardMax") && !obj.isNull("standardMax")) obj.optInt("standardMax") else null
                val vipLevelObj = obj.optJSONObject("vipLevelMax")
                val vipLevelMax = vipLevelObj?.let { levels ->
                    buildMap {
                        val keys = levels.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val value = levels.optInt(key, -1)
                            if (value > 0) put(key, value)
                        }
                    }
                }
                BootstrapBatchDownloadConfig(
                    standardMax = standardMax,
                    vipLevelMax = vipLevelMax,
                )
            }
            BootstrapConfigData(
                version = root.optString("version").takeIf { it.isNotBlank() },
                updatedAt = if (root.has("updatedAt") && !root.isNull("updatedAt")) root.optLong("updatedAt") else null,
                endpoints = endpoints,
                gatewaySign = sign,
                musicService = root.optJSONObject("musicService")?.optJSONArray("enabledSources")?.let { sources ->
                    BootstrapMusicService((0 until sources.length()).mapNotNull { sources.opt(it) as? String })
                },
                musicSources = root.optJSONObject("musicSources")?.let {
                    Gson().fromJson(it.toString(), BootstrapMusicSources::class.java)
                },
                batchDownload = batchDownload,
                downloadProtocolVersion = root.optInt("downloadProtocolVersion", 2),
                userPermissions = root.optJSONObject("userPermissions")
                    ?.let { BootstrapPermissionCacheCodec.decode(it.toString()) },
                playbackQuality = root.optJSONObject("playbackQuality")?.let { obj ->
                    runCatching {
                        Gson().fromJson(obj.toString(), BootstrapPlaybackQuality::class.java)
                    }.getOrNull()
                },
                playbackSourceFallback = root.optJSONObject("playbackSourceFallback")?.let { obj ->
                    runCatching {
                        Gson().fromJson(obj.toString(), BootstrapPlaybackSourceFallback::class.java)
                    }.getOrNull()
                },
                loggingPolicy = root.optJSONObject("loggingPolicy")?.let { obj ->
                    runCatching {
                        Gson().fromJson(obj.toString(), BootstrapLoggingPolicyDto::class.java)
                    }.getOrNull()
                },
                clientRequestCache = root.optJSONObject("clientRequestCache")?.let { obj ->
                    runCatching {
                        Gson().fromJson(obj.toString(), ClientRequestCachePolicy::class.java)
                    }.getOrNull()
                },
            )
        }.getOrNull()
    }

    override fun saveBootstrap(data: BootstrapConfigData) {
        if (!data.endpoints.hasAllHttpUrls()) return
        val json = JSONObject().apply {
            data.version?.let { put("version", it) }
            data.updatedAt?.let { put("updatedAt", it) }
            put(
                "endpoints",
                JSONObject().apply {
                    put("kgBaseUrl", data.endpoints.kgBaseUrl.trim())
                    put("wyBaseUrl", data.endpoints.wyBaseUrl.trim())
                    put("proxyBaseUrl", data.endpoints.proxyBaseUrl.trim())
                    put("kwBaseUrl", data.endpoints.kwBaseUrl.trim())
                    put("kgSongUrl", data.endpoints.kgSongUrl.trim())
                    put("wySongUrl", data.endpoints.wySongUrl.trim())
                    put("wySongUrlV1", data.endpoints.wySongUrlV1.trim())
                    data.endpoints.msBaseUrl?.let { put("msBaseUrl", it.trim()) }
                },
            )
            data.musicService?.let {
                put("musicService", JSONObject().put("enabledSources", JSONArray(it.enabledSources.orEmpty())))
            }
            data.musicSources?.let { put("musicSources", JSONObject(Gson().toJson(it))) }
            put("downloadProtocolVersion", data.downloadProtocolVersion ?: 2)
            data.batchDownload?.let { batch ->
                put(
                    "batchDownload",
                    JSONObject().apply {
                        batch.standardMax?.let { put("standardMax", it) }
                        batch.vipLevelMax?.let { map ->
                            put(
                                "vipLevelMax",
                                JSONObject().apply {
                                    map.forEach { (k, v) -> put(k, v) }
                                },
                            )
                        }
                    },
                )
            }
            data.userPermissions?.let { permissions ->
                put(
                    "userPermissions",
                    JSONObject(BootstrapPermissionCacheCodec.encode(permissions)),
                )
            }
            data.playbackQuality?.let { quality ->
                put("playbackQuality", JSONObject(Gson().toJson(quality)))
            }
            data.playbackSourceFallback?.let { fallback ->
                put("playbackSourceFallback", JSONObject(Gson().toJson(fallback)))
            }
            data.loggingPolicy?.let { policy ->
                put("loggingPolicy", JSONObject(Gson().toJson(policy)))
            }
            data.clientRequestCache?.let { cachePolicy ->
                put("clientRequestCache", JSONObject(Gson().toJson(cachePolicy)))
            }
        }
        synchronized(PROCESS_LOCK) {
            writeGatewaySign(json, data.gatewaySign)
            preferences.edit().putString(KEY_BOOTSTRAP_JSON, json.toString()).commit()
        }
    }

    private fun readGatewaySign(root: JSONObject): GatewaySignConfig {
        val legacy = root.optJSONObject("gatewaySign")
        val encrypted = root.optString("gatewaySignEncrypted").takeIf(String::isNotBlank)
        val signObject = if (encrypted != null) {
            GatewaySignCacheCipher.decrypt(encrypted)?.let { runCatching { JSONObject(it) }.getOrNull() }
        } else {
            legacy
        }
        val sign = GatewaySignConfig(
            secret = signObject?.optString("secret").orEmpty().trim(),
            `as` = signObject?.optString("as").orEmpty().trim(),
        )
        if (root.has("gatewaySign")) {
            root.remove("gatewaySign")
            if (encrypted == null) writeGatewaySign(root, sign)
            preferences.edit().putString(KEY_BOOTSTRAP_JSON, root.toString()).commit()
        }
        return sign
    }

    private fun writeGatewaySign(root: JSONObject, sign: GatewaySignConfig) {
        val secret = sign.secret.trim()
        val asValue = sign.`as`.trim()
        if (secret.isEmpty() && asValue.isEmpty()) return
        val raw = JSONObject().put("secret", secret).put("as", asValue).toString()
        GatewaySignCacheCipher.encrypt(raw)?.let { root.put("gatewaySignEncrypted", it) }
    }

    override fun readExplicitLocalMode(): Boolean = synchronized(PROCESS_LOCK) {
        preferences.getBoolean(KEY_EXPLICIT_LOCAL_MODE, false)
    }

    override fun setExplicitLocalMode(enabled: Boolean) {
        synchronized(PROCESS_LOCK) {
            preferences.edit().putBoolean(KEY_EXPLICIT_LOCAL_MODE, enabled).commit()
        }
    }

    private fun BootstrapEndpoints.hasAllHttpUrls(): Boolean = listOf(
        kgBaseUrl,
        wyBaseUrl,
        proxyBaseUrl,
        kwBaseUrl,
        kgSongUrl,
        wySongUrl,
        wySongUrlV1,
    ).all { url -> url.startsWith("http://") || url.startsWith("https://") }

    private companion object {
        val PROCESS_LOCK = Any()
        const val PREFS_NAME = "bootstrap_runtime_prefs"
        const val KEY_BOOTSTRAP_JSON = "bootstrap_json"
        const val KEY_EXPLICIT_LOCAL_MODE = "explicit_local_mode"
    }
}
